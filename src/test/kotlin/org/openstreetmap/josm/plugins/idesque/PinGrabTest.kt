package org.openstreetmap.josm.plugins.idesque

import java.awt.Point
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PinGrabTest {
    private val position = Point(100, 100)

    @Test
    fun `pin responds from head to tip`() {
        val area = PinGrab.area(position, isAddress = false)
        assertTrue(area.contains(100, 76))
        assertTrue(area.contains(100, 100))
        assertFalse(area.contains(100, 110))
        assertFalse(area.contains(115, 80))
    }

    @Test
    fun `address plate is centered on the position`() {
        val area = PinGrab.area(position, isAddress = true)
        assertTrue(area.contains(88, 94))
        assertTrue(area.contains(112, 106))
        assertFalse(area.contains(100, 80))
    }
}
