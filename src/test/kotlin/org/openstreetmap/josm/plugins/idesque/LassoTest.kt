package org.openstreetmap.josm.plugins.idesque

import java.awt.Polygon
import java.awt.event.InputEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.gui.SelectionManager
import org.openstreetmap.josm.gui.layer.MapViewPaintable

class LassoTest {
    @Test
    fun `only shift starts the lasso`() {
        val button = InputEvent.BUTTON1_DOWN_MASK
        assertTrue(Lasso.isLassoStart(button or InputEvent.SHIFT_DOWN_MASK))
        assertTrue(Lasso.isLassoStart(button or InputEvent.SHIFT_DOWN_MASK or InputEvent.ALT_DOWN_MASK))
        assertFalse(Lasso.isLassoStart(button))
        assertFalse(Lasso.isLassoStart(button or InputEvent.SHIFT_DOWN_MASK or InputEvent.CTRL_DOWN_MASK))
    }

    @Test
    fun `the fields used exist in JOSM`() {
        fun type(owner: Class<*>, field: String) = owner.getDeclaredField(field).type
        assertEquals(SelectionManager::class.java, type(SelectAction::class.java, "selectionManager"))
        assertEquals(Polygon::class.java, type(SelectionManager::class.java, "lasso"))
        assertTrue(MapViewPaintable::class.java.isAssignableFrom(type(SelectionManager::class.java, "selectionHintLayer")))
    }
}
