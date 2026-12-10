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
