plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // Provided by the platform at runtime; the API only exposes the types.
    compileOnly(libs.kotlinx.coroutines.core)
}
