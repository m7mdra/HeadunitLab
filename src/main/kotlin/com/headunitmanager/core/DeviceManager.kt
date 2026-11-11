package com.headunitmanager.core

import com.headunitmanager.adb.AdbClient
import com.headunitmanager.adb.AdbParser
import com.headunitmanager.dhu.DhuLauncher
import com.headunitmanager.dhu.DhuProcess
import com.headunitmanager.mirror.MirrorLauncher
import com.headunitmanager.model.AdbDevice
import com.headunitmanager.model.AppSettings
import com.headunitmanager.model.DeviceRow
import com.headunitmanager.model.ForwardMode
import com.headunitmanager.model.HeadunitProfile
import com.headunitmanager.model.PersistedState
import com.headunitmanager.model.ServerStatus
import com.headunitmanager.model.SessionStatus
import com.headunitmanager.platform.SdkLocator
import com.headunitmanager.platform.WindowFocuser
import com.headunitmanager.store.StateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Owns device discovery, per-device DHU sessions, port allocation and persistence.
 * The UI only observes [rows] / [settings] / [profiles] / [logs] and calls the action methods.
 */
class DeviceManager(
    val store: StateStore = StateStore(),
    private val portAllocator: PortAllocator = PortAllocator(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val persisted = MutableStateFlow(store.load().normalized())
    val settings: StateFlow<AppSettings> = persisted.mapState { it.settings }
    val profiles: StateFlow<List<HeadunitProfile>> = persisted.mapState { it.profiles }

    private val devices = MutableStateFlow<List<AdbDevice>>(emptyList())
    private val serverStatus = MutableStateFlow<Map<String, ServerStatus>>(emptyMap())
    private val sessionStatus = MutableStateFlow<Map<String, SessionStatus>>(emptyMap())

    private val mirroring = MutableStateFlow<Set<String>>(emptySet())
    private val mirrorProcesses = java.util.concurrent.ConcurrentHashMap<String, Process>()

    private val _mirrorAvailable = MutableStateFlow(false)
    /** True when scrcpy (or the configured mirroring tool) is installed. */
    val mirrorAvailable: StateFlow<Boolean> = _mirrorAvailable.asStateFlow()

    private val _adbError = MutableStateFlow<String?>(null)
    val adbError: StateFlow<String?> = _adbError.asStateFlow()

    private val _logs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** Keyed by serial; [GLOBAL_LOG] holds app-level messages. */
    val logs: StateFlow<Map<String, List<String>>> = _logs.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** One-shot user-facing messages (snackbar). */
    val messages: SharedFlow<String> = _messages

    val rows: StateFlow<List<DeviceRow>> =
        combine(devices, serverStatus, sessionStatus, persisted, mirroring) { devs, servers, sessions, state, mirrored ->
            devs.map { d ->
                DeviceRow(
                    device = d,
                    profile = state.profileFor(d.serial),
                    serverStatus = servers[d.serial] ?: ServerStatus.UNKNOWN,
                    session = sessions[d.serial] ?: SessionStatus.Idle,
                    mirroring = d.serial in mirrored,
                )
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val adb = AdbClient(adbPath = ::resolvedAdbPath)
    val launcher = DhuLauncher(
        dhuPath = ::resolvedDhuPath,
        generatedConfigDir = File(StateStore.appDataDir(), "generated"),
    )
    private val mirrorLauncher = MirrorLauncher(mirrorPath = ::resolvedMirrorPath, adbPath = ::resolvedAdbPath)

    private class ActiveSession(
        val device: AdbDevice,
        val localPort: Int,
        val forwardMode: ForwardMode,
        /** False when we reused a forward someone else created; we then leave it in place on stop. */
        val ownsForward: Boolean,
        var dhu: DhuProcess? = null,
        var stoppedByUser: Boolean = false,
    )

    private val sessionsLock = Mutex()
    private val active = mutableMapOf<String, ActiveSession>()
    /** Serials currently inside start()/stop(), to ignore double clicks. */
    private val busy = mutableSetOf<String>()

    // ---------------------------------------------------------------- paths

    fun resolvedAdbPath(): String =
        settings.value.adbPath.ifBlank { SdkLocator.findAdb() ?: "adb" }

    fun resolvedDhuPath(): String =
        settings.value.dhuPath.ifBlank { SdkLocator.findDhu() ?: "desktop-head-unit" }

    fun resolvedMirrorPath(): String? =
        settings.value.mirrorPath.ifBlank { null } ?: SdkLocator.findScrcpy()

    // ---------------------------------------------------------------- polling

    fun startPolling() {
        scope.launch {
            log(GLOBAL_LOG, "Config: ${store.file.absolutePath} (${store.source.label})")
            log(GLOBAL_LOG, "adb: ${resolvedAdbPath()}")
            log(GLOBAL_LOG, "DHU: ${resolvedDhuPath()}")
            val mirror = resolvedMirrorPath()
            log(GLOBAL_LOG, "Mirroring: " + when {
                mirror == null -> "scrcpy not found — Mirror button hidden"
                mirrorLauncher.isAvailable() -> mirror
                else -> "$mirror is not a working scrcpy — Mirror button hidden"
            })
            while (isActive) {
                refresh()
                delay(settings.value.pollIntervalMs.coerceAtLeast(500))
            }
        }
    }

    suspend fun refresh() {
        _mirrorAvailable.value = mirrorLauncher.isAvailable()
        val list = try {
            adb.listDevices().also { _adbError.value = null }
        } catch (e: Exception) {
            _adbError.value = "adb unavailable: ${e.message ?: e::class.simpleName}"
            return
        }
        devices.value = list
        handleDisconnects(list)
        refreshServerStatuses(list)
    }

    private suspend fun handleDisconnects(list: List<AdbDevice>) {
        val usable = list.filter { it.state.isUsable }.map { it.serial }.toSet()
        // scrcpy can't outlive its device; stop our handle on it either way.
        mirrorProcesses.keys.filter { it !in usable }.forEach(::stopMirror)
        if (!settings.value.autoStopOnDisconnect) return
        val gone = sessionsLock.withLock { active.keys.filter { it !in usable } }
        gone.forEach { serial ->
            log(serial, "Device disconnected — stopping DHU")
            stop(serial, reason = "Device disconnected")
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

    // ---------------------------------------------------------------- head unit server

    /**
     * Opens Android Auto on the device. Starting the head unit server is up to the user
     * (⋮ menu → "Start head unit server"); the status poll picks it up automatically.
     */
    fun openAndroidAuto(serial: String) {
        scope.launch {
            try {
                if (!adb.isPackageInstalled(serial, AppSettings.AA_PACKAGE)) {
                    notify(serial, "Android Auto is not installed on $serial")
                    return@launch
                }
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
                if (opened) notify(serial, SERVER_HINT)
                else notify(serial, "Couldn't open Android Auto on $serial — open it from Settings → Connected devices → Android Auto. See the device log for details.")
            } catch (e: Exception) {
                notify(serial, "Couldn't open Android Auto: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- screen mirroring

    fun toggleMirror(serial: String) {
        if (mirrorProcesses.containsKey(serial)) stopMirror(serial) else startMirror(serial)
    }

    private fun startMirror(serial: String) {
        val device = devices.value.firstOrNull { it.serial == serial } ?: return
        try {
            val ref = java.util.concurrent.atomic.AtomicReference<Process>()
            val process = mirrorLauncher.launch(
                serial = serial,
                name = device.displayName,
                argsTemplate = settings.value.mirrorArgsTemplate,
                scope = scope,
                onLog = { log(serial, "[mirror] $it") },
                onExit = { code ->
                    // Only clear state if this is still the current process for the device.
                    val mine = ref.get()
                    if (mine != null && mirrorProcesses.remove(serial, mine)) {
                        mirroring.update { it - serial }
                        log(serial, "Mirroring ended (code $code)")
                        if (code != 0 && code != 143) notify(serial, "Mirroring for ${device.displayName} exited with code $code — see log")
                    }
                },
            )
            ref.set(process)
            mirrorProcesses[serial] = process
            mirroring.update { it + serial }
        } catch (e: Exception) {
            notify(serial, e.message ?: "Couldn't start mirroring")
        }
    }

    private fun stopMirror(serial: String) {
        val p = mirrorProcesses.remove(serial) ?: return
        mirroring.update { it - serial }
        p.destroy()
        log(serial, "Mirroring stopped")
    }

    // ---------------------------------------------------------------- DHU sessions

    fun start(serial: String) {
        scope.launch { startInternal(serial) }
    }

    private suspend fun startInternal(serial: String) {
        sessionsLock.withLock {
            if (serial in busy || serial in active) return
            busy += serial
        }
        var session: ActiveSession? = null
        try {
            val device = devices.value.firstOrNull { it.serial == serial }
                ?: return fail(serial, "Device not connected")
            if (!device.state.isUsable) return fail(serial, "Device is ${device.state.label.lowercase()}")

            val profile = persisted.value.profileFor(serial)
            val dhuPath = resolvedDhuPath()
            if (!File(dhuPath).canExecute()) {
                return fail(serial, "Desktop Head Unit not found. Install it via SDK Manager → SDK Tools → Android Auto Desktop Head Unit, or set its path in Settings.")
            }

            setSession(serial, SessionStatus.Starting("Checking head unit server"))
            if (!adb.isListening(serial, profile.remotePort)) {
                setServer(serial, ServerStatus.NOT_RUNNING)
                return fail(serial, "Head unit server not running. Click \"Open Android Auto\", then ⋮ → Start head unit server.")
            }

            setSession(serial, SessionStatus.Starting("Forwarding port"))
            session = setUpForward(device, profile)
            log(serial, "Forward: host tcp:${session.localPort} → device tcp:${profile.remotePort} (${session.forwardMode}${if (session.ownsForward) "" else ", reused"})")

            setSession(serial, SessionStatus.Starting("Launching DHU"))
            val created = session
            val dhu = launcher.launch(
                serial = serial,
                localPort = created.localPort,
                profile = profile,
                scope = scope,
                onLog = { line -> log(serial, line) },
                onExit = { code -> scope.launch { onDhuExit(serial, created, code) } },
            )
            created.dhu = dhu
            sessionsLock.withLock { active[serial] = created }
            setSession(serial, SessionStatus.Running(created.localPort, dhu.pid))

            if (settings.value.focusOnStart) {
                delay(1500) // give DHU time to create its window
                if (dhu.isAlive) WindowFocuser.focus(dhu.pid)
            }
        } catch (e: Exception) {
            session?.let { cleanupForward(it) }
            fail(serial, e.message ?: e::class.simpleName.orEmpty())
        } finally {
            sessionsLock.withLock { busy -= serial }
        }
    }

    private suspend fun setUpForward(device: AdbDevice, profile: HeadunitProfile): ActiveSession {
        val mode = if (device.isEmulator) profile.forwardMode else ForwardMode.ADB_FORWARD
        val reservedBySessions = sessionsLock.withLock { active.values.map { it.localPort }.toSet() }

        if (mode == ForwardMode.ADB_FORWARD) {
            // Reuse a forward that already points at this device's head unit server.
            adb.existingForwards(device.serial, profile.remotePort)
                .firstOrNull { it !in reservedBySessions }
                ?.let { return ActiveSession(device, it, mode, ownsForward = false) }
        }

        val reserved = reservedBySessions + adb.allForwardedHostPorts()
        val port = portAllocator.allocate(profile.preferredLocalPort, reserved)
        adb.forward(device, port, profile.remotePort, mode)
        return ActiveSession(device, port, mode, ownsForward = true)
    }

    private suspend fun onDhuExit(serial: String, session: ActiveSession, code: Int) {
        val isCurrent = sessionsLock.withLock {
            if (active[serial] === session) { active.remove(serial); true } else false
        }
        if (!isCurrent) return
        cleanupForward(session)
        log(serial, "DHU exited with code $code")
        if (session.stoppedByUser || code == 0) setSession(serial, SessionStatus.Idle)
        else setSession(serial, SessionStatus.Failed("DHU exited with code $code — see log"))
    }

    fun stop(serial: String) {
        scope.launch { stop(serial, reason = null) }
    }

    private suspend fun stop(serial: String, reason: String?) {
        val session = sessionsLock.withLock { active.remove(serial) } ?: return
        session.stoppedByUser = true
        session.dhu?.stop()
        cleanupForward(session)
        setSession(serial, if (reason == null) SessionStatus.Idle else SessionStatus.Failed(reason))
        log(serial, "Stopped${reason?.let { " ($it)" } ?: ""}")
    }

    private suspend fun cleanupForward(session: ActiveSession) {
        if (!session.ownsForward) return
        runCatching { adb.removeForward(session.device, session.localPort, session.forwardMode) }
    }

    fun focus(serial: String) {
        scope.launch {
            val pid = sessionsLock.withLock { active[serial]?.dhu?.pid } ?: return@launch
            if (!WindowFocuser.focus(pid)) {
                notify(serial, "Couldn't bring DHU to front (macOS: allow HeadunitManager under Privacy & Security → Accessibility/Automation)")
            }
        }
    }

    /** Stops every DHU and removes our forwards. Called on app exit. */
    fun shutdown() = runBlocking {
        val serials = sessionsLock.withLock { active.keys.toList() }
        serials.forEach { stop(it, reason = null) }
        mirrorProcesses.keys.toList().forEach(::stopMirror)
        scope.cancel()
    }

    // ---------------------------------------------------------------- profiles & settings

    fun assignProfile(serial: String, profileId: String) =
        mutate { it.copy(assignments = it.assignments + (serial to profileId)) }

    fun upsertProfile(profile: HeadunitProfile) = mutate { s ->
        val exists = s.profiles.any { it.id == profile.id }
        s.copy(profiles = if (exists) s.profiles.map { if (it.id == profile.id) profile else it } else s.profiles + profile)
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
        val generated = if (com.headunitmanager.dhu.DhuIni.render(profile.dhu).isBlank()) null
        else "<app-data>/generated/${profile.id.take(8)}….ini"
        val exe = File(resolvedDhuPath()).name
        return (listOf(exe) + launcher.buildArgs(profile, profile.preferredLocalPort, "<serial>", generated))
            .joinToString(" ") { if (' ' in it) "\"$it\"" else it }
    }

    /** Saves the current settings, profiles and assignments to [target] for sharing. */
    fun exportConfig(target: File) {
        runCatching { store.export(persisted.value, target) }
            .onSuccess { notify(GLOBAL_LOG, "Exported config to ${target.absolutePath}") }
            .onFailure { notify(GLOBAL_LOG, "Export failed: ${it.message}") }
    }

    /** Merges profiles from another config file (same id = replaced). Settings are left untouched. */
    fun importProfiles(source: File) {
        runCatching { store.read(source) }
            .onSuccess { other ->
                other.profiles.forEach(::upsertProfile)
                notify(GLOBAL_LOG, "Imported ${other.profiles.size} profile(s) from ${source.name}")
            }
            .onFailure { notify(GLOBAL_LOG, "Import failed: ${it.message}") }
    }

    private fun mutate(transform: (PersistedState) -> PersistedState) {
        val next = persisted.updateAndGet(transform)
        scope.launch(Dispatchers.IO) { runCatching { store.save(next) } }
    }

    // ---------------------------------------------------------------- helpers

    private fun setSession(serial: String, status: SessionStatus) =
        sessionStatus.update { it + (serial to status) }

    private fun setServer(serial: String, status: ServerStatus) =
        serverStatus.update { it + (serial to status) }

    private fun fail(serial: String, message: String) {
        setSession(serial, SessionStatus.Failed(message))
        log(serial, "ERROR: $message")
    }

    private fun notify(serial: String, message: String) {
        log(serial, message)
        _messages.tryEmit(message)
    }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun log(key: String, line: String) {
        val stamped = "${LocalTime.now().format(timeFmt)}  $line"
        _logs.update { m ->
            val list = (m[key] ?: emptyList()) + stamped
            m + (key to if (list.size > MAX_LOG_LINES) list.takeLast(MAX_LOG_LINES) else list)
        }
    }

    fun clearLog(key: String) = _logs.update { it - key }

    private fun <T> StateFlow<PersistedState>.mapState(f: (PersistedState) -> T): StateFlow<T> =
        MutableStateFlow(f(value)).also { out -> scope.launch { collect { out.value = f(it) } } }

    companion object {
        const val GLOBAL_LOG = "__app__"
        const val SERVER_HINT =
            "Android Auto opened. On the device: ⋮ menu → \"Start head unit server\" " +
                "(if the menu item is missing, enable developer mode: tap Version 10×)."
        const val MAX_LOG_LINES = 2000
    }
}

private fun <T> MutableStateFlow<T>.updateAndGet(f: (T) -> T): T {
    while (true) {
        val prev = value
        val next = f(prev)
        if (compareAndSet(prev, next)) return next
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
