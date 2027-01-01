// `hlab`: thin command-line client for the Headunit Lab engine.
plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":core"))
    implementation(project(":tui"))
    implementation("com.github.ajalt.clikt:clikt:5.0.3")

    testImplementation(kotlin("test"))
}

application {
    applicationName = "hlab"
    mainClass.set("com.headunitlab.cli.MainKt")
    // The terminal library calls native code, which Java 24 and newer otherwise warn about on every start.
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

// With native access allowed the terminal library prefers this backend, which crashes on Java 21. JNA works on all.
configurations.runtimeClasspath { exclude("com.github.ajalt.mordant", "mordant-jvm-ffm") }

// "Core" download: the engine (headless) + the hlab CLI, no GUI. Needs Java 17+.
distributions {
    main {
        distributionBaseName.set("headunit-lab-core")
    }
}

// Keep the local install at cli/build/install/hlab (that folder's bin/ is what people put on PATH).
tasks.installDist {
    destinationDir = layout.buildDirectory.dir("install/hlab").get().asFile
}
