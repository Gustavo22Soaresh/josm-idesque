package org.openstreetmap.josm.plugins.idesque

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineMarkerTest {
    @Test
    fun `all line markers of the style are read as vectors`() {
        val files = listOf("oneway", "sided").flatMap { dir ->
            File("src/main/resources/images/idesque/$dir").listFiles()!!.map { "idesque/$dir/${it.name}" }
        }
        assertTrue(files.size >= 21)
        files.forEach { name ->
            val marker = assertNotNull(LineMarker.of(name), name)
            marker.parts.forEach { (shape, _) ->
                assertTrue(shape.bounds2D.let { it.width > 0 && it.width <= marker.width + 2 }, name)
            }
        }
    }

    @Test
    fun `backward arrow mirrors the forward one`() {
        val go = LineMarker.of("idesque/oneway/black.svg")!!.parts.single().first
        val back = LineMarker.of("idesque/oneway/black-back.svg")!!.parts.single().first
        assertTrue(go.contains(3.0, 1.0) && !go.contains(-3.0, 1.0))
        assertTrue(back.contains(-3.0, 1.0) && !back.contains(3.0, 1.0))
    }

    @Test
    fun `image of another style is left to JOSM`() = assertNull(LineMarker.of("presets/oneway.svg"))

    @Test
    fun `markers keep the same spacing from one segment to the next`() {
        assertEquals(listOf(18.0, 54.0, 90.0), LineMarker.positions(0.0, 100.0, 18.0, 36.0))
        assertEquals(listOf(26.0), LineMarker.positions(100.0, 50.0, 18.0, 36.0))
        assertEquals(emptyList(), LineMarker.positions(100.0, 20.0, 18.0, 36.0))
    }
}
