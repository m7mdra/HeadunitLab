package com.headunitmanager.platform

import java.io.File

enum class Os { MAC, WINDOWS, LINUX }

val currentOs: Os = System.getProperty("os.name").lowercase().let {
    when {
        "mac" in it || "darwin" in it -> Os.MAC
        "win" in it -> Os.WINDOWS
        else -> Os.LINUX
    }
}

/** Finds `adb` and `desktop-head-unit` in the Android SDK when the user hasn't set explicit paths. */
object SdkLocator {
    private val exe = if (currentOs == Os.WINDOWS) ".exe" else ""

    fun sdkCandidates(): List<File> {
        val home = System.getProperty("user.home")
        val env = listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT")).map(::File)
        val defaults = when (currentOs) {
            Os.MAC -> listOf(File(home, "Library/Android/sdk"))
            Os.WINDOWS -> listOfNotNull(System.getenv("LOCALAPPDATA")?.let { File(it, "Android/Sdk") })
            Os.LINUX -> listOf(File(home, "Android/Sdk"), File(home, "Android/sdk"))
        }
        return (env + defaults).filter { it.isDirectory }.distinct()
    }

    fun findAdb(): String? =
        sdkCandidates().map { File(it, "platform-tools/adb$exe") }.firstOrNull { it.canExecute() }?.absolutePath
            ?: findOnPath("adb$exe")

    fun findDhu(): String? =
        sdkCandidates().map { File(it, "extras/google/auto/desktop-head-unit$exe") }
            .firstOrNull { it.canExecute() }?.absolutePath
            ?: findOnPath("desktop-head-unit$exe")

    /** scrcpy from PATH, Homebrew, snap, winget or scoop. */
    fun findScrcpy(): String? {
        val home = System.getProperty("user.home")
        val extra = listOfNotNull(
            "/snap/bin/scrcpy",
            System.getenv("LOCALAPPDATA")?.let { "$it/Microsoft/WinGet/Links/scrcpy.exe" },
            "$home/scoop/shims/scrcpy.exe",
        ).map(::File)
        return findOnPath("scrcpy$exe") ?: extra.firstOrNull { it.canExecute() }?.absolutePath
    }

    /**
     * GUI apps launched from Finder/Dock don't inherit the shell PATH, so we also check common
     * Homebrew locations explicitly.
     */
    private fun findOnPath(name: String): String? {
        val path = System.getenv("PATH").orEmpty().split(File.pathSeparator) +
            listOf("/opt/homebrew/bin", "/usr/local/bin")
        return path.map { File(it, name) }.firstOrNull { it.canExecute() }?.absolutePath
    }
}
