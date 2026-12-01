// `hlab`: thin command-line client for the Headunit Lab engine.
plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":core"))
    implementation("com.github.ajalt.clikt:clikt:5.0.3")

    testImplementation(kotlin("test"))
}

application {
    applicationName = "hlab"
    mainClass.set("com.headunitlab.cli.MainKt")
}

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
