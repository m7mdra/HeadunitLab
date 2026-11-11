package com.headunitlab

import com.headunitlab.container.ContainerRuntime
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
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
}
