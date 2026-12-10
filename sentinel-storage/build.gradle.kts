plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":sentinel-core"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.hikari)

    runtimeOnly(libs.sqlite.jdbc)
    runtimeOnly(libs.h2.jdbc)
    runtimeOnly(libs.mariadb.jdbc)
    runtimeOnly(libs.postgresql.jdbc)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.mariadb)
    testRuntimeOnly(libs.junit.platform.launcher)
}

