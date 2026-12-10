plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.velocity.api)
    compileOnly(libs.luckperms.api)
    compileOnly(libs.miniplaceholders.api)
    // MIT-licensed API only; the AGPL plugin itself is never bundled.
    compileOnly(libs.limboapi) { isTransitive = false }

    implementation(project(":sentinel-core"))
    implementation(project(":sentinel-storage"))
    implementation(project(":sentinel-messenger-discord"))
    implementation(project(":sentinel-messenger-telegram"))
    implementation(project(":sentinel-messenger-vk"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.cloud.velocity)
    implementation(libs.bstats.velocity)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// On a case-insensitive file system the thin jar would otherwise overwrite the shaded one.
tasks.jar {
    archiveClassifier = "plain"
}

tasks.shadowJar {
    mergeServiceFiles()
    archiveFileName = "Sentinel-Velocity-${project.version}.jar"

    // Relocated so a network can run Sentinel next to other Velocity plugins.
    relocate("org.incendo.cloud", "dev.roxandi.sentinel.libs.cloud")
    relocate("com.github.benmanes.caffeine", "dev.roxandi.sentinel.libs.caffeine")
    relocate("org.spongepowered.configurate", "dev.roxandi.sentinel.libs.configurate")
    relocate("org.jetbrains.exposed", "dev.roxandi.sentinel.libs.exposed")
    relocate("com.zaxxer.hikari", "dev.roxandi.sentinel.libs.hikari")
    relocate("org.bstats", "dev.roxandi.sentinel.libs.bstats")
}



