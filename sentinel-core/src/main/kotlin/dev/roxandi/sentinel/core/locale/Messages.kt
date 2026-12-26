// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.locale

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

/**
 * Messages in MiniMessage, merged over English.
 *
 * A locale file may translate only part of the keys; anything absent falls back to the
 * bundled English text, then to the user's English overrides. The key itself is the last
 * resort so a missing message is visible instead of empty.
 */
class Messages internal constructor(
    private val bundles: Map<String, Map<String, String>>,
    val defaultLocale: String,
) {
    private val mini = MiniMessage.miniMessage()

    fun raw(locale: String?, key: String): String? {
        val tag = normalize(locale)
        bundles[tag]?.get(key)?.let { return it }
        bundles[defaultLocale]?.get(key)?.let { return it }
        return bundles[ENGLISH]?.get(key)
    }

    fun keys(locale: String?): Set<String> = bundles[normalize(locale)]?.keys.orEmpty()

    fun render(
        locale: String?,
        key: String,
        placeholders: Map<String, String> = emptyMap(),
    ): Component {
        val template = raw(locale, key) ?: key
        val resolvers = buildList {
            raw(locale, "prefix")?.let { add(Placeholder.parsed("prefix", it)) }
            placeholders.forEach { (name, value) -> add(Placeholder.unparsed(name, value)) }
        }
        val prefix = if ("finding_code" in placeholders) raw(locale, "doctor.code").orEmpty() else ""
        return mini.deserialize(prefix + template, TagResolver.resolver(resolvers))
    }

    /** True when a shipped or installed file exists for this tag. */
    fun supports(locale: String?): Boolean {
        val tag = locale?.lowercase(Locale.ROOT)?.replace('_', '-')?.substringBefore('-')
        return tag != null && tag in bundles
    }

    /** Locale tag to use: the requested one when a bundle exists, else the default. */
    fun normalize(locale: String?): String {
        val tag = locale?.lowercase(Locale.ROOT)?.replace('_', '-')?.substringBefore('-')
        return if (tag != null && tag in bundles) tag else defaultLocale
    }

    /** Plain text for chat platforms without MiniMessage; placeholders are inserted as-is. */
    fun plain(locale: String?, key: String, placeholders: Map<String, String> = emptyMap()): String {
        var text = raw(locale, key) ?: key
        placeholders.forEach { (name, value) -> text = text.replace("<$name>", value) }
        text = text.replace("<prefix>", "")
        return mini.stripTags(text).replace(Regex("<[^>]+>"), "")
    }

    companion object {
        private const val ENGLISH = "en"
    }
}

object MessageLoader {

    val startupDenial: Component by lazy {
        Messages(mapOf("en" to readResource(javaClass.classLoader, "lang/en.yml")), "en")
            .render(null, "auth.unavailable")
    }

    /** Bundled files are always loaded; files in `lang/` override them key by key. */
    fun load(
        dataDir: Path,
        defaultLocale: String = "en",
        classLoader: ClassLoader = MessageLoader::class.java.classLoader,
    ): Messages {
        val bundled = BUNDLED_LOCALES.associateWith { locale ->
            readResource(classLoader, "lang/$locale.yml")
        }
        val english = bundled["en"].orEmpty()

        val langDir = dataDir.resolve("lang")
        val user = if (Files.isDirectory(langDir)) {
            Files.list(langDir).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".yml") }
                    .toList()
                    .associate { file ->
                        file.fileName.toString().removeSuffix(".yml").lowercase(Locale.ROOT) to readFile(file)
                    }
            }
        } else {
            emptyMap()
        }

        val locales = (bundled.keys + user.keys + defaultLocale).toSet()
        val merged = locales.associateWith { locale ->
            when (locale) {
                "en" -> english + user["en"].orEmpty()
                else -> english + bundled[locale].orEmpty() + user["en"].orEmpty() + user[locale].orEmpty()
            }
        }
        return Messages(merged, defaultLocale.lowercase(Locale.ROOT))
    }

    private fun readResource(classLoader: ClassLoader, resource: String): Map<String, String> =
        classLoader.getResourceAsStream(resource)?.use { stream ->
            YamlConfigurationLoader.builder()
                .source { stream.bufferedReader() }
                .build()
                .load()
                .flatten()
        } ?: emptyMap()

    private fun readFile(file: Path): Map<String, String> = try {
        YamlConfigurationLoader.builder().path(file).build().load().flatten()
    } catch (_: IOException) {
        emptyMap()
    }

    private fun ConfigurationNode.flatten(prefix: String = ""): Map<String, String> =
        if (!isMap) {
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

    private val BUNDLED_LOCALES = listOf("en", "ru")
}

