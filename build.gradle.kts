plugins {
    kotlin("jvm") version "2.1.21" apply false
    kotlin("plugin.serialization") version "2.1.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21" apply false
    id("org.jetbrains.compose") version "1.8.2" apply false
}

allprojects {
    group = "com.headunitlab"
    // CI passes -PappVersion=1.2.3 (from a v1.2.3 tag). Installers need MAJOR.MINOR.PATCH with MAJOR > 0.
    version = (findProperty("appVersion") as String?)?.removePrefix("v") ?: "1.2.0"
}

// Runs on any JDK 17+; bytecode targets 17.
subprojects {
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
        }
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            // Tests must never touch the developer's own app data.
            val home = layout.buildDirectory.dir("test-home").get().asFile
            systemProperty("user.home", home.path)
            // Without a screen: on macOS the test process would otherwise become an app and take the focus.
            systemProperty("java.awt.headless", "true")
            environment("JAVA_TOOL_OPTIONS", "-Duser.home=${home.path} -Djava.awt.headless=true") // for engines that a test starts
            environment("XDG_CONFIG_HOME", "$home/.config")
            environment("APPDATA", "$home/AppData")
        }
    }
}
