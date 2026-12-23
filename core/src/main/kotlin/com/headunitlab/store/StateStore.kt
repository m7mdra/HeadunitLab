package com.headunitlab.store

import com.headunitlab.model.PersistedState
import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Persists settings, profiles and device→profile assignments as JSON.
 *
 * The file is chosen at startup by [resolve]; changes made in the app are written back to it,
 * so a shared config (e.g. committed to a repo) stays the single source of truth.
 */
class StateStore(val file: File = defaultFile(), val source: Source = Source.DEFAULT) {

    enum class Source(val label: String) {
        ARGUMENT("--config argument"),
        ENVIRONMENT("$ENV_VAR environment variable"),
        WORKING_DIR("$LOCAL_FILE_NAME in the working directory"),
        DEFAULT("per-user default"),
    }

    /** Why the last [load] fell back to defaults, for the user; null if the file was fine or doesn't exist yet. */
    @Volatile var loadProblem: String? = null
        private set

    /** Set while [file] holds something we couldn't read: it is copied aside before the first save. */
    private var unreadable = false

    fun load(): PersistedState {
        loadProblem = null
        unreadable = false
        if (!file.exists()) return PersistedState()
        return runCatching { read(file) }.getOrElse {
            unreadable = true
            loadProblem = "Couldn't read ${file.path}, so defaults are in use: ${it.message?.lineSequence()?.first() ?: it::class.simpleName}. " +
                "The file is copied to ${file.name}.bad-<time> before anything is saved."
            PersistedState()
        }
    }

    /** Saves [state] to [file]. Returns the copy made of a file [load] couldn't read, if any. */
    fun save(state: PersistedState): File? {
        // If the copy fails this throws, and the original stays as it is.
        val kept = if (unreadable && file.exists()) keepCopy() else null
        write(file, state)
        unreadable = false
        return kept
    }

    private fun keepCopy(): File {
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val real = file.canonicalFile
        return File(real.parentFile, "${file.name}.bad-$time").also { Files.copy(real.toPath(), it.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }

    /** Writes [state] to any file, e.g. to share a setup with the team. */
    fun export(state: PersistedState, target: File) = write(target, state)

    /** Reads a config file without making it the active one. */
    fun read(source: File): PersistedState = json.decodeFromString(source.readText())

    /** Replaces [target] in one step, so a reader or a crash never sees a missing or half-written file. */
    private fun write(target: File, state: PersistedState) {
        // Follow a symlink, so a linked config (e.g. in a dotfiles repo) stays linked.
        val real = if (target.exists()) target.canonicalFile else target.absoluteFile
        real.parentFile.mkdirs()
        val tmp = File(real.parentFile, "${real.name}.${UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(json.encodeToString(PersistedState.serializer(), state))
            try {
                Files.move(tmp.toPath(), real.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), real.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    companion object {
        const val ENV_VAR = "HEADUNIT_LAB_CONFIG"
        const val LOCAL_FILE_NAME = "headunit-lab.json"

        /** Names from before the rename to Headunit Lab, still honoured. */
        const val LEGACY_ENV_VAR = "HEADUNIT_MANAGER_CONFIG"
        const val LEGACY_LOCAL_FILE_NAME = "headunit-manager.json"
        private const val LEGACY_DIR_NAME = "HeadunitManager"
        private const val DIR_NAME = "HeadunitLab"

        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            // An enum value from a newer version falls back to that field's default instead of failing the file.
            coerceInputValues = true
            encodeDefaults = false
            explicitNulls = false
        }

        private fun dataRoot(): File {
            val home = System.getProperty("user.home")
            return when (currentOs) {
                Os.MAC -> File(home, "Library/Application Support")
                Os.WINDOWS -> File(System.getenv("APPDATA") ?: home)
                Os.LINUX -> File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config")
            }
        }

        /**
         * Per-user app data folder. Generated DHU configs also live here. Data from before the rename
         * (…/HeadunitManager) is moved over once.
         */
        fun appDataDir(): File {
            val dir = File(dataRoot(), DIR_NAME)
            if (!dir.exists()) {
                val legacy = File(dataRoot(), LEGACY_DIR_NAME)
                if (legacy.isDirectory) runCatching { legacy.renameTo(dir) }
            }
            return dir
        }

        fun defaultFile(): File = File(appDataDir(), "state.json")

        /**
         * Picks the config file at startup, first match wins:
         * 1. `--config <file>` / `--config=<file>` argument
         * 2. `HEADUNIT_LAB_CONFIG` environment variable (falls back to `HEADUNIT_MANAGER_CONFIG`)
         * 3. `headunit-lab.json` in the working directory (falls back to `headunit-manager.json`)
         * 4. per-user default
         */
        fun resolve(
            args: Array<String>,
            env: (String) -> String? = System::getenv,
            workingDir: File = File(System.getProperty("user.dir")),
        ): StateStore {
            configArg(args)?.let { return StateStore(File(it).absoluteFile, Source.ARGUMENT) }
            (env(ENV_VAR) ?: env(LEGACY_ENV_VAR))?.takeIf { it.isNotBlank() }
                ?.let { return StateStore(File(it).absoluteFile, Source.ENVIRONMENT) }
            listOf(LOCAL_FILE_NAME, LEGACY_LOCAL_FILE_NAME).map { File(workingDir, it) }.firstOrNull { it.isFile }
                ?.let { return StateStore(it.absoluteFile, Source.WORKING_DIR) }
            return StateStore(defaultFile(), Source.DEFAULT)
        }

        internal fun configArg(args: Array<String>): String? {
            args.forEachIndexed { i, a ->
                if (a.startsWith("--config=")) return a.removePrefix("--config=").ifBlank { null }
                if (a == "--config" || a == "-c") return args.getOrNull(i + 1)
            }
            return null
        }
    }
}
