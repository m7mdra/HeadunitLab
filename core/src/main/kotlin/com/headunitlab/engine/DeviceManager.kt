package com.headunitlab.engine

import com.headunitlab.adb.AdbParser
import com.headunitlab.adb.LogcatStream
import com.headunitlab.adb.MdnsService
import com.headunitlab.adb.PortTakenException
import com.headunitlab.adb.WirelessParser
import com.headunitlab.dhu.DhuIni
import com.headunitlab.dhu.HeadUnit
import com.headunitlab.container.ContainerDhu
import com.headunitlab.container.ContainerRuntime
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.VncEndpoint
import com.headunitlab.model.AdbDevice
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DeviceRow
import com.headunitlab.model.ForwardMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.RouteProgress
import com.headunitlab.model.ServerStatus
import com.headunitlab.model.SessionLayout
import com.headunitlab.model.SessionStatus
import com.headunitlab.model.Transport
import com.headunitlab.platform.SdkLocator
import com.headunitlab.platform.WindowFocuser
import com.headunitlab.platform.WindowMover
import com.headunitlab.route.Gpx
import com.headunitlab.route.RouteCommands
import com.headunitlab.route.RoutePlan
import com.headunitlab.route.playRoute
import com.headunitlab.store.StateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/** Outcome of an engine action, shared by the UI (snackbar) and the control API (CLI output). */
data class ActionResult(val ok: Boolean, val message: String, val warnings: List<String> = emptyList()) {
    companion object {
        fun ok(message: String, warnings: List<String> = emptyList()) = ActionResult(true, message, warnings)
        fun fail(message: String) = ActionResult(false, message)
    }
}

class TargetException(message: String) : Exception(message)

/**
 * The engine: device discovery, DHU sessions, DHU console control, routes, mirroring, logcat,
 * wireless adb and persistence. The GUI observes its flows; the control API (CLI) calls the same
 * suspend functions, so both always see one state.
 */
