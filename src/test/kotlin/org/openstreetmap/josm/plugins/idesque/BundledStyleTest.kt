package org.openstreetmap.josm.plugins.idesque

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.openstreetmap.josm.data.preferences.sources.SourceEntry
import org.openstreetmap.josm.data.preferences.sources.SourceType

class BundledStyleTest {
    private fun entry(url: String, active: Boolean) =
        SourceEntry(SourceType.MAP_PAINT_STYLE, url, null, "title $url", active)

    @Test
    fun `activates the style and keeps the others in the list but inactive`() {
        val result = BundledStyle.withStyle(listOf(entry("a.mapcss", true), entry("b.mapcss", false)))
        assertEquals(listOf("a.mapcss", "b.mapcss", BundledStyle.URL), result.map { it.url })
        assertEquals(listOf(false, false, true), result.map { it.active })
        assertEquals("title a.mapcss", result[0].title)
    }

    @Test
    fun `does not duplicate the style`() {
        val once = BundledStyle.withStyle(listOf(entry("a.mapcss", true)))
        assertEquals(2, BundledStyle.withStyle(once).size)
    }

    @Test
    fun `the style and all its images are in the plugin`() {
        val loader = javaClass.classLoader
        val css = assertNotNull(loader.getResource("idesque/idesque.mapcss")).readText()
        val images = Regex("\"(idesque/[^\"]+)\"").findAll(css).map { it.groupValues[1] }.toSet()
        assertEquals(emptyList(), images.filter { loader.getResource("images/$it") == null })
    }
}
