// Engine: adb, DHU sessions, profiles, control API. No UI dependencies.
plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

// Bundle the DHU container build context (docker/dhu) so the app can build the image itself.
tasks.processResources {
    from(rootProject.file("docker/dhu")) {
        into("dhu-container")
        include("Dockerfile", "entrypoint.sh", "container.ini")
    }
}

// The version (root build / -PappVersion) is readable at runtime: engine, CLI and control API report it.
val generateVersionResource by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    val ver = project.version.toString()
    inputs.property("version", ver)
    outputs.dir(out)
    doLast { out.get().file("headunit-lab-version.properties").asFile.apply { parentFile.mkdirs(); writeText("version=$ver\n") } }
}
sourceSets.main { resources.srcDir(generateVersionResource) }
