package com.headunitlab

import com.headunitlab.container.ContainerRuntime
import com.headunitlab.platform.Os
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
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
}
