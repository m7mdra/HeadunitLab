package com.headunitlab.store

import com.headunitlab.model.PersistedState
import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import kotlinx.serialization.json.Json
import java.io.File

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

    fun load(): PersistedState = runCatching {
        if (file.exists()) json.decodeFromString<PersistedState>(file.readText()) else PersistedState()
    }.getOrElse {
        System.err.println("HeadunitManager: could not read ${file.path}: ${it.message}; using defaults")
        PersistedState()
    }

    fun save(state: PersistedState) = write(file, state)

    /** Writes [state] to any file, e.g. to share a setup with the team. */
    fun export(state: PersistedState, target: File) = write(target, state)

    /** Reads a config file without making it the active one. */
    fun read(source: File): PersistedState = json.decodeFromString(source.readText())

    private fun write(target: File, state: PersistedState) {
        target.absoluteFile.parentFile.mkdirs()
        val tmp = File(target.absoluteFile.parentFile, target.name + ".tmp")
        tmp.writeText(json.encodeToString(PersistedState.serializer(), state))
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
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
         * 2. `HEADUNIT_MANAGER_CONFIG` environment variable
         * 3. `headunit-manager.json` in the working directory (if it exists)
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
