package com.headunitmanager.store

import com.headunitmanager.model.PersistedState
import com.headunitmanager.platform.Os
import com.headunitmanager.platform.currentOs
import kotlinx.serialization.json.Json
import java.io.File

/** Persists settings, profiles and device→profile assignments as JSON in the per-user app data folder. */
class StateStore(private val file: File = defaultFile()) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): PersistedState = runCatching {
        if (file.exists()) json.decodeFromString<PersistedState>(file.readText()) else PersistedState()
    }.getOrElse {
        System.err.println("HeadunitManager: could not read ${file.path}: ${it.message}; using defaults")
        PersistedState()
    }

    fun save(state: PersistedState) {
        file.parentFile.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(PersistedState.serializer(), state))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        fun defaultFile(): File {
            val home = System.getProperty("user.home")
            val dir = when (currentOs) {
                Os.MAC -> File(home, "Library/Application Support/HeadunitManager")
                Os.WINDOWS -> File(System.getenv("APPDATA") ?: home, "HeadunitManager")
                Os.LINUX -> File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config", "HeadunitManager")
            }
            return File(dir, "state.json")
        }
    }
}
