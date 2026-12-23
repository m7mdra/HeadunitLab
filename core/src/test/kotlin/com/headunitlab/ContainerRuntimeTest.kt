package com.headunitlab

import com.headunitlab.container.ContainerRuntime
import com.headunitlab.model.AppSettings
import com.headunitlab.model.DisplayMode
import com.headunitlab.model.HeadunitProfile
import com.headunitlab.model.PersistedState
import com.headunitlab.model.SessionStatus
import com.headunitlab.platform.Os
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContainerRuntimeTest {
    @Test
    fun dockerEnvPathIncludesSymlinkTargetAndDesktopLocations() {
        // Docker Desktop: /usr/local/bin/docker -> /Applications/Docker.app/Contents/Resources/bin/docker,
        // with docker-credential-desktop next to the target. Finder-launched apps lack that folder on PATH.
        val root = Files.createTempDirectory("dockerpath").toFile()
        val real = File(root, "Docker.app/Contents/Resources/bin").apply { mkdirs() }
        val docker = File(real, "docker").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        val bin = File(root, "usr-local-bin").apply { mkdirs() }
        val link = File(bin, "docker")
        Files.createSymbolicLink(link.toPath(), docker.toPath())

        val runtime = ContainerRuntime(dockerPathSetting = { link.path }, workDir = root)
        val dirs = runtime.dockerEnvPath().split(File.pathSeparator)
        assertTrue(bin.path in dirs, "docker's own folder")
        assertTrue(real.toPath().toRealPath().toString() in dirs, "folder the symlink points to (credential helpers live there)")
        assertTrue("/Applications/Docker.app/Contents/Resources/bin" in dirs)
        assertTrue("/usr/local/bin" in dirs && "/opt/homebrew/bin" in dirs)
        assertTrue(runtime.processBuilder(listOf("version")).environment()["PATH"] == runtime.dockerEnvPath())
    }

    private val fake = FakeTools()
    private fun runtime(os: Os, info: String) = fake.put("docker-info", "$info\n").let { ContainerRuntime({ fake.dockerPath }, fake.dir, os) }

    @Test
    fun onlyAnEngineOnLinuxItselfNeedsTheHostNetwork() = runBlocking<Unit> {
        assertTrue(runtime(Os.LINUX, "Ubuntu 24.04.1 LTS [name=seccomp]").needsHostNetwork())
        assertFalse(runtime(Os.LINUX, "Docker Desktop [name=seccomp]").needsHostNetwork())
        assertFalse(runtime(Os.MAC, "Ubuntu 24.04 LTS").needsHostNetwork(), "Colima")
    }

    @Test
    fun rootlessDockerIsAProblemOnLinux() = runBlocking<Unit> {
        assertTrue("rootless" in runtime(Os.LINUX, "Ubuntu 24.04 [name=seccomp name=rootless]").problem()!!)
        assertNull(runtime(Os.LINUX, "Ubuntu 24.04 [name=seccomp]").problem())
        assertTrue("not found" in ContainerRuntime({ "/nowhere/docker" }, fake.dir).problem()!!)
    }

    @Test
    fun theHostNetworkReplacesPortMappings() {
        fun arguments(hostNetwork: Boolean): String {
            fake.remove("docker-calls")
            val run = ContainerRuntime({ fake.dockerPath }, fake.dir).run(ContainerRuntime.RunSpec("c", 5278, 5901, "pw", emptyMap(), emptyList(), hostNetwork))
            waitUntil("docker run") { fake.lines("docker-calls").isNotEmpty() }
            run.destroyForcibly()
            return fake.lines("docker-calls").single()
        }
        assertTrue("--network host -e HOST_NETWORK=1 -e VNC_PORT=5901" in arguments(true))
        assertTrue("-p 127.0.0.1:5901:5900" in arguments(false))
        assertFalse("-p 127" in arguments(true))
    }

    @Test
    fun onlyOwnAndUnownedLeftoversAreRemoved() = runBlocking<Unit> {
        fun runtime(folder: String) = ContainerRuntime({ fake.dockerPath }, File(fake.dir, folder))
        fun owner(folder: String): String {
            fake.remove("docker-calls")
            val run = runtime(folder).run(ContainerRuntime.RunSpec("c", 5278, 5901, "pw", emptyMap(), emptyList()))
            waitUntil("docker run") { fake.lines("docker-calls").isNotEmpty() }
            run.destroyForcibly()
            return fake.lines("docker-calls").single().substringAfter("com.headunitlab.owner=").substringBefore(' ')
        }
        assertEquals(owner("mine"), owner("mine"))
        fake.put("docker-ps", "id1 ${owner("theirs")}\nid2 ${owner("mine")}\nid3 \n")
        runtime("mine").removeStale()
        assertEquals(listOf("rm -f id2 id3"), fake.lines("docker-calls").filter { it.startsWith("rm") })
    }

    @Test
    fun aStartWaitsForTheCleanup() = runBlocking<Unit> {
        fake.devices("A"); fake.put("image"); fake.put("pipe"); fake.put("delay-ps", "1")
        val engine = fake.engine(PersistedState(
            settings = AppSettings(dockerPath = fake.dockerPath),
            profiles = listOf(HeadunitProfile.default().copy(display = DisplayMode.EMBEDDED)),
        ))
        engine.startPolling()
        engine.ensureRefreshed()
        assertTrue(engine.startSession("A") is SessionStatus.Running)
        val calls = fake.lines("docker-calls").map { it.substringBefore(' ') }.filter { it == "ps" || it == "run" }
        assertEquals(listOf("ps", "run"), calls)
        fake.close()
    }
}
