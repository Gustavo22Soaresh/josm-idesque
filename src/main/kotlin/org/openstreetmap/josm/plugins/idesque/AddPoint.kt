package org.openstreetmap.josm.plugins.idesque

import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import org.openstreetmap.josm.command.AddCommand
import org.openstreetmap.josm.command.ChangeNodesCommand
import org.openstreetmap.josm.command.Command
import org.openstreetmap.josm.command.SequenceCommand
import org.openstreetmap.josm.data.UndoRedoHandler
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.tools.Geometry
import org.openstreetmap.josm.tools.I18n.tr

/** Double-clicking a line with the select tool adds a point there, as in iD. */
class AddPointOnDoubleClick(private val mapView: MapView) : MouseAdapter() {
    private var pressed: Point? = null

    override fun mousePressed(e: MouseEvent) {
        pressed = e.point
    }

    override fun mouseReleased(e: MouseEvent) {
        val start = pressed ?: return
        if (e.button != MouseEvent.BUTTON1 || e.clickCount != 2 || e.modifiersEx and MODIFIERS != 0) return
        if (start.distance(e.point) > MAX_MOVE_PX) return  // that was a drag, not a click
        // After JOSM, which has yet to select the clicked way during this same event.
        SwingUtilities.invokeLater { addPoint(e.point) }
    }

    private fun addPoint(click: Point) {
        val map = MainApplication.getMap() ?: return
        if (map.mapView !== mapView || map.mapMode !== map.mapModeSelect) return
        val dataSet = mapView.layerManager.editDataSet?.takeUnless { it.isLocked } ?: return
        // On top of a node JOSM's own behaviour applies: continue drawing from it.
        if (mapView.getNearestNode(click, mapView.isSelectablePredicate) != null) return
        val segment = mapView.getNearestWaySegment(click, mapView.isSelectablePredicate) ?: return

        val a = segment.firstNode
        val b = segment.secondNode
        val onLine = Geometry.closestPointToSegment(
            a.eastNorth, b.eastNorth, mapView.getEastNorth(click.x, click.y)
        )
        val position = mapView.projection.eastNorth2latlon(onLine)
        UndoRedoHandler.getInstance().add(insertPoint(dataSet, a, b, position))
        // The way stays selected, with all its points visible.
        dataSet.setSelected(segment.way)
    }

    companion object {
        private const val MAX_MOVE_PX = 4.0
        private const val MODIFIERS =
            InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK or InputEvent.ALT_DOWN_MASK or InputEvent.META_DOWN_MASK

        /** Adds a point between [a] and [b] to every way that has that segment, so they stay connected. */
        internal fun insertPoint(dataSet: DataSet, a: Node, b: Node, position: LatLon): Command {
            val point = Node(position)
            val changes = a.parentWays.distinct().mapNotNull { way ->
                withPoint(way, a, b, point)?.let { ChangeNodesCommand(dataSet, way, it) }
            }
            return SequenceCommand(tr("Add point to line"), listOf(AddCommand(dataSet, point)) + changes)
        }

        internal fun withPoint(way: Way, a: Node, b: Node, point: Node): List<Node>? {
            val nodes = way.nodes
            val result = nodes.flatMapIndexed { i, node ->
                val next = nodes.getOrNull(i + 1)
                if (node === a && next === b || node === b && next === a) listOf(node, point) else listOf(node)
            }
            return result.takeIf { it.size > nodes.size }
        }
    }
}
