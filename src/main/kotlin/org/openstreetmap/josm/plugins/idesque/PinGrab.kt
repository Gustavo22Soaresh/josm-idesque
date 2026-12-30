package org.openstreetmap.josm.plugins.idesque

import java.awt.AWTEvent
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import org.openstreetmap.josm.actions.mapmode.DeleteAction
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.data.osm.BBox
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView

/**
 * Makes the whole pin respond to the mouse, as in iD. To JOSM, a standalone point is just its
 * position, which is the tip of the pin. Here, a mouse over the drawing is taken to the tip
 * before JOSM sees the event. Only applies to the select and delete tools.
 */
class PinGrab(private val mapView: MapView) : AWTEventListener {
    /** Distance to the tip when the click started. Kept until release so the pin does not jump when dragged. */
    private var grip: Point? = null

    fun install() = Toolkit.getDefaultToolkit()
        .addAWTEventListener(this, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)

    fun uninstall() = Toolkit.getDefaultToolkit().removeAWTEventListener(this)

    override fun eventDispatched(event: AWTEvent) {
        if (event !is MouseEvent || event.source !== mapView) return
        val shift = when (event.id) {
            MouseEvent.MOUSE_MOVED -> shiftAt(event.point)
            MouseEvent.MOUSE_PRESSED -> {
                grip = if (event.button == MouseEvent.BUTTON1) shiftAt(event.point) else null
                grip
            }
            MouseEvent.MOUSE_DRAGGED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED -> grip
            else -> null
        } ?: return
        event.translatePoint(shift.x, shift.y)
    }

    private fun shiftAt(mouse: Point): Point? {
        val mode = MainApplication.getMap()?.mapMode
        if (mode !is SelectAction && mode !is DeleteAction) return null
        val tip = mapView.getPoint(pinAt(mouse) ?: return null)
        return Point(tip.x - mouse.x, tip.y - mouse.y)
    }

    private fun pinAt(mouse: Point): Node? {
        val dataSet = mapView.layerManager.activeDataSet ?: return null
        val box = BBox()
        // The points whose drawing may reach the mouse: slightly to the sides and below.
        box.add(mapView.getLatLon(mouse.x - REACH, mouse.y - REACH))
        box.add(mapView.getLatLon(mouse.x + REACH, mouse.y + REACH))
        val look = ThemeLook(mapView.dist100Pixel)
        return dataSet.searchNodes(box)
            .filter { mapView.isSelectablePredicate.test(it) && it.parentWays.isEmpty() }
            .filter { node ->
                val icon = look.icon(node)
                icon != null && !ThemeLook.isCircle(icon) && area(mapView.getPoint(node), ThemeLook.isAddress(icon)).contains(mouse)
            }
            .maxByOrNull { mapView.getPoint(it).y } // in iD, the lowest pin is in front
    }

    companion object {
        private const val REACH = 28

        /** iD's hit area: the .target rectangles in modules/svg/points.js. */
        internal fun area(position: Point, isAddress: Boolean): Rectangle =
            if (isAddress) Rectangle(position.x - 14, position.y - 8, 28, 16)
            else Rectangle(position.x - 10, position.y - 26, 20, 30)
    }
}
