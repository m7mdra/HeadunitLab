import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")

    testImplementation(kotlin("test"))
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

compose.desktop {
    application {
        mainClass = "com.headunitlab.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Headunit Lab"
            packageVersion = project.version.toString()
            description = "Manage Android Auto Desktop Head Unit sessions across adb devices"
            modules("java.net.http", "jdk.httpserver", "java.xml")
            macOS {
                bundleID = "com.headunitlab"
                dockName = "Headunit Lab"
                iconFile.set(project.file("icons/icon.icns"))
            }
            linux {
                packageName = "headunit-lab"
                iconFile.set(project.file("icons/icon.png"))
            }
            windows {
                menuGroup = "Headunit Lab"
                iconFile.set(project.file("icons/icon.ico"))
                // Keep constant across versions so installers upgrade in place.
                upgradeUuid = "6f2b1c4e-8a3d-4f6e-9b1a-2c7d5e8f4a10"
            }
        }
    }
}
