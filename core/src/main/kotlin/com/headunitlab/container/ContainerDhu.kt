package com.headunitlab.container

import com.headunitlab.dhu.HeadUnit
import java.util.concurrent.TimeUnit

/**
 * DHU running in a container. [runProcess] is the attached `docker run`; console commands go through a
 * `docker exec -i … cat > /tmp/dhu.in` writer that is (re)opened on demand.
 */
class ContainerDhu(
    val name: String,
    private val runProcess: Process,
    private val runtime: ContainerRuntime,
) : HeadUnit {
    override val pid: Long get() = runProcess.pid()
    override val isAlive: Boolean get() = runProcess.isAlive
    override val windowed: Boolean = false

    private var channel: Process? = null

    @Synchronized
    override fun send(command: String) {
        check(isAlive) { "DHU container is not running" }
        val ch = channel?.takeIf { it.isAlive } ?: runtime.commandChannel(name).also { channel = it }
        val w = ch.outputStream
        w.write((command.trim() + "\n").toByteArray())
        w.flush()
    }

    override fun stop() {
        channel?.destroy()
        // `docker rm -f` stops DHU and the container; the attached `docker run` then exits on its own.
        // Repeated, because a container that is just being created can't be removed yet.
        repeat(5) {
            remove()
            if (runProcess.waitFor(1, TimeUnit.SECONDS)) return
        }
        runProcess.destroyForcibly()
        remove()
    }

    private fun remove() {
        runCatching {
            val rm = runtime.processBuilder(listOf("rm", "-f", name))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            if (!rm.waitFor(20, TimeUnit.SECONDS)) rm.destroyForcibly()
        }
    }
}
