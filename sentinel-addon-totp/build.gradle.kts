plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

// A plain jar for plugins/Sentinel/addons/: Sentinel provides the API, Kotlin and coroutines.
dependencies {
    compileOnly(project(":sentinel-api"))
    compileOnly(libs.kotlinx.coroutines.core)

    testImplementation(project(":sentinel-api-testkit"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.jar {
    archiveFileName = "Sentinel-TOTP-${project.version}.jar"
}
