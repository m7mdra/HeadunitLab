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
