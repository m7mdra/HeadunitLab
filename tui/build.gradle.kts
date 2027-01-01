// Terminal interface for a running engine, as a library: the program that opens it supplies the connection.
plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":core"))
    implementation("com.github.ajalt.mordant:mordant:3.0.1") // raw key input; the version Clikt brings to `hlab`
    implementation("net.java.dev.jna:jna:5.14.0") // the Windows console; the version Mordant brings

    testImplementation(kotlin("test"))
}
