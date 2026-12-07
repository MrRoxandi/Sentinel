plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.paper.api)

    implementation(project(":sentinel-core"))
    implementation(project(":sentinel-storage"))
    implementation(project(":sentinel-messenger-discord"))
    implementation(project(":sentinel-messenger-telegram"))
    implementation(project(":sentinel-messenger-vk"))
    implementation(libs.cloud.paper)
    implementation(libs.mccoroutine.bukkit.api)
    implementation(libs.mccoroutine.bukkit.core)
}

tasks.shadowJar {
    archiveFileName = "Sentinel-Paper-${project.version}.jar"

    relocate("com.github.shynixn.mccoroutine", "dev.roxandi.sentinel.libs.mccoroutine")
    relocate("org.incendo.cloud", "dev.roxandi.sentinel.libs.cloud")

    // Kotlin, coroutines, Exposed and the JDBC drivers are provided at runtime
    // by the plugin loader, so they are kept out of the jar.
    dependencies {
        exclude(dependency("org.jetbrains.kotlin:.*"))
        exclude(dependency("org.jetbrains.kotlinx:.*"))
    }
}
