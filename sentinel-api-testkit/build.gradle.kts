plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":sentinel-api"))
    api(libs.kotlinx.coroutines.core)
}
