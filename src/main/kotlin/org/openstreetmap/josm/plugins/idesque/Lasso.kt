package org.openstreetmap.josm.plugins.idesque

import java.awt.AWTEvent
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.actions.mapmode.SelectLassoAction
import org.openstreetmap.josm.data.Bounds
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.gui.SelectionManager
import org.openstreetmap.josm.gui.layer.MapViewPaintable
import org.openstreetmap.josm.tools.Logging

/**
 * Shift + drag draws a freehand area, as in iD, instead of JOSM's rectangle. The objects are picked by
 * JOSM's own lasso, turned on only during the drag; here it just gets iD's appearance.
 */
class Lasso(private val mapView: MapView) : AWTEventListener, MapViewPaintable {
    /** The tool whose lasso was turned on by Shift, to be turned off on release. */
    private var borrowed: SelectAction? = null

    /** The outline JOSM is collecting, or null when no lasso is active. */
    private var outline: Polygon? = null

    fun install() {
        mapView.addTemporaryLayer(this)
        Toolkit.getDefaultToolkit()
            .addAWTEventListener(this, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)
    }

    fun uninstall() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(this)
        mapView.removeTemporaryLayer(this)
        end()
    }

    /** Called before JOSM receives the event; invokeLater waits for it to finish. */
    override fun eventDispatched(event: AWTEvent) {
        if (event !is MouseEvent || event.source !== mapView) return
        when (event.id) {
            MouseEvent.MOUSE_PRESSED -> if (event.button == MouseEvent.BUTTON1) begin(event)
            MouseEvent.MOUSE_DRAGGED -> if (outline != null) mapView.repaint()
            MouseEvent.MOUSE_RELEASED -> if (event.button == MouseEvent.BUTTON1) SwingUtilities.invokeLater(::end)
        }
    }

    private fun begin(event: MouseEvent) {
        val map = MainApplication.getMap() ?: return
        val mode = map.mapMode
        if (mode is SelectAction) {
            if (!isLassoStart(event.modifiersEx)) return
            mode.setLassoMode(true)
            borrowed = mode
        } else if (mode !is SelectLassoAction) return
        val action = map.mapModeSelect
        SwingUtilities.invokeLater {
            runCatching { takeOverDrawing(action) }.onFailure(Logging::debug)
        }
    }

    private fun end() {
        borrowed?.setLassoMode(false)
        borrowed = null
        if (outline != null) mapView.repaint()
        outline = null
    }

    /** Removes JOSM's drawing and keeps the outline for [paint]. If this fails, JOSM's drawing stays. */
    private fun takeOverDrawing(action: SelectAction) {
        val manager = read(SelectAction::class.java, "selectionManager", action)
        val polygon = read(SelectionManager::class.java, "lasso", manager) as Polygon
        val hint = read(SelectionManager::class.java, "selectionHintLayer", manager) as MapViewPaintable
        // Only on the map if the click really started a selection, not the dragging of an object.
        if (mapView.removeTemporaryLayer(hint)) outline = polygon
    }

    override fun paint(g: Graphics2D, mv: MapView, bbox: Bounds) {
        val area = outline?.takeIf { it.npoints > 1 } ?: return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = FILL
            g2.fill(area)
            g2.color = Color.WHITE
            g2.stroke = STROKE
            g2.draw(area)
        } finally {
            g2.dispose()
        }
    }

    companion object {
        // .lasso-path in iD's css/80_app.css
        private val FILL = Color(0f, 0f, 0f, 0.3f)
        private val STROKE = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f, floatArrayOf(5f, 5f), 0f)

        /** With Ctrl as well, JOSM rotates the selection. With Alt, the lasso also takes what merely touches the area. */
        internal fun isLassoStart(modifiers: Int): Boolean {
            val others = MouseEvent.CTRL_DOWN_MASK or MouseEvent.META_DOWN_MASK
            return modifiers and MouseEvent.SHIFT_DOWN_MASK != 0 && modifiers and others == 0
        }

        internal fun read(owner: Class<*>, field: String, instance: Any?): Any? =
            owner.getDeclaredField(field).apply { isAccessible = true }.get(instance)
    }
}
