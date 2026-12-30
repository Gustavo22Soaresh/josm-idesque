package org.openstreetmap.josm.plugins.idesque

import java.awt.Cursor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapCursorTest {
    @Test
    fun `every cursor has a drawing, no partial transparency and its hot spot inside the image`() {
        for (cursor in MapCursor.entries) for (size in listOf(32, 48)) {
            val image = cursor.image(size)
            val alphas = (0 until size * size).map { image.getRGB(it % size, it / size) ushr 24 }
            assertTrue(alphas.all { it == 0 || it == 255 }, cursor.name)
            assertTrue(alphas.count { it == 255 } > size * size / 10, cursor.name)
            val spot = cursor.hotSpot(size)
            assertTrue(spot.x in 0 until size && spot.y in 0 until size, cursor.name)
        }
        // The tip of the arrow: the click lands on it, and nothing is drawn to its left.
        val arrow = MapCursor.ARROW.image(32)
        val tip = MapCursor.ARROW.hotSpot(32)
        assertTrue((0..1).any { dx -> (0..1).any { dy -> arrow.getRGB(tip.x + dx, tip.y + dy) ushr 24 == 255 } })
        assertTrue((0 until 32).all { arrow.getRGB(tip.x - 2, it) ushr 24 == 0 })
    }

    @Test
    fun `the names used exist in JOSM`() {
        val loader = javaClass.classLoader
        for ((type, names) in CursorTheme.CONSTANTS) {
            val owner = Class.forName(type, false, loader)
            assertEquals(Cursor::class.java, owner.getDeclaredField("c").type)
            names.keys.forEach { assertTrue(owner.getDeclaredField(it).isEnumConstant, "$type.$it") }
        }
        for (name in CursorTheme.FIELDS.keys) {
            val (type, field) = name.split('.')
            val pack = if (type == "ImageryAdjustAction") "actions" else "actions.mapmode"
            val owner = Class.forName("org.openstreetmap.josm.$pack.$type", false, loader)
            val holder = if (field == "cursor") owner.superclass else owner
            assertEquals(Cursor::class.java, holder.getDeclaredField(field).type, name)
        }
    }

    @Test
    fun `system cursors`() {
        fun find(type: Int, panning: Boolean = false) =
            CursorTheme.find(Cursor.getPredefinedCursor(type), null, panning)
        assertEquals(MapCursor.ARROW, CursorTheme.find(null, null, false))
        assertEquals(MapCursor.ARROW, find(Cursor.DEFAULT_CURSOR))
        assertEquals(MapCursor.MOVE, find(Cursor.MOVE_CURSOR))
        assertEquals(MapCursor.PAN, find(Cursor.MOVE_CURSOR, panning = true))
        assertEquals(null, find(Cursor.WAIT_CURSOR))
    }
}
