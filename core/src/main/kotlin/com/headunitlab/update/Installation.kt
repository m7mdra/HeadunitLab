package com.headunitlab.update

import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import java.io.File
import java.io.IOException

/**
 * What install.sh has put on this computer. An update replaces exactly that, with the new release's own install.sh;
 * there is none for Windows.
 */
class Installation(
    home: File = File(System.getProperty("user.home")),
    private val os: Os = currentOs,
    applications: File = File("/Applications"),
    linuxApp: File = File("/opt/headunit-lab"),
) {
    /** The folder with the core that `hlab` in `~/.local/bin` belongs to, or null. */
    val core: File? = File(home, ".local/bin/hlab").takeIf { os != Os.WINDOWS && it.exists() }
        ?.canonicalFile?.parentFile?.parentFile?.takeIf { it.name.startsWith(CORE) }

    /** The installed app, where install.sh puts it. */
    val app: File? = when (os) {
        Os.MAC -> File(if (applications.canWrite()) applications else File(home, "Applications"), "Headunit Lab.app")
        Os.LINUX -> linuxApp
        Os.WINDOWS -> null
    }?.takeIf { it.isDirectory }

    private val appVersion: String? = runCatching {
        File(app!!, "${if (os == Os.MAC) "Contents" else "lib"}/app/Headunit Lab.cfg").useLines { lines -> lines.firstNotNullOf { APP_VERSION.find(it) }.groupValues[1] }
    }.getOrNull()

    private val coreVersion: String? = core?.name?.removePrefix(CORE)

    /** The older one of the installed core and app, which differ when only one of them was updated. */
    val oldest: String? = listOfNotNull(coreVersion, appVersion).reduceOrNull { a, b -> if (Releases.isNewer(a, b)) b else a }

    /** Whether [file] is part of the installed core. */
    fun owns(file: File): Boolean = core != null && file.canonicalFile.startsWith(core)

    fun replacesApp(version: String): Boolean = app != null && !isCurrent(appVersion, version)
    private fun replacesCore(version: String) = core != null && !isCurrent(coreVersion, version)

    /** Also true for a build from `main`, which can be newer than the latest release. */
    private fun isCurrent(installed: String?, version: String) = installed != null && (installed == version || Releases.isNewer(installed, version))

    /** Downloads what an update to [version] needs into [dir]. */
    @Throws(IOException::class)
    fun download(version: String, dir: File, releases: Releases = Releases(), onProgress: (Double) -> Unit = {}) {
        val needed = buildList<(String) -> Boolean> {
            add { it == SCRIPT }
            if (replacesCore(version)) add { it.startsWith(CORE) && it.endsWith(".zip") }
            if (replacesApp(version)) add { it.endsWith(if (os == Os.MAC) ".dmg" else ".deb") }
        }
        val files = releases.download(version, dir, onProgress) { name -> needed.any { it(name) } }
        if (needed.any { files.none { f -> it(f.name) } }) throw IOException("release $version doesn't have all the files for this computer")
    }

    /** The command that installs what [download] put in [dir]. */
    fun command(version: String, dir: File): List<String> {
        val what = if (!replacesCore(version)) "--gui" else if (!replacesApp(version)) "--core" else "--all"
        return listOf("sh", File(dir, SCRIPT).path, what, "--from", dir.path) + (core?.let { listOf("--prefix", it.parent) }.orEmpty())
    }

    private companion object {
        const val SCRIPT = "install.sh"
        const val CORE = "headunit-lab-core-"
        val APP_VERSION = Regex("jpackage\\.app-version=(\\S+)")
    }
}
