plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.shadow) apply false
}

allprojects {
    group = "dev.roxandi.sentinel"
    version = providers.gradleProperty("sentinelVersion").get()
}

subprojects {
    val sentinelVersion = version.toString()
    tasks.withType<ProcessResources>().configureEach {
        inputs.property("sentinelVersion", sentinelVersion)
        filesMatching(listOf("plugin.yml", "velocity-plugin.json")) {
            expand("sentinelVersion" to sentinelVersion)
        }
    }

    if (name in setOf("sentinel-velocity", "sentinel-addon-totp")) {
        val generateVersion = tasks.register<Sync>("generateVersion") {
            inputs.property("sentinelVersion", sentinelVersion)
            from(rootProject.file("gradle/SentinelVersion.kt.in"))
            rename { "SentinelVersion.kt" }
            expand("sentinelVersion" to sentinelVersion)
            into(layout.buildDirectory.dir("generated/version"))
        }
        plugins.withId("org.jetbrains.kotlin.jvm") {
            extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
                sourceSets.named("main") { kotlin.srcDir(generateVersion) }
            }
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    // The same commit builds byte-identical jars, so a release can be checked against its source.
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    tasks.withType<Jar>().configureEach {
        manifest {
            attributes(
                "Implementation-Title" to project.name,
                "Implementation-Version" to project.version,
                "Implementation-Vendor" to "Roxandi",
            )
        }
    }
}