class DeviceManager(
    val store: StateStore = StateStore(),
    private val portAllocator: PortAllocator = PortAllocator(),
    /** Generated DHU configs, screenshots and the container build folder go here. */
    private val dataDir: File = StateStore.appDataDir(),
    tools: (DeviceManager) -> EngineTools = { EngineTools.installed(it, dataDir) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val persisted = MutableStateFlow(store.load().normalized())
    val state: StateFlow<PersistedState> = persisted.asStateFlow()
    val settings: StateFlow<AppSettings> = persisted.mapState { it.settings }
    val profiles: StateFlow<List<HeadunitProfile>> = persisted.mapState { it.profiles }

    /** Set when the config file couldn't be read at startup and defaults are in use. */
    val configProblem: String? = store.loadProblem

    private val devices = MutableStateFlow<List<AdbDevice>>(emptyList())
    private val serverStatus = MutableStateFlow<Map<String, ServerStatus>>(emptyMap())
    private val sessionStatus = MutableStateFlow<Map<String, SessionStatus>>(emptyMap())
    private val mirroring = MutableStateFlow<Set<String>>(emptySet())
    private val routeProgress = MutableStateFlow<Map<String, RouteProgress>>(emptyMap())
    private val logcatOn = MutableStateFlow<Set<String>>(emptySet())

    @Volatile private var mainWindowBounds: WindowTiler.Rect? = null

    @Volatile private var mainWindowReported = false

    /** The GUI reports its main window bounds (null when minimized/hidden) so sessions are placed around it. */
    fun setMainWindowBounds(bounds: WindowTiler.Rect?) {
        mainWindowBounds = bounds
        if (bounds != null && !mainWindowReported) {
            mainWindowReported = true
            makeRoomIfCovering(bounds)
        }
    }

    /**
     * Sessions can start before the window first reports where it is (auto-start on launch). If the window
     * then turns out to cover one of them, dock it to the right edge — only on that first report, so it never
     * fights the user moving the window later.
     */
    private fun makeRoomIfCovering(main: WindowTiler.Rect) {
        if (!settings.value.compactMainWindow) return
        val sessions = _layouts.value.values.mapNotNull { l ->
            l.panelX?.let { x -> WindowTiler.Rect(x, l.panelY ?: 0, l.panelW + l.dhuW, maxOf(l.panelH, l.dhuH)) }
        }
        if (sessions.none { it.overlaps(main) }) return
        val area = WindowTiler.screenArea()
        // Docked to the right edge it covers less, even when a session is wider than the free space.
        val dock = WindowTiler.Rect(area.right - 440 - 24, area.y + 24, 440, area.h - 48)
        if (dock != main) {
            mainWindowBounds = dock
            _mainWindowRequests.tryEmit(dock)
        }
    }

    private val _mainWindowRequests = MutableSharedFlow<WindowTiler.Rect>(extraBufferCapacity = 4)
    /** Asks the GUI to move/resize its main window to make room for head units. */
    val mainWindowRequests: SharedFlow<WindowTiler.Rect> = _mainWindowRequests

    private val _layouts = MutableStateFlow<Map<String, SessionLayout>>(emptyMap())
    private val layoutLock = Any()
    /** Where each running session's controls window and DHU window were placed. */
    val layouts: StateFlow<Map<String, SessionLayout>> = _layouts.asStateFlow()

    private val _mirrorAvailable = MutableStateFlow(false)
    /** True when a working scrcpy is installed. */
    val mirrorAvailable: StateFlow<Boolean> = _mirrorAvailable.asStateFlow()

    private val _adbError = MutableStateFlow<String?>(null)
    val adbError: StateFlow<String?> = _adbError.asStateFlow()

    private val _logs = MutableStateFlow<Map<String, LogBuffer>>(emptyMap())
    /** Keyed by serial (DHU/app log), [logcatKey] (filtered logcat) and [GLOBAL_LOG]. */
    val logs: StateFlow<Map<String, LogBuffer>> = _logs.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 32)
    /** One-shot user-facing messages (snackbar). */
    val messages: SharedFlow<String> = _messages

    private data class Live(
        val servers: Map<String, ServerStatus>,
        val sessions: Map<String, SessionStatus>,
        val mirrored: Set<String>,
        val routes: Map<String, RouteProgress>,
        val logcats: Set<String>,
    )

    private val live = combine(serverStatus, sessionStatus, mirroring, routeProgress, logcatOn) { a, b, c, d, e -> Live(a, b, c, d, e) }

    val rows: StateFlow<List<DeviceRow>> = combine(devices, persisted, live, ::rowsOf).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The rows at this moment. [rows] follows a little later, too late for a request that comes right after a change. */
    fun currentRows(): List<DeviceRow> =
        rowsOf(devices.value, persisted.value, Live(serverStatus.value, sessionStatus.value, mirroring.value, routeProgress.value, logcatOn.value))

    private fun rowsOf(devs: List<AdbDevice>, state: PersistedState, l: Live): List<DeviceRow> = devs.map { d ->
        DeviceRow(
            device = d,
            profile = state.profileFor(d.serial),
            serverStatus = l.servers[d.serial] ?: ServerStatus.UNKNOWN,
            session = l.sessions[d.serial] ?: SessionStatus.Idle,
            mirroring = d.serial in l.mirrored,
            alias = state.aliases[d.serial],
            autoStart = d.serial in state.autoStart,
            route = l.routes[d.serial],
            logcat = d.serial in l.logcats,
        )
    }

    private val external = tools(this)
    private val adb = external.adb
    private val launcher = external.launcher
    private val mirrorLauncher = external.mirror
    private val containers = external.containers

    private class ActiveSession(
        val device: AdbDevice,
        val localPort: Int?,
        val forwardMode: ForwardMode,
        /** False when we reused a forward someone else created (or USB); we then leave it in place on stop. */
        val ownsForward: Boolean,
        val profile: HeadunitProfile,
        val slot: Int,
        var vncPort: Int? = null,
        var dhu: HeadUnit? = null,
        var stoppedByUser: Boolean = false,
        /** Set when DHU ended, also when that was before the session became active. */
        var exitCode: Int? = null,
    )

    private val sessionsLock = Mutex()
    private val active = mutableMapOf<String, ActiveSession>()
    /** Starts in progress by serial; cancelling one undoes what it has done so far. */
    private val starting = mutableMapOf<String, Deferred<SessionStatus>>()
    private var closed = false

    private val mirrorProcesses = ConcurrentHashMap<String, Process>()
    private val routeJobs = ConcurrentHashMap<String, Job>()
    private val logcats = ConcurrentHashMap<String, LogcatStream>()

    /** Devices the user stopped by hand: auto-start leaves them alone until started again or reconnected. */
    private val userStopped = ConcurrentHashMap.newKeySet<String>()
    private val autoLimits = ConcurrentHashMap<String, RestartLimit>()

    // ================================================================ paths

    fun resolvedAdbPath(): String =
        settings.value.adbPath.ifBlank { SdkLocator.findAdb() ?: "adb" }

    fun resolvedDhuPath(): String =
        settings.value.dhuPath.ifBlank { SdkLocator.findDhu() ?: "desktop-head-unit" }

    fun resolvedMirrorPath(): String? =
        settings.value.mirrorPath.ifBlank { null } ?: SdkLocator.findScrcpy()

    // ================================================================ polling

    /** Containers left over from a crash would hold ports and the phones' head unit servers. */
    private val containerCleanup = scope.launch(Dispatchers.IO, CoroutineStart.LAZY) { if (containers.problem() == null) containers.removeStale() }

    fun startPolling() {
        scope.launch {
            log(GLOBAL_LOG, "Config: ${store.file.absolutePath} (${store.source.label})")
            configProblem?.let { log(GLOBAL_LOG, "ERROR: $it") }
            log(GLOBAL_LOG, "adb: ${resolvedAdbPath()}")
            log(GLOBAL_LOG, "DHU: ${resolvedDhuPath()}")
            launch {
                val mirror = resolvedMirrorPath()
                log(GLOBAL_LOG, "Mirroring: " + when {
                    mirror == null -> "scrcpy not found — Mirror button hidden"
                    mirrorLauncher.isAvailable() -> mirror
                    else -> "$mirror is not a working scrcpy — Mirror button hidden"
                })
            }
            containerCleanup.start()
            while (isActive) {
                runCatching { refresh() }.onFailure { log(GLOBAL_LOG, "Refresh failed: ${it.message}") }
                delay(settings.value.pollIntervalMs.coerceIn(AppSettings.POLL_INTERVAL_MS))
            }
        }
    }

    private val refreshLock = Mutex()
    @Volatile private var scanned = false

    /** Returns once the device list has been read at least once. Only the first scan is waited for, never a later one. */
    suspend fun ensureRefreshed() {
        if (!scanned) refreshLock.withLock { if (!scanned) scan() }
    }

    suspend fun refresh() = refreshLock.withLock { scan() }

    private var mirrorCheck: Job? = null

    private suspend fun scan() {
        // On its own: a program that hangs instead of reporting its version must not hold up the device list.
        if (mirrorCheck?.isActive != true) mirrorCheck = scope.launch { _mirrorAvailable.value = mirrorLauncher.isAvailable() }
        try {
            val list = try {
                adb.listDevices().also { _adbError.value = null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _adbError.value = "adb unavailable: ${e.message ?: e::class.simpleName}"
                return
            }
            devices.value = list
            handleDisconnects(list)
            refreshServerStatuses(list)
            autoStartDue(list)
        } finally {
            scanned = true
        }
    }

    private suspend fun handleDisconnects(list: List<AdbDevice>) {
        val usable = list.filter { it.state.isUsable }.map { it.serial }.toSet()
        // A reconnect clears a manual stop and a used-up limit, so auto-start works again for that device.
        userStopped.retainAll(usable)
        autoLimits.keys.retainAll(usable)
        mirrorProcesses.keys.filter { it !in usable }.forEach(::stopMirror)
        logcats.keys.filter { it !in usable }.forEach { setLogcat(it, false) }
        routeJobs.keys.filter { it !in usable }.forEach { stopRoute(it) }
        if (!settings.value.autoStopOnDisconnect) return
        val gone = sessionsLock.withLock { (active.keys + starting.keys).filter { it !in usable } }
        gone.forEach { serial ->
            log(serial, "Device disconnected — stopping DHU")
            stop(serial, reason = "Device disconnected", byUser = false)
        }
    }

    private suspend fun refreshServerStatuses(list: List<AdbDevice>) {
        val usable = list.filter { it.state.isUsable }
        val results = usable.map { d ->
            scope.async {
                val remote = persisted.value.profileFor(d.serial).remotePort
                d.serial to runCatching {
                    if (adb.isListening(d.serial, remote)) ServerStatus.RUNNING else ServerStatus.NOT_RUNNING
                }.getOrDefault(ServerStatus.UNKNOWN)
            }
        }.awaitAll().toMap()
        serverStatus.value = results
    }

    /** Starts (or restarts after a crash) DHU for auto-start devices, within [RestartLimit]. */
    private suspend fun autoStartDue(list: List<AdbDevice>) {
        val state = persisted.value
        for (d in list) {
            if (!d.state.isUsable || d.serial !in state.autoStart || d.serial in userStopped) continue
            val profile = state.profileFor(d.serial)
            val usb = usesUsb(profile, d)
            if (!usb && serverStatus.value[d.serial] != ServerStatus.RUNNING) continue
            val skip = sessionsLock.withLock { d.serial in active || d.serial in starting }
            if (skip) continue

            when (autoLimits.getOrPut(d.serial) { RestartLimit() }.next(System.nanoTime() / 1_000_000)) {
                RestartLimit.Decision.WAIT -> {}
                RestartLimit.Decision.GIVE_UP ->
                    notify(d.serial, "Auto-start for ${rowTitle(d.serial)} gave up after 3 failed attempts in a minute. Start it manually or reconnect the device.", ok = false)
                RestartLimit.Decision.START -> {
                    log(d.serial, "Auto-start")
                    scope.launch { startSession(d.serial, manual = false) }
                }
            }
        }
    }

    // ================================================================ targets

    /**
     * Resolves a CLI/API target to serials: `all`, an exact serial, an alias, or a unique
     * case-insensitive match on alias / model name.
     */
    fun resolveTargets(spec: String, onlyUsable: Boolean = true): List<String> {
        val state = persisted.value
        val devs = devices.value.filter { !onlyUsable || it.state.isUsable }
        if (spec.equals("all", ignoreCase = true)) return devs.map { it.serial }
        devs.firstOrNull { it.serial == spec }?.let { return listOf(it.serial) }
        devs.firstOrNull { state.aliases[it.serial].equals(spec, ignoreCase = true) }?.let { return listOf(it.serial) }
        val matches = devs.filter { d ->
            listOfNotNull(state.aliases[d.serial], d.displayName, d.model, d.serial).any { it.contains(spec, ignoreCase = true) }
        }
        return when (matches.size) {
            1 -> listOf(matches.single().serial)
            0 -> throw TargetException("No ${if (onlyUsable) "online " else ""}device matches \"$spec\". Known: ${devs.joinToString { it.serial }.ifBlank { "none" }}")
            else -> throw TargetException("\"$spec\" matches several devices: ${matches.joinToString { it.serial }}. Use a serial or alias.")
        }
    }

    fun resolveTarget(spec: String, onlyUsable: Boolean = true): String =
        resolveTargets(spec, onlyUsable).singleOrNull() ?: throw TargetException("\"$spec\" must be a single device")

    private fun rowTitle(serial: String) =
        persisted.value.aliases[serial] ?: devices.value.firstOrNull { it.serial == serial }?.displayName ?: serial

    // ================================================================ head unit server

    /** Opens Android Auto settings; the user then picks ⋮ → "Start head unit server". */
    fun openAndroidAuto(serial: String) {
        scope.launch { openAndroidAutoAndWait(serial).also { notify(serial, it.message, it.ok) } }
    }

    suspend fun openAndroidAutoAndWait(serial: String): ActionResult = try {
        if (!adb.isPackageInstalled(serial, AppSettings.AA_PACKAGE)) {
            ActionResult.fail("Android Auto is not installed on $serial")
        } else {
            suspend fun tryCommand(cmd: String): Boolean {
                log(serial, "$ adb -s $serial shell $cmd")
                val r = adb.shell(serial, cmd)
                if (r.combined.isNotBlank()) log(serial, r.combined)
                return r.ok && !AdbParser.launchFailed(r.combined)
            }

            suspend fun tryResolved(): Boolean {
                for (intent in AppSettings.OPEN_ANDROID_AUTO_INTENTS) {
                    val component = adb.resolveActivity(serial, intent, AppSettings.AA_PACKAGE)
                    log(serial, "resolve-activity $intent → ${component ?: "no match"}")
                    if (component != null && tryCommand("am start -n $component")) return true
                }
                return false
            }

            val custom = settings.value.customOpenAndroidAutoCommand.trim()
            val opened = (custom.isNotEmpty() && tryCommand(custom)) ||
                tryResolved() ||
                tryCommand(AppSettings.OPEN_ANDROID_AUTO_FALLBACK)
            if (opened) ActionResult.ok(SERVER_HINT)
            else ActionResult.fail("Couldn't open Android Auto on $serial — open it from Settings → Connected devices → Android Auto. See the device log.")
        }
    } catch (e: Exception) {
        ActionResult.fail("Couldn't open Android Auto: ${e.message}")
    }

    // ================================================================ DHU sessions

    /** USB (AOA) needs a phone on a cable; everything else goes through adb, whatever the profile says. */
    private fun usesUsb(profile: HeadunitProfile, device: AdbDevice) =
        profile.transport == Transport.USB && !device.isEmulator && !device.isWireless

    fun start(serial: String) {
        scope.launch { startSession(serial, manual = true) }
    }

    fun startAll() {
        scope.launch { startAllAndWait() }
    }

    suspend fun startAllAndWait(): Map<String, SessionStatus> =
        devices.value.filter { it.state.isUsable }.map { d -> scope.async { d.serial to startSession(d.serial, manual = true) } }
            .awaitAll().toMap()

    fun stopAll() {
        scope.launch { stopAllAndWait() }
    }

    suspend fun stopAllAndWait(): List<String> {
        val serials = sessionsLock.withLock { (active.keys + starting.keys).toList() }
        coroutineScope { serials.forEach { launch { stop(it, reason = null, byUser = true) } } }
        return serials
    }

    /** Starts DHU for one device and returns the resulting status: Running, Failed, or Idle when it was stopped meanwhile. */
    suspend fun startSession(serial: String, manual: Boolean = true): SessionStatus {
        if (manual) {
            userStopped.remove(serial)
            autoLimits.remove(serial)
        }
        val start = sessionsLock.withLock {
            active[serial]?.let { s -> return SessionStatus.Running(s.localPort, s.dhu?.pid ?: -1) }
            if (serial in starting) return SessionStatus.Starting("already starting")
            if (closed) return SessionStatus.Failed("The engine is shutting down")
            scope.async { launchSession(serial) }.also { starting[serial] = it }
        }
        return try {
            start.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive() // rethrows if it was our caller that got cancelled
            SessionStatus.Idle
        }
    }

    private suspend fun launchSession(serial: String): SessionStatus {
        var session: ActiveSession? = null
        try {
            val device = devices.value.firstOrNull { it.serial == serial }
                ?: return fail(serial, "Device not connected")
            if (!device.state.isUsable) return fail(serial, "Device is ${device.state.label.lowercase()}")

            val baseProfile = persisted.value.profileFor(serial)
            val embedded = baseProfile.display == DisplayMode.EMBEDDED
            if (!embedded && !File(resolvedDhuPath()).canExecute()) {
                return fail(serial, "Desktop Head Unit not found. Install it via SDK Manager → SDK Tools → Android Auto Desktop Head Unit, or set its path in Settings.")
            }
            val usb = usesUsb(baseProfile, device)
            if (baseProfile.transport == Transport.USB && !usb) {
                log(serial, "USB transport isn't possible for ${if (device.isEmulator) "emulators" else "a device on Wi-Fi"}, using adb")
            }

            if (embedded) {
                if (usb) return fail(serial, "The embedded display needs the ADB transport (USB/AOA can't reach a container). Change the profile's transport or display.")
                setSession(serial, SessionStatus.Starting("Checking Docker"))
                containers.problem()?.let { return fail(serial, it) }
                containerCleanup.join() // it must not find the container we are about to start
                if (!containers.imageExists()) {
                    setSession(serial, SessionStatus.Starting("Building DHU image (first time: a few minutes)"))
                    log(serial, "Building the DHU container image ${containers.imageTag} — downloads Debian packages and DHU from Google")
                    containers.buildImage { line -> log(serial, line) }
                }
            }

            if (!usb) {
                setSession(serial, SessionStatus.Starting("Checking head unit server"))
                if (!adb.isListening(serial, baseProfile.remotePort)) {
                    setServer(serial, ServerStatus.NOT_RUNNING)
                    return fail(serial, "Head unit server not running. Click \"Open Android Auto\", then ⋮ → Start head unit server.")
                }
            }

            val slot = sessionsLock.withLock { (0..active.size).first { s -> active.values.none { it.slot == s } } }
            // Reserve the screen space atomically, so parallel starts (Start all) don't pick the same spot.
            val layout = synchronized(layoutLock) {
                layoutFor(baseProfile, slot).also { l -> _layouts.update { it + (serial to l) } }
            }
            val profile = baseProfile.copy(dhu = baseProfile.dhu.copy(windowLeft = layout.dhuX, windowTop = layout.dhuY))

            session = if (usb) {
                ActiveSession(device, null, ForwardMode.ADB_FORWARD, ownsForward = false, profile = baseProfile, slot = slot)
            } else {
                setSession(serial, SessionStatus.Starting("Forwarding port"))
                setUpForward(device, baseProfile, slot).also {
                    log(serial, "Forward: host tcp:${it.localPort} → device tcp:${baseProfile.remotePort} (${it.forwardMode}${if (it.ownsForward) "" else ", reused"})")
                }
            }

            setSession(serial, SessionStatus.Starting("Launching DHU"))
            val created = session
            var vnc: VncEndpoint? = null
            val dhu: HeadUnit = if (embedded) {
                val (unit, endpoint) = launchEmbedded(serial, created, baseProfile)
                vnc = endpoint
                unit
            } else launcher.launch(
                serial = serial,
                localPort = created.localPort,
                profile = profile,
                usb = usb,
                scope = scope,
                onLog = { line -> log(serial, line) },
                onExit = { code -> scope.launch { onDhuExit(serial, created, code) } },
            )
            created.dhu = dhu
            val running = SessionStatus.Running(created.localPort, dhu.pid, vnc)
            // In one step, so a stop finds either the start or the running session.
            sessionsLock.withLock {
                created.exitCode?.let { throw IllegalStateException("DHU exited with code $it — see log") }
                active[serial] = created
                starting.remove(serial)
                setSession(serial, running)
            }

            if (settings.value.focusOnStart && dhu.windowed) {
                scope.launch {
                    delay(1500) // give DHU time to create its window
                    if (dhu.isAlive) WindowFocuser.focus(dhu.pid)
                }
            }
            return running
        } catch (e: Exception) {
            withContext(NonCancellable) {
                _layouts.update { it - serial }
                session?.let { endSession(it) }
            }
            if (e is CancellationException) throw e
            return fail(serial, e.message ?: e::class.simpleName.orEmpty())
        } finally {
            val me = currentCoroutineContext()[Job]
            withContext(NonCancellable) { sessionsLock.withLock { if (starting[serial] === me) starting.remove(serial) } }
        }
    }

    /**
     * Starts DHU in a container: the profile's generated .ini (window at 0,0 of the virtual screen) and an
     * absolute base .ini are mounted read-only; a relative base .ini refers to DHU's own config folder in the
     * image. The screen is published on a free localhost port with a random VNC password.
     */
    private suspend fun launchEmbedded(serial: String, session: ActiveSession, profile: HeadunitProfile): Pair<HeadUnit, VncEndpoint> {
        val hostPort = session.localPort ?: throw IllegalStateException("No forwarded port")
        val inContainer = profile.copy(dhu = profile.dhu.copy(windowLeft = 0, windowTop = 0))
        val generated = launcher.writeGeneratedConfig(inContainer, serial)!!
        val mounts = linkedMapOf(generated to "/config/profile.ini")
        val args = mutableListOf<String>()
        profile.configPath.trim().takeIf { it.isNotEmpty() }?.let { base ->
            val f = File(base)
            if (f.isAbsolute) { mounts[f] = "/config/base.ini"; args += listOf("-c", "/config/base.ini") }
            else args += listOf("-c", base)
        }
        args += listOf("-c", "/config/profile.ini")

        val vncPort = holdPort(FIRST_VNC_PORT)
        session.vncPort = vncPort
        val rnd = java.security.SecureRandom()
        val password = (1..8).map { "abcdefghjkmnpqrstuvwxyz23456789"[rnd.nextInt(31)] }.joinToString("")
        val name = ContainerRuntime.containerName(serial, hostPort)
        containers.remove(name)

        log(serial, "Container $name: DHU via host tcp:$hostPort, screen on VNC 127.0.0.1:$vncPort")
        val process = containers.run(ContainerRuntime.RunSpec(name, hostPort, vncPort, password, mounts, args, containers.needsHostNetwork()))
        scope.launch(Dispatchers.IO) {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.map { stripAnsi(it.trimEnd('\r')) }.filterNot { it.startsWith("ALSA lib") || it.isBlank() }.forEach { log(serial, it) }
                }
            }
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            onDhuExit(serial, session, code)
        }
        val dhu = ContainerDhu(name, process, containers)
        session.dhu = dhu
        // Wait until the container's command pipe exists, so console commands work right away.
        val ready = withTimeoutOrNull(30_000) {
            while (process.isAlive && !containers.pipeReady(name)) delay(500)
            process.isAlive
        }
        if (ready != true) throw IllegalStateException("The DHU container didn't start — see the log")
        return dhu to VncEndpoint("127.0.0.1", vncPort, password)
    }

    /**
     * Places the session. With the companion window, the controls panel sits immediately left of the DHU
     * window and the pair is tiled as one unit. A position set in the profile is respected (the panel then
     * goes to its left, or right if there's no room).
     */
    private fun layoutFor(profile: HeadunitProfile, slot: Int): SessionLayout {
        val s = settings.value
        val d = profile.dhu
        val dhu = WindowTiler.windowSize(d.resolution)
        val panelW = if (s.companionWindow) COMPANION_WIDTH else 0
        val h = maxOf(dhu.h, if (s.companionWindow) COMPANION_MIN_HEIGHT else 0)
        val fixedX = d.windowLeft; val fixedY = d.windowTop
        return when {
            fixedX != null || fixedY != null -> {
                val dx = fixedX ?: 24; val dy = fixedY ?: 24
                val px = if (dx - panelW >= 0) dx - panelW else dx + dhu.w
                SessionLayout(px, dy, panelW, h, dx, dy, dhu.w, dhu.h)
            }
            s.tileWindows -> {
                val sessions = _layouts.value.values.mapNotNull { l ->
                    l.panelX?.let { x -> WindowTiler.Rect(x, l.panelY ?: 0, l.panelW + l.dhuW, maxOf(l.panelH, l.dhuH)) }
                }
                val plan = WindowTiler.plan(
                    WindowTiler.Size(panelW + dhu.w, h), sessions, mainWindowBounds, WindowTiler.screenArea(),
                    allowCompact = s.compactMainWindow,
                )
                plan.newMainWindow?.let { mainWindowBounds = it; _mainWindowRequests.tryEmit(it) }
                SessionLayout(plan.x, plan.y, panelW, h, plan.x + panelW, plan.y, dhu.w, dhu.h)
            }
            else -> SessionLayout(null, null, panelW, h, null, null, dhu.w, dhu.h)
        }
    }

    private val lastRaise = ConcurrentHashMap<String, Long>()

    /**
     * The session's controls window got focus: bring its DHU window up right behind it.
     * Guarded so the re-activation of our own window (macOS) doesn't trigger another raise.
     */
    fun raiseDhuBehindControls(serial: String) {
        val now = System.currentTimeMillis()
        val prev = lastRaise[serial] ?: 0L
        if (now - prev < 1500) return
        lastRaise[serial] = now
        scope.launch {
            val pid = sessionsLock.withLock { active[serial]?.dhu?.takeIf { it.windowed }?.pid } ?: return@launch
            WindowFocuser.raiseBehind(pid, ProcessHandle.current().pid())
            lastRaise[serial] = System.currentTimeMillis()
        }
    }

    private val moveJobs = ConcurrentHashMap<String, Job>()

    /** Moves a session's DHU window (debounced; the latest request wins). Used by "keep together". */
    fun moveDhuWindow(serial: String, x: Int, y: Int) {
        moveJobs.remove(serial)?.cancel()
        moveJobs[serial] = scope.launch {
            delay(120)
            val pid = sessionsLock.withLock { active[serial]?.dhu?.takeIf { it.windowed }?.pid } ?: return@launch
            if (!WindowMover.move(pid, x, y)) log(serial, "Couldn't move the DHU window (macOS: allow Accessibility for Headunit Lab)")
        }
    }

    /** Host ports held by sessions that are running or still starting. */
    private val heldPorts = mutableSetOf<Int>()

    private fun holdPort(preferred: Int, inUse: Set<Int> = emptySet()): Int = synchronized(heldPorts) {
        portAllocator.allocate(preferred, heldPorts + inUse).also { heldPorts += it }
    }

    private suspend fun setUpForward(device: AdbDevice, profile: HeadunitProfile, slot: Int): ActiveSession {
        val mode = if (device.isEmulator) profile.forwardMode else ForwardMode.ADB_FORWARD
        if (mode == ForwardMode.ADB_FORWARD) {
            // Reuse a forward that already points at this device's head unit server.
            adb.existingForwards(device.serial, profile.remotePort)
                .firstOrNull { synchronized(heldPorts) { heldPorts.add(it) } }
                ?.let { return ActiveSession(device, it, mode, ownsForward = false, profile = profile, slot = slot) }
        }

        val refused = mutableSetOf<Int>()
        while (true) {
            val port = holdPort(profile.preferredLocalPort, adb.allForwardedHostPorts() + refused)
            try {
                adb.forward(device, port, profile.remotePort, mode)
                return ActiveSession(device, port, mode, ownsForward = true, profile = profile, slot = slot)
            } catch (e: Exception) {
                // Cancelled while adb was at work: the forward may exist by now.
                if (e is CancellationException) withContext(NonCancellable) {
                    runCatching {
                        if (mode == ForwardMode.EMULATOR_REDIR || port in adb.existingForwards(device.serial, profile.remotePort)) adb.removeForward(device, port, mode)
                    }
                }
                synchronized(heldPorts) { heldPorts -= port }
                if (e !is PortTakenException || refused.size >= MAX_REFUSED_PORTS) throw e
                refused += port
            }
        }
    }

    private suspend fun onDhuExit(serial: String, session: ActiveSession, code: Int) {
        val isCurrent = sessionsLock.withLock {
            session.exitCode = code
            if (active[serial] === session) { active.remove(serial); true } else false
        }
        if (!isCurrent) return
        _layouts.update { it - serial }
        stopRoute(serial)
        releasePorts(session)
        log(serial, "DHU exited with code $code")
        if (session.stoppedByUser || code == 0) setSession(serial, SessionStatus.Idle)
        else {
            setSession(serial, SessionStatus.Failed("DHU exited with code $code — see log"))
        }
    }

    fun stop(serial: String) {
        scope.launch { stop(serial, reason = null, byUser = true) }
    }

    suspend fun stopSession(serial: String): Boolean = stop(serial, reason = null, byUser = true)

    /** Ends a running session, or a start in progress. */
    private suspend fun stop(serial: String, reason: String?, byUser: Boolean): Boolean {
        if (byUser) userStopped += serial
        val start = sessionsLock.withLock { starting[serial] }
        start?.cancelAndJoin()
        val session = sessionsLock.withLock {
            // A start cancelled before it ran never removes itself.
            if (starting[serial] === start) starting.remove(serial)
            active.remove(serial)
        }
        if (start == null && session == null) return false
        _layouts.update { it - serial }
        if (session != null) {
            session.stoppedByUser = true
            stopRoute(serial)
            endSession(session)
        }
        setSession(serial, if (reason == null) SessionStatus.Idle else SessionStatus.Failed(reason))
        log(serial, "Stopped${reason?.let { " ($it)" } ?: ""}")
        return true
    }

    private suspend fun endSession(session: ActiveSession) {
        withContext(Dispatchers.IO) { session.dhu?.stop() }
        releasePorts(session)
    }

    /** Removes the session's forward (if we made it) and frees its host ports. */
    private suspend fun releasePorts(session: ActiveSession) {
        if (session.ownsForward && session.localPort != null) {
            runCatching { adb.removeForward(session.device, session.localPort, session.forwardMode) }
        }
        synchronized(heldPorts) { heldPorts -= listOfNotNull(session.localPort, session.vncPort).toSet() }
    }

    fun focus(serial: String) {
        scope.launch {
            val pid = sessionsLock.withLock { active[serial]?.dhu?.takeIf { it.windowed }?.pid } ?: return@launch
            if (!WindowFocuser.focus(pid)) {
                notify(serial, "Couldn't bring DHU to front (macOS: allow Headunit Lab under Privacy & Security → Accessibility/Automation)", ok = false)
            }
        }
    }

    // ================================================================ DHU console control

    private suspend fun runningDhu(serial: String): HeadUnit? =
        sessionsLock.withLock { active[serial]?.dhu?.takeIf { it.isAlive } }

    /** Sensors enabled for the running session: the generated profile's plus those in its base .ini. */
    private suspend fun enabledSensors(serial: String): Set<String> {
        val profile = sessionsLock.withLock { active[serial]?.profile } ?: persisted.value.profileFor(serial)
        val base = profile.configPath.trim().takeIf { it.isNotEmpty() }?.let { path ->
            val f = File(path).let { if (it.isAbsolute) it else File(File(resolvedDhuPath()).absoluteFile.parentFile, path) }
            runCatching { DhuIni.parse(f.readText()).sensors }.getOrNull()
        }.orEmpty()
        return profile.dhu.sensors + base
    }

    /** Sends a raw DHU console command to a running session. */
    suspend fun send(serial: String, command: String): ActionResult {
        val dhu = runningDhu(serial) ?: return ActionResult.fail("DHU is not running for ${rowTitle(serial)}")
        val warnings = DhuCommands.requiredSensors(command).let { needed ->
            if (needed.isEmpty()) emptyList()
            else (needed - enabledSensors(serial)).map { s ->
                "Sensor \"$s\" isn't enabled in profile \"${persisted.value.profileFor(serial).name}\" — Android Auto ignores this data. Enable it under Profiles → Sensors and restart DHU."
            }
        }
        return runCatching { dhu.send(command) }
            .map { log(serial, "> $command"); ActionResult.ok("Sent: $command", warnings) }
            .getOrElse { ActionResult.fail("Couldn't send to DHU: ${it.message}") }
    }

    /** Fire-and-forget version for the UI. */
    fun sendAsync(serial: String, command: String) {
        scope.launch {
            val r = send(serial, command)
            if (!r.ok) notify(serial, r.message, ok = false)
            r.warnings.forEach { notify(serial, it) }
        }
    }

    fun voiceSamples(): List<File> = launcher.voiceSamples()

    /** Sample names for the UI/CLI: from the local DHU, or DHU's standard set (also in the container image). */
    fun voiceSampleNames(): List<String> = voiceSamples().map { it.nameWithoutExtension }.ifEmpty { VOICE_SAMPLES }

    /** Plays a DHU voice sample by name (`navhome`) or a .wav path. */
    suspend fun micPlay(serial: String, sample: String): ActionResult {
        val box = runningDhu(serial) as? ContainerDhu
        if (box != null) {
            // Embedded: DHU's own samples are in the image; other .wav files are copied in first.
            val local = File(sample).takeIf { it.isFile }
            val inside = if (local != null) {
                val dest = "/tmp/${safeName(local.name)}"
                if (!containers.copyIn(box.name, local, dest)) return ActionResult.fail("Couldn't copy ${local.name} into the container")
                dest
            } else {
                val name = sample.removeSuffix(".wav")
                if (VOICE_SAMPLES.none { it.equals(name, ignoreCase = true) }) return ActionResult.fail("No voice sample \"$sample\". Available: ${VOICE_SAMPLES.joinToString()}")
                "/opt/dhu/voice/${name.lowercase()}.wav"
            }
            return send(serial, "mic play $inside")
        }
        val file = File(sample).takeIf { it.isFile }
            ?: voiceSamples().firstOrNull { it.nameWithoutExtension.equals(sample.removeSuffix(".wav"), ignoreCase = true) }
            ?: return ActionResult.fail("No voice sample \"$sample\". Available: ${voiceSamples().joinToString { it.nameWithoutExtension }}")
        return send(serial, "mic play ${file.absolutePath}")
    }

    /** Saves a DHU screenshot and returns its path once it is complete. An older file at [path] is only replaced then. */
    suspend fun screenshot(serial: String, path: String? = null): ActionResult {
        val target = File(path ?: File(dataDir, "screenshots/${safeName(rowTitle(serial))}-${timestamp()}.png").path).absoluteFile
        val fresh = "hl-shot-${System.nanoTime()}.png"
        // Embedded: DHU writes inside the container and the file is copied out.
        val box = runningDhu(serial) as? ContainerDhu
        val shot = File(target.parentFile, fresh)
        return try {
            if (target.isDirectory) return ActionResult.fail("${target.path} is a folder. Name a file for the screenshot")
            // Java 17 refuses to "create" a folder that exists as a link, such as /tmp on macOS.
            if (!target.parentFile.isDirectory) Files.createDirectories(target.parentFile.toPath())
            val r = send(serial, "screenshot ${if (box != null) "/tmp/$fresh" else shot.path}")
            if (!r.ok) return r
            val written = withTimeoutOrNull(if (box != null) 8_000 else 5_000) {
                awaitComplete(shot) { if (box != null) containers.copyOut(box.name, "/tmp/$fresh", shot) }
                true
            } ?: false
            if (!written) return ActionResult.fail(screenshotProblem(serial))
            Files.move(shot.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            ActionResult.ok(target.path)
        } catch (e: IOException) {
            ActionResult.fail("Couldn't save the screenshot to ${target.path}: ${e.message}")
        } finally {
            shot.delete()
        }
    }

    /** DHU creates the file first and fills it afterwards: wait until it has content that no longer grows. */
    private suspend fun awaitComplete(file: File, update: suspend () -> Unit) {
        var size = -1L
        var unchanged = 0
        while (unchanged < 3) {
            delay(200)
            update()
            val now = file.length()
            unchanged = if (now > 0 && now == size) unchanged + 1 else 0
            size = now
        }
    }

    /** DHU explains in its log, e.g. "Don't have video focus - nothing to screenshot." (no phone projecting). */
    private fun screenshotProblem(serial: String): String =
        logs.value[serial]?.lines.orEmpty().takeLast(10).lastOrNull { "[E]:" in it }?.substringAfter("[E]:")?.trim()?.let { "DHU: $it" }
            ?: "DHU didn't write the screenshot"

    fun screenshotAsync(serial: String) {
        scope.launch { screenshot(serial).also { notify(serial, if (it.ok) "Screenshot saved: ${it.message}" else it.message, it.ok) } }
    }

    fun micPlayAsync(serial: String, sample: String) {
        scope.launch { micPlay(serial, sample).also { if (!it.ok) notify(serial, it.message, ok = false) } }
    }

    // ================================================================ routes

    /**
     * Plays a GPX route: car location + speed through DHU every second and, for emulators, the
     * phone's own GPS too (`emu geo fix`), so apps using either source move together.
     */
    suspend fun startRoute(serial: String, gpxPath: String, speedFactor: Double = 1.0, loop: Boolean = false, defaultSpeedKmh: Double = 50.0): ActionResult {
        if (speedFactor !in SPEED_FACTORS) return ActionResult.fail("The speed factor must be between ${SPEED_FACTORS.start} and ${SPEED_FACTORS.endInclusive}")
        runningDhu(serial) ?: return ActionResult.fail("Start DHU for ${rowTitle(serial)} first")
        val plan = runCatching { RoutePlan.build(Gpx.parse(File(gpxPath).readText()), defaultSpeedKmh) }
            .getOrElse { return ActionResult.fail("Couldn't read route: ${it.message}") }
        val name = File(gpxPath).nameWithoutExtension
        val emulator = devices.value.firstOrNull { it.serial == serial }?.isEmulator == true
        val missing = setOf("location", "speed") - enabledSensors(serial)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val me = currentCoroutineContext().job
            runCatching {
                playRoute(
                    plan, speedFactor, loop,
                    send = { cmd -> runningDhu(serial)?.send(cmd) ?: throw IllegalStateException("DHU stopped") },
                    onProgress = { fix ->
                        if (emulator) runCatching { adb.emulatorGeoFix(serial, RouteCommands.emulatorGeoFix(fix)) }
                        synchronized(routeJobs) {
                            // A route that was stopped or replaced during the call above has nothing to report anymore.
                            if (routeJobs[serial] === me) routeProgress.update {
                                it + (serial to RouteProgress(name, fix.fraction, fix.speedMps * 3.6, fix.elapsedSec.toLong(), plan.durationSec.toLong()))
                            }
                        }
                    },
                )
            }.onFailure { if (it !is CancellationException) log(serial, "Route stopped: ${it.message}") }
            if (endRoute(serial, me)) log(serial, "Route \"$name\" finished")
        }
        synchronized(routeJobs) {
            stopRoute(serial)
            routeJobs[serial] = job
        }
        job.start()
        log(serial, "Route \"$name\": ${plan.points.size} points, ${plan.durationSec.toLong()} s at ×$speedFactor${if (emulator) " (also moving emulator GPS)" else ""}")
        return ActionResult.ok(
            "Playing \"$name\" (${plan.points.size} points, ${(plan.durationSec / speedFactor).toLong()} s)",
            missing.map { "Sensor \"$it\" isn't enabled in this profile — Android Auto ignores car $it data. Enable it under Profiles → Sensors." },
        )
    }

    fun stopRoute(serial: String): Boolean {
        val job = synchronized(routeJobs) { routeJobs[serial]?.also { endRoute(serial, it) } } ?: return false
        job.cancel()
        return true
    }

    /** Clears [job]'s entry and progress, unless another route has taken its place. */
    private fun endRoute(serial: String, job: Job): Boolean = synchronized(routeJobs) {
        routeJobs.remove(serial, job).also { mine -> if (mine) routeProgress.update { it - serial } }
    }

    fun startRouteAsync(serial: String, gpxPath: String, speedFactor: Double, loop: Boolean) {
        scope.launch {
            val r = startRoute(serial, gpxPath, speedFactor, loop)
            notify(serial, r.message, r.ok)
            r.warnings.forEach { notify(serial, it) }
        }
    }

    // ================================================================ screen mirroring

    fun toggleMirror(serial: String) {
        if (mirrorProcesses.containsKey(serial)) stopMirror(serial) else startMirror(serial)
    }

    suspend fun setMirror(serial: String, on: Boolean): ActionResult {
        if (on == mirrorProcesses.containsKey(serial)) return ActionResult.ok(if (on) "Already mirroring" else "Not mirroring")
        if (on && !mirrorLauncher.isAvailable()) return ActionResult.fail("scrcpy not found — install it or set its path in Settings")
        if (on) startMirror(serial) else stopMirror(serial)
        return if (!on || mirrorProcesses.containsKey(serial)) ActionResult.ok(if (on) "Mirroring ${rowTitle(serial)}" else "Mirroring stopped")
        else ActionResult.fail("Couldn't start mirroring — see log")
    }

    private fun startMirror(serial: String) {
        val title = rowTitle(serial)
        try {
            val ref = java.util.concurrent.atomic.AtomicReference<Process>()
            val process = mirrorLauncher.launch(
                serial = serial,
                name = title,
                argsTemplate = settings.value.mirrorArgsTemplate,
                scope = scope,
                onLog = { log(serial, "[mirror] $it") },
                onExit = { code ->
                    val mine = ref.get()
                    if (mine != null && mirrorProcesses.remove(serial, mine)) {
                        mirroring.update { it - serial }
                        log(serial, "Mirroring ended (code $code)")
                        if (code != 0 && code != 143) notify(serial, "Mirroring for $title exited with code $code — see log", ok = false)
                    }
                },
            )
            ref.set(process)
            mirrorProcesses[serial] = process
            mirroring.update { it + serial }
        } catch (e: Exception) {
            notify(serial, e.message ?: "Couldn't start mirroring", ok = false)
        }
    }

    private fun stopMirror(serial: String) {
        val p = mirrorProcesses.remove(serial) ?: return
        mirroring.update { it - serial }
        p.destroy()
        log(serial, "Mirroring stopped")
    }

    // ================================================================ logcat

    fun toggleLogcat(serial: String) = setLogcat(serial, !logcats.containsKey(serial))

    fun setLogcat(serial: String, on: Boolean): ActionResult {
        if (!on) {
            logcats.remove(serial)?.stop()
            logcatOn.update { it - serial }
            return ActionResult.ok("Logcat stopped")
        }
        if (logcats.containsKey(serial)) return ActionResult.ok("Logcat already running")
        val stream = LogcatStream(
            adbPath = ::resolvedAdbPath,
            serial = serial,
            packages = { (listOf(AppSettings.AA_PACKAGE) + settings.value.logcatPackages).distinct() },
            shell = { cmd -> adb.shell(serial, cmd) },
            onLine = { line -> appendRaw(logcatKey(serial), line) },
            onNote = { log(logcatKey(serial), it) },
        )
        stream.start(scope)
        logcats[serial] = stream
        logcatOn.update { it + serial }
        val pkgs = (listOf(AppSettings.AA_PACKAGE) + settings.value.logcatPackages).distinct()
        log(logcatKey(serial), "Logcat for ${pkgs.joinToString()}")
        return ActionResult.ok("Logcat started for ${pkgs.joinToString()}")
    }

    // ================================================================ apps & wireless adb

    suspend fun install(serials: List<String>, apk: String): Map<String, ActionResult> {
        if (!File(apk).isFile) return serials.associateWith { ActionResult.fail("APK not found: $apk") }
        return serials.map { serial ->
            scope.async {
                log(serial, "$ adb -s $serial install -r -d $apk")
                val r = runCatching { adb.install(serial, apk) }.getOrElse { return@async serial to ActionResult.fail(it.message ?: "install failed") }
                if (r.combined.isNotBlank()) log(serial, r.combined)
                serial to if (r.ok && WirelessParser.installSucceeded(r.combined)) ActionResult.ok("Installed ${File(apk).name} on ${rowTitle(serial)}")
                else ActionResult.fail("Install on ${rowTitle(serial)} failed: ${r.combined.lines().lastOrNull { it.isNotBlank() } ?: "exit ${r.exitCode}"}")
            }
        }.awaitAll().toMap()
    }

    fun installAsync(serials: List<String>, apk: String) {
        scope.launch { install(serials, apk).values.forEach { notify(GLOBAL_LOG, it.message, it.ok) } }
    }

    suspend fun pair(address: String, code: String): ActionResult {
        val r = adb.pair(address.trim(), code.trim())
        log(GLOBAL_LOG, "adb pair ${address.trim()}: ${r.combined}")
        return if (WirelessParser.pairSucceeded(r.combined)) ActionResult.ok("Paired with $address. Now connect to the device's IP:port shown under Wireless debugging.")
        else ActionResult.fail("Pairing failed: ${r.combined.ifBlank { "exit ${r.exitCode}" }}")
    }

    suspend fun connect(address: String): ActionResult {
        val r = adb.connect(address.trim())
        log(GLOBAL_LOG, "adb connect ${address.trim()}: ${r.combined}")
        return if (WirelessParser.connectSucceeded(r.combined)) ActionResult.ok(r.combined.lines().first().trim())
        else ActionResult.fail("Connect failed: ${r.combined.ifBlank { "exit ${r.exitCode}" }}")
    }

    suspend fun disconnect(address: String): ActionResult {
        val r = adb.disconnect(address.trim())
        return if (r.ok) ActionResult.ok(r.combined.ifBlank { "Disconnected $address" }) else ActionResult.fail(r.combined)
    }

    suspend fun discover(): List<MdnsService> = runCatching { adb.mdnsServices() }.getOrDefault(emptyList())

    // ================================================================ profiles, devices & settings

    fun assignProfile(serial: String, profileId: String) =
        mutate { it.copy(assignments = it.assignments + (serial to profileId)) }

    fun setAlias(serial: String, alias: String?) = mutate { s ->
        val clean = alias?.trim()?.takeIf { it.isNotEmpty() }
        s.copy(aliases = if (clean == null) s.aliases - serial else s.aliases + (serial to clean))
    }

    fun setAutoStart(serial: String, on: Boolean) {
        if (on) { userStopped.remove(serial); autoLimits.remove(serial) }
        mutate { s -> s.copy(autoStart = if (on) s.autoStart + serial else s.autoStart - serial) }
    }

    fun upsertProfile(profile: HeadunitProfile) = mutate { s ->
        val exists = s.profiles.any { it.id == profile.id }
        s.copy(profiles = if (exists) s.profiles.map { if (it.id == profile.id) profile else it } else s.profiles + profile)
    }

    /** Changes a profile that may have been deleted meanwhile; returns the new one, or null. */
    fun updateProfile(id: String, transform: (HeadunitProfile) -> HeadunitProfile): HeadunitProfile? {
        var changed: HeadunitProfile? = null
        mutate { s ->
            changed = s.profiles.find { it.id == id }?.let(transform)
            s.copy(profiles = s.profiles.map { p -> changed?.takeIf { it.id == p.id } ?: p })
        }
        return changed
    }

    fun deleteProfile(id: String) {
        if (id == HeadunitProfile.DEFAULT_ID) return
        mutate { s ->
            s.copy(
                profiles = s.profiles.filterNot { it.id == id },
                assignments = s.assignments.filterValues { it != id },
            )
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = mutate { it.copy(settings = transform(it.settings)) }

    /** The DHU command line a profile would produce (for the editor preview). */
    fun previewCommand(profile: HeadunitProfile): String {
        val generated = if (DhuIni.render(profile.dhu).isBlank()) null
        else "<app-data>/generated/${profile.id.take(8)}….ini"
        val exe = File(resolvedDhuPath()).name
        val usb = profile.transport == Transport.USB
        return (listOf(exe) + launcher.buildArgs(profile, profile.preferredLocalPort, "<serial>", generated, usb))
            .joinToString(" ") { if (' ' in it) "\"$it\"" else it }
    }

    fun exportConfig(target: File): ActionResult =
        runCatching { store.export(persisted.value, target) }
            .fold({ ActionResult.ok("Exported config to ${target.absolutePath}") }, { ActionResult.fail("Export failed: ${it.message}") })
            .also { notify(GLOBAL_LOG, it.message, it.ok) }

    /** Adds the profiles of another config. Existing profiles never change; see [ProfileImport]. */
    fun importProfiles(source: File): ActionResult =
        runCatching { store.read(source) }.fold({ other ->
            var added = emptyList<HeadunitProfile>()
            mutate { s -> ProfileImport.merge(s.profiles, other.profiles).let { added = it.added; s.copy(profiles = it.profiles) } }
            ActionResult.ok(
                if (added.isEmpty()) "Nothing new to import from ${source.name}"
                else "Imported ${added.size} profile(s) from ${source.name}: ${added.joinToString { it.name }}",
            )
        }, { ActionResult.fail("Import failed: ${it.message}") }).also { notify(GLOBAL_LOG, it.message, it.ok) }

    private fun mutate(transform: (PersistedState) -> PersistedState) {
        persisted.update(transform)
        scope.launch(Dispatchers.IO) { saveLatest() }
    }

    private val saveLock = Any()
    private var savedState = persisted.value

    /** Writes the current state unless it is already on disk. One writer at a time, so an older state never wins. */
    private fun saveLatest() = synchronized(saveLock) {
        val state = persisted.value
        if (state === savedState) return@synchronized
        runCatching { store.save(state) }
            .onSuccess { kept ->
                savedState = state
                if (kept != null) notify(GLOBAL_LOG, "The configuration that couldn't be read was kept as ${kept.path}")
            }
            .onFailure { notify(GLOBAL_LOG, "Couldn't save the configuration to ${store.file.path}: ${it.message ?: it::class.simpleName}", ok = false) }
    }

    // ================================================================ lifecycle

    /** Stops every DHU, route, mirror and logcat and removes our forwards. */
    fun shutdown() = runBlocking {
        routeJobs.keys.toList().forEach(::stopRoute)
        logcats.keys.toList().forEach { setLogcat(it, false) }
        val serials = sessionsLock.withLock { closed = true; (active.keys + starting.keys).toList() }
        coroutineScope { serials.forEach { launch { stop(it, reason = null, byUser = false) } } }
        mirrorProcesses.keys.toList().forEach(::stopMirror)
        saveLatest()
        scope.cancel()
    }

    // ================================================================ helpers

    private fun setSession(serial: String, status: SessionStatus) =
        sessionStatus.update { it + (serial to status) }

    private fun setServer(serial: String, status: ServerStatus) =
        serverStatus.update { it + (serial to status) }

    private fun fail(serial: String, message: String): SessionStatus.Failed {
        val f = SessionStatus.Failed(message)
        setSession(serial, f)
        log(serial, "ERROR: $message")
        return f
    }

    private fun notify(serial: String, message: String, ok: Boolean = true) {
        log(serial, message)
        appendRaw(MESSAGES, if (ok) message else "$FAILED$message")
        _messages.tryEmit(message)
    }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun log(key: String, line: String) = appendRaw(key, "${LocalTime.now().format(timeFmt)}  $line")

    private fun appendRaw(key: String, line: String) = _logs.update { it + (key to ((it[key] ?: LogBuffer()) + line)) }

    fun clearLog(key: String) = _logs.update { m -> m[key]?.let { m + (key to it.cleared()) } ?: m }

    private fun <T> StateFlow<PersistedState>.mapState(f: (PersistedState) -> T): StateFlow<T> =
        MutableStateFlow(f(value)).also { out -> scope.launch { collect { out.value = f(it) } } }

    private fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9._-]+"), "_")
    private fun timestamp() = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))

    companion object {
        const val GLOBAL_LOG = "__app__"
        /** What the app shows as pop-up messages, as a log for clients of the control API. */
        const val MESSAGES = "__messages__"
        /** What a failure starts with in [MESSAGES]. */
        const val FAILED = "ERROR: "
        fun logcatKey(serial: String) = "$serial#logcat"
        const val SERVER_HINT =
            "Android Auto opened. On the device: ⋮ menu → \"Start head unit server\" " +
                "(if the menu item is missing, enable developer mode: tap Version 10×)."
        private const val FIRST_VNC_PORT = 5901
        private const val MAX_REFUSED_PORTS = 10
        val SPEED_FACTORS = 0.1..50.0
        /** The .wav files shipped in DHU's voice folder. */
        val VOICE_SAMPLES = listOf(
            "navhome", "navwork", "navsoh", "navgoogle", "exitnav", "howlong", "showtraffic", "showalternateroute", "pause", "nextturn",
        )
        private val ANSI = Regex("\u001B\\[[0-9;]*[A-Za-z]")
        /** DHU colours some log lines (container runs with a TTY); strip the escape codes. */
        fun stripAnsi(s: String) = s.replace(ANSI, "")
        const val COMPANION_WIDTH = 380
        const val COMPANION_MIN_HEIGHT = 640
    }
}

internal fun PersistedState.profileFor(serial: String): HeadunitProfile {
    val id = assignments[serial]
    return profiles.firstOrNull { it.id == id }
        ?: profiles.firstOrNull { it.id == HeadunitProfile.DEFAULT_ID }
        ?: HeadunitProfile.default()
}

/** Guarantees the Default profile always exists. */
internal fun PersistedState.normalized(): PersistedState =
    if (profiles.any { it.id == HeadunitProfile.DEFAULT_ID }) this
    else copy(profiles = listOf(HeadunitProfile.default()) + profiles)
