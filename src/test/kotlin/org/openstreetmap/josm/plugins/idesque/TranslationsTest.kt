package org.openstreetmap.josm.plugins.idesque

import java.io.DataInputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TranslationsTest {
    /** Reads the singular strings the way JOSM's I18n.load does. */
    private fun strings(language: String): List<String> {
        val stream = assertNotNull(javaClass.classLoader.getResources("data/$language.lang").toList().firstOrNull {
            "translations" in it.path || "resources/main" in it.path
        }, language).openStream()
        return DataInputStream(stream).use { data ->
            generateSequence { data.readUnsignedShort().takeIf { it != 0xFFFF } }
                .map { String(data.readNBytes(it)) }.toList()
        }
    }

    @Test
    fun `every text of the plugin has an up to date translation`() {
        val call = Regex("""\btr\(\s*"((?:[^"\\]|\\.)*)"""")
        val files = File("src/main/kotlin").walk().filter { it.extension == "kt" } +
            File("src/main/resources/idesque/idesque.mapcss")
        val used = files.flatMap { call.findAll(it.readText()) }.map { it.groupValues[1] }.toSet()
        assertTrue(used.size >= 15)
        assertEquals(used.sorted(), strings("en").sorted())
        for (language in listOf("pt_BR", "pt")) {
            assertEquals(used.size, strings(language).count { it.isNotEmpty() }, language)
        }
    }

    @Test
    fun `translations keep the placeholders and have no single quotes`() {
        val placeholder = Regex("""\{\d}""")
        fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()
        strings("en").zip(strings("pt_BR")).forEach { (english, translated) ->
            assertEquals(placeholders(english), placeholders(translated), english)
            // MessageFormat, used by tr(), treats a lone single quote as an escape character.
            assertTrue('\'' !in english && '\'' !in translated, english)
        }
    }
}
