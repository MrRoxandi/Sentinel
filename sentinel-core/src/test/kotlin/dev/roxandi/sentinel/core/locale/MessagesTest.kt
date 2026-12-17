// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.locale

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

class MessagesTest {

    @TempDir
    lateinit var dir: Path

    private val catalog by lazy { MessageLoader.load(dir, "en") }

    @Test
    fun `shipped russian locale contains every english key`() {
        val english = resourceKeys("en")
        val russian = resourceKeys("ru")
        assertTrue(english.isNotEmpty())
        assertEquals(emptySet<String>(), english - russian, "ru.yml is missing keys")
    }

    @Test
    fun `a custom locale falls back to english for missing keys`() {
        java.nio.file.Files.createDirectories(dir.resolve("lang"))
        java.nio.file.Files.writeString(
            dir.resolve("lang/de.yml"),
            "link:\n  success: \"<prefix>Verknuepft\"\n",
        )
        val loaded = MessageLoader.load(dir, "de")
        assertEquals("<prefix>Verknuepft", loaded.raw("de", "link.success"))
        assertNotNull(loaded.raw("de", "auth.denied"))
    }

    @Test
    fun `english overrides from the data directory win over the bundled file`() {
        java.nio.file.Files.createDirectories(dir.resolve("lang"))
        java.nio.file.Files.writeString(dir.resolve("lang/en.yml"), "auth:\n  denied: \"Custom\"\n")
        val loaded = MessageLoader.load(dir, "en")
        assertEquals("Custom", loaded.raw("en", "auth.denied"))
    }

    @Test
    fun `doctor code survives an existing language file override`() {
        java.nio.file.Files.createDirectories(dir.resolve("lang"))
        java.nio.file.Files.writeString(dir.resolve("lang/en.yml"), "doctor:\n  database-ok: \"Custom\"\n")
        val rendered = catalog.render("en", "doctor.database-ok", mapOf("finding_code" to "SEN_DATABASE_OK"))
        assertTrue(rendered.toString().contains("SEN_DATABASE_OK"))
        assertTrue(rendered.toString().contains("Custom"))
    }

    @Test
    fun `a template renders without throwing`() {
        val component = catalog.render("ru", "link.code", mapOf("channel" to "Discord", "code" to "ABCD", "minutes" to "5"))
        assertNotNull(component)
    }

    private fun resourceKeys(locale: String): Set<String> {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("lang/$locale.yml"))
        return stream.use {
            YamlConfigurationLoader.builder()
                .source { it.bufferedReader() }
                .build()
                .load()
                .flatten("")
        }.keys
    }

    private fun ConfigurationNode.flatten(prefix: String): Map<String, String> = if (!isMap) {
        val value = getString() ?: return emptyMap()
        mapOf(prefix to value)
    } else {
        buildMap {
            childrenMap().forEach { (key, child) ->
                val path = if (prefix.isEmpty()) key.toString() else "$prefix.$key"
                putAll(child.flatten(path))
            }
        }
    }
}

