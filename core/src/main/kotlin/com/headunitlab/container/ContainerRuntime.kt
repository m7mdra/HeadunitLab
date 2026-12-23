package com.headunitlab.container

import com.headunitlab.adb.ProcessResult
import com.headunitlab.adb.ProcessTimeoutException
import com.headunitlab.adb.runToEnd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import com.headunitlab.platform.Os
import com.headunitlab.platform.currentOs
import java.io.File
import java.security.MessageDigest

/**
 * Runs DHU inside a Linux container (docker/dhu) for the embedded display mode.
 * Works with Docker Desktop, OrbStack, Colima or plain Docker — anything that provides the `docker` CLI.
 */
class ContainerRuntime(
    private val dockerPathSetting: () -> String,
    private val workDir: File,
) {
    /** Bundled build context (copied from docker/dhu at build time). */
    private val contextFiles = listOf("Dockerfile", "entrypoint.sh", "container.ini")

    fun dockerPath(): String = dockerPathSetting().ifBlank { findDocker() ?: "docker" }

    /**
     * Apps started from Finder/Dock get a minimal PATH. The docker CLI then can't find its helpers
     * (e.g. Docker Desktop's `docker-credential-desktop`, which fails `docker build`), so every docker call gets
     * a PATH with docker's own folder (and the folder its symlink points to) plus the usual install locations.
     */
    fun dockerEnvPath(): String {
        val home = System.getProperty("user.home")
        val docker = File(dockerPath())
        val dirs = listOfNotNull(
            docker.absoluteFile.parentFile?.path,
            runCatching { docker.toPath().toRealPath().parent?.toString() }.getOrNull(),
            "/usr/local/bin", "/opt/homebrew/bin", "/Applications/Docker.app/Contents/Resources/bin",
            "$home/.docker/bin", "$home/.orbstack/bin", "$home/.colima/bin",
        ) + System.getenv("PATH").orEmpty().split(File.pathSeparator) + listOf("/usr/bin", "/bin", "/usr/sbin", "/sbin")
        return dirs.filter { it.isNotBlank() }.distinct().joinToString(File.pathSeparator)
    }

    /** A ProcessBuilder for `docker <args>` with [dockerEnvPath]. */
    fun processBuilder(args: List<String>): ProcessBuilder =
        ProcessBuilder(listOf(dockerPath()) + args).apply { environment()["PATH"] = dockerEnvPath() }

    private suspend fun docker(args: List<String>, timeoutMs: Long): ProcessResult =
        try {
            processBuilder(args).runToEnd(timeoutMs)
        } catch (_: ProcessTimeoutException) {
            ProcessResult(-1, "", "timed out")
        }

    /** The image tag changes whenever the bundled Dockerfile/entrypoint change, so updates rebuild it. */
    val imageTag: String by lazy {
        val md = MessageDigest.getInstance("SHA-256")
        contextFiles.forEach { md.update(resource(it)) }
        "headunit-lab-dhu:" + md.digest().take(6).joinToString("") { "%02x".format(it) }
    }

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/dhu-container/$name")?.use { it.readBytes() }
            ?: throw IllegalStateException("Missing bundled container file $name")

    /** Null when Docker is usable, otherwise a user-facing explanation. */
    suspend fun problem(): String? {
        val r = runCatching { docker(listOf("info", "--format", "{{.ServerVersion}}"), 15_000) }
            .getOrElse { return "Docker not found. Install Docker Desktop or OrbStack (or set the docker path in Settings)." }
        return if (r.ok) null else "Docker isn't running: ${r.combined.lines().firstOrNull { it.isNotBlank() } ?: "start Docker Desktop / OrbStack"}"
    }

    suspend fun imageExists(): Boolean =
        docker(listOf("image", "inspect", imageTag), 15_000).ok

    /** Builds the image (several minutes the first time: downloads Debian packages and DHU from Google). */
    suspend fun buildImage(onLog: (String) -> Unit) {
        val dir = File(workDir, "dhu-container").apply { mkdirs() }
        contextFiles.forEach { File(dir, it).writeBytes(resource(it)) }
        File(dir, "entrypoint.sh").setExecutable(true)
        onLog("$ docker build --platform linux/amd64 -t $imageTag ${dir.path}")
        val p = processBuilder(listOf("build", "--platform", "linux/amd64", "-t", imageTag, dir.path))
            .redirectErrorStream(true).start()
        p.outputStream.close()
        val code = coroutineScope {
            launch(Dispatchers.IO) { p.inputStream.bufferedReader().useLines { lines -> lines.forEach { onLog("[build] $it") } } }
            // Cancelling the start ends the build too.
            try { runInterruptible(Dispatchers.IO) { p.waitFor() } } finally { p.destroy() }
        }
        if (code != 0) throw IllegalStateException("Building the DHU image failed — see the log")
    }

    data class RunSpec(
        val name: String,
        val hostAdbPort: Int,
        val vncPort: Int,
        val vncPassword: String,
        /** host file → path inside the container */
        val mounts: Map<File, String>,
        /** Extra args for desktop-head-unit (e.g. `-c /config/profile.ini`). */
        val dhuArgs: List<String>,
    )

    /** `docker run` attached (with a TTY so DHU logs aren't buffered); the process lives as long as the container. */
    fun run(spec: RunSpec): Process {
        val cmd = mutableListOf(
            "run", "--rm", "-t", "--name", spec.name, "--platform", "linux/amd64",
            "--label", LABEL,
            "--add-host=host.docker.internal:host-gateway",
            "-e", "ADB_PORT=${spec.hostAdbPort}", "-e", "VNC_PASSWORD", // its value comes from the environment: arguments show up in the process list
            "-p", "127.0.0.1:${spec.vncPort}:5900",
        )
        spec.mounts.forEach { (host, inside) -> cmd += listOf("-v", "${host.absolutePath}:$inside:ro") }
        cmd += imageTag
        cmd += spec.dhuArgs
        return processBuilder(cmd).apply { environment()["VNC_PASSWORD"] = spec.vncPassword }
            .redirectErrorStream(true).start().also { it.outputStream.close() }
    }

    /** Long-lived writer into the container's DHU command pipe. */
    fun commandChannel(name: String): Process =
        processBuilder(listOf("exec", "-i", name, "sh", "-c", "cat > /tmp/dhu.in"))
            .redirectErrorStream(true).start()

    suspend fun pipeReady(name: String): Boolean =
        docker(listOf("exec", name, "test", "-p", "/tmp/dhu.in"), 10_000).ok

    suspend fun copyOut(name: String, inside: String, target: File): Boolean =
        docker(listOf("cp", "$name:$inside", target.absolutePath), 20_000).ok

    suspend fun copyIn(name: String, local: File, inside: String): Boolean =
        docker(listOf("cp", local.absolutePath, "$name:$inside"), 20_000).ok

    suspend fun remove(name: String) {
        runCatching { docker(listOf("rm", "-f", name), 20_000) }
    }

    /** Removes containers left behind by a previous run of the app (e.g. after a crash). */
    suspend fun removeStale() {
        val r = runCatching { docker(listOf("ps", "-aq", "--filter", "label=$LABEL"), 10_000) }.getOrNull() ?: return
        val ids = r.stdout.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (ids.isNotEmpty()) runCatching { docker(listOf("rm", "-f") + ids, 30_000) }
    }

    companion object {
        const val LABEL = "com.headunitlab.dhu=1"

        /** GUI apps don't inherit the shell PATH, so look in the usual install locations too. */
        fun findDocker(): String? {
            val home = System.getProperty("user.home")
            val exe = if (currentOs == Os.WINDOWS) "docker.exe" else "docker"
            val candidates = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, exe) } + listOf(
                File("/usr/local/bin/docker"), File("/opt/homebrew/bin/docker"),
                File(home, ".orbstack/bin/docker"), File("/Applications/Docker.app/Contents/Resources/bin/docker"),
                File(home, ".docker/bin/docker"), File("C:/Program Files/Docker/Docker/resources/bin/docker.exe"),
            )
            return candidates.firstOrNull { it.canExecute() }?.absolutePath
        }

        fun containerName(serial: String, hostPort: Int) =
            "hl-dhu-" + serial.replace(Regex("[^A-Za-z0-9_.-]"), "_") + "-" + hostPort
    }
}
