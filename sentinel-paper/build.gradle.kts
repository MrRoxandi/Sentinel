plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.placeholderapi) { isTransitive = false }

    implementation(project(":sentinel-core"))
    implementation(project(":sentinel-storage"))
    implementation(project(":sentinel-messenger-discord"))
    implementation(project(":sentinel-messenger-telegram"))
    implementation(project(":sentinel-messenger-vk"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.cloud.paper)
    implementation(libs.mccoroutine.bukkit.api)
    implementation(libs.mccoroutine.bukkit.core)
    implementation(libs.bstats.bukkit)
}

// On a case-insensitive file system the thin jar would otherwise overwrite the shaded one.
tasks.jar {
    archiveClassifier = "plain"
}

tasks.shadowJar {
    mergeServiceFiles()
    archiveFileName = "Sentinel-Paper-${project.version}.jar"

    relocate("com.github.shynixn.mccoroutine", "dev.roxandi.sentinel.libs.mccoroutine")
    relocate("org.incendo.cloud", "dev.roxandi.sentinel.libs.cloud")
    relocate("org.bstats", "dev.roxandi.sentinel.libs.bstats")


}



