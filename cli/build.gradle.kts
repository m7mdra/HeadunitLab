// `hum`: thin command-line client for the HeadunitManager engine.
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
    applicationName = "hum"
    mainClass.set("com.headunitmanager.cli.MainKt")
}
