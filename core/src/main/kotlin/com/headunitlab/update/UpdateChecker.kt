package com.headunitlab.update

import com.headunitlab.control.EngineHost
import com.headunitlab.store.StateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException

/**
 * Tells when a release newer than [current] is out. The answer is kept in [dataDir]: engines that start often (every
 * `hlab` command can start one) still ask GitHub only once a day, and `hlab` itself can read it without asking.
 */
class UpdateChecker(
    val current: String = EngineHost.VERSION,
    dataDir: File = StateStore.appDataDir(),
    private val fetch: () -> String = { Releases().latestVersion() },
) {
    /** Holds the latest version; its modification time is when that was asked. */
    private val known = File(dataDir, "latest-release")

    private val _update = MutableStateFlow<String?>(null)
    /** The version to update to, or null if there is none or it isn't known. */
    val update: StateFlow<String?> = _update.asStateFlow()

    /** Checks once a day for as long as [enabled] is true. */
    suspend fun run(enabled: Flow<Boolean>, log: (String) -> Unit) = enabled.distinctUntilChanged().collectLatest { on ->
        if (!on) { _update.value = null; known.delete() }
        while (on) {
            _update.value = lastKnown()
            if (isDue()) try {
                check()?.let { log("Version $it is available (this is $current): ${Releases.page(it)}") }
            } catch (e: IOException) {
                log("Couldn't check for a new version: ${e.message ?: e::class.simpleName}")
            }
            delay(HOUR_MS)
        }
    }

    /** The version to update to as of the last check, or null. Doesn't ask GitHub. */
    fun lastKnown(): String? = newer(runCatching { known.readText().trim() }.getOrDefault(""))

    /** Asks GitHub now. Returns the version to update to, or null if [current] is the latest. */
    @Throws(IOException::class)
    suspend fun check(): String? {
        val latest = runInterruptible(Dispatchers.IO) { fetch() }
        _update.value = newer(latest)
        runCatching { known.parentFile.mkdirs(); known.writeText(latest) }
        return newer(latest)
    }

    private fun newer(latest: String) = latest.takeIf { Releases.isNewer(it, current) }

    private fun isDue() = System.currentTimeMillis() - known.lastModified() !in 0 until 24 * HOUR_MS

    private companion object { const val HOUR_MS = 3_600_000L }
}
