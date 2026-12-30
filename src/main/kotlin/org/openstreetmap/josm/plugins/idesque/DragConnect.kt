package org.openstreetmap.josm.plugins.idesque

import java.awt.AWTEvent
import java.awt.Dialog
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.awt.geom.Point2D
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.roundToInt
import org.openstreetmap.josm.actions.MergeNodesAction
import org.openstreetmap.josm.actions.ToggleAction
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.command.ChangeNodesCommand
import org.openstreetmap.josm.command.Command
import org.openstreetmap.josm.command.MoveCommand
import org.openstreetmap.josm.command.SequenceCommand
import org.openstreetmap.josm.data.UndoRedoHandler
import org.openstreetmap.josm.data.coor.EastNorth
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.BBox
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.preferences.BooleanProperty
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.tools.I18n.tr
import org.openstreetmap.josm.tools.ImageProvider
import org.openstreetmap.josm.tools.Shortcut

/**
 * Dragging a point close to another one, or to a line, snaps to it and connects on release, as in iD
 * (modules/modes/drag_node.js). Holding Alt disables the snapping; Ctrl leaves everything to JOSM.
 *
 * To make the point snap, the mouse event is shifted before JOSM sees it. Must be installed after
 * [PinGrab], which also shifts the event.
 */
class DragConnect(private val mapView: MapView, private val onTarget: (Target?) -> Unit) : AWTEventListener {
    /** What the dragged point is snapped to. */
    sealed interface Target { val position: EastNorth }
    class OnNode(val node: Node) : Target {
        override val position: EastNorth get() = node.eastNorth
    }
    class OnLine(val way: Way, val a: Node, val b: Node, override val position: EastNorth) : Target

    /** [offset]: from the mouse to the point, in map coordinates so that it survives zooming. */
    private class Drag(val node: Node, val start: Point, val offset: EastNorth) { var moved = false }

    private var drag: Drag? = null
    private var target: Target? = null
        set(value) {
            if (field == null && value == null) return
            field = value
            onTarget(value)
        }

    fun install() = Toolkit.getDefaultToolkit()
        .addAWTEventListener(this, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)

    fun uninstall() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(this)
        drag = null
        target = null
    }

    override fun eventDispatched(event: AWTEvent) {
        if (event !is MouseEvent || event.source !== mapView) return
        when (event.id) {
            MouseEvent.MOUSE_PRESSED -> {
                drag = null
                target = null
                if (event.button == MouseEvent.BUTTON1 && event.modifiersEx and ANY_KEY == 0) begin(event.point)
            }
            MouseEvent.MOUSE_DRAGGED -> follow(event)
            MouseEvent.MOUSE_RELEASED -> if (event.button == MouseEvent.BUTTON1) {
                follow(event)
                val node = drag?.node
                val end = target
                drag = null
                target = null
                // After JOSM, which has yet to finish moving the point during this same event.
                if (node != null && end != null) SwingUtilities.invokeLater { connect(node, end) }
            }
        }
    }

    /** Waits for JOSM to select what was clicked: only dragging a single point counts. */
    private fun begin(point: Point) {
        val mouse = mapView.getEastNorth(point.x, point.y)
        SwingUtilities.invokeLater {
            if (!ENABLED.get() || MainApplication.getMap()?.mapMode !is SelectAction) return@invokeLater
            val node = mapView.layerManager.editDataSet?.takeUnless { it.isLocked }
                ?.selected?.singleOrNull() as? Node ?: return@invokeLater
            if (!node.isLatLonKnown || mapView.getPoint2D(node).distance(point) > GRAB_PX) return@invokeLater
            drag = Drag(node, point, node.eastNorth.subtract(mouse))
        }
    }

    private fun follow(event: MouseEvent) {
        val drag = drag ?: return
        // Same threshold as JOSM: a shaky click is not a drag.
        if (drag.start.distance(event.point) >= MIN_MOVE_PX) drag.moved = true
        target = if (drag.moved && event.modifiersEx and ANY_KEY == 0 && drag.node.isUsable) {
            find(drag.node, mapView.getEastNorth(event.x, event.y).add(drag.offset))
        } else null
        val mouse = mapView.getPoint2D((target ?: return).position.subtract(drag.offset))
        event.translatePoint(mouse.x.roundToInt() - event.x, mouse.y.roundToInt() - event.y)
    }

    private fun find(node: Node, wanted: EastNorth): Target? {
        val dataSet = node.dataSet ?: return null
        val at = mapView.getPoint2D(wanted)
        val box = BBox()
        box.add(mapView.getLatLon(at.x - NODE_PX, at.y - NODE_PX))
        box.add(mapView.getLatLon(at.x + NODE_PX, at.y + NODE_PX))

        dataSet.searchNodes(box)
            .filter { it.isLatLonKnown && mapView.isSelectablePredicate.test(it) && canJoin(node, it) }
            .map { it to mapView.getPoint2D(it).distance(at) }
            .filter { it.second <= NODE_PX }.minByOrNull { it.second }
            ?.let { return OnNode(it.first) }

        var best: OnLine? = null
        var bestDistance = LINE_PX
        for (way in dataSet.searchWays(box)) {
            if (!mapView.isSelectablePredicate.test(way)) continue
            for ((a, b) in way.nodes.zipWithNext()) {
                if (!a.isLatLonKnown || !b.isLatLonKnown) continue
                val (p, q) = mapView.getPoint2D(a) to mapView.getPoint2D(b)
                val t = along(p, q, at) ?: continue
                val distance = at.distance(p.x + t * (q.x - p.x), p.y + t * (q.y - p.y))
                if (distance > bestDistance || !canJoin(node, a, b)) continue
                best = OnLine(way, a, b, a.eastNorth.interpolate(b.eastNorth, t))
                bestDistance = distance
            }
        }
        return best
    }

    private fun connect(node: Node, target: Target) {
        // JOSM may be asking whether the change is really wanted, and may undo it.
        if (Window.getWindows().any { it is Dialog && it.isModal && it.isShowing }) {
            Timer(200) { connect(node, target) }.apply { isRepeats = false }.start()
            return
        }
        val dataSet = node.dataSet?.takeIf { it === mapView.layerManager.editDataSet && !it.isLocked } ?: return
        val ends = if (target is OnLine) listOf(target.a, target.b) else listOf((target as OnNode).node)
        if (!node.isUsable || ends.any { !it.isUsable || it.dataSet !== dataSet }) return
        // If the point did not get there, JOSM did not count the gesture as a drag, or undid it.
        if (mapView.getPoint2D(node).distance(mapView.getPoint2D(target.position)) > 2) return

        // Moving and connecting become a single undo step, as in iD.
        val history = UndoRedoHandler.getInstance()
        val move = history.lastCommand as? MoveCommand
        if (move != null && move.participatingPrimitives.toSet() == setOf(node)) history.undo()
        when (target) {
            is OnNode -> {
                val both = listOf(node, target.node)
                val kept = if (target.node.isNew) MergeNodesAction.selectTargetNode(both) else target.node
                // Null if the user cancels the tag conflict dialog: the point goes back to where it was.
                val merge = MergeNodesAction.mergeNodes(both, kept, target.node) ?: return
                history.add(merge)
                dataSet.setSelected(kept)
            }
            is OnLine -> {
                val position = mapView.projection.eastNorth2latlon(target.position)
                history.add(joinLine(dataSet, node, target.a, target.b, position))
                dataSet.setSelected(node)
            }
        }
    }

    /** Tools menu item that turns connecting on and off. */
    class Toggle : ToggleAction(
        tr("Connect points when dragging"), ImageProvider("mergenodes"),
        tr("Connects a point to another point or line when it is dragged close to it. Hold Alt to avoid connecting."),
        Shortcut.registerShortcut("idesque:dragconnect", tr("Connect points when dragging"), 0, Shortcut.NONE),
        true, "idesque/dragconnect", false,
    ) {
        init {
            isSelected = ENABLED.get()
        }

        override fun actionPerformed(e: ActionEvent) {
            toggleSelectedState(e)
            ENABLED.put(isSelected)
            notifySelectedState()
        }
    }

    companion object {
        internal val ENABLED = BooleanProperty("idesque.dragconnect", true)

        // Close to iD's targets: svg/vertices.js and .way.target in css/20_map.css
        private const val NODE_PX = 8.0
        private const val LINE_PX = 6.0
        private const val GRAB_PX = 20.0
        private const val MIN_MOVE_PX = 5.0
        private const val ANY_KEY = MouseEvent.ALT_DOWN_MASK or MouseEvent.CTRL_DOWN_MASK or
            MouseEvent.SHIFT_DOWN_MASK or MouseEvent.META_DOWN_MASK

        /** Tags of standalone points that also make sense as part of a line. */
        private val VERTEX_KEYS = setOf("highway", "barrier", "entrance", "railway", "power", "traffic_calming", "crossing", "ford")

        /** Fraction of the segment closest to [at], or null if it falls on an end, since ends are points. */
        internal fun along(p: Point2D, q: Point2D, at: Point2D): Double? {
            val dx = q.x - p.x
            val dy = q.y - p.y
            val square = dx * dx + dy * dy
            if (square < 4) return null
            return (((at.x - p.x) * dx + (at.y - p.y) * dy) / square).takeIf { it > 0.0 && it < 1.0 }
        }

        /** iD's rules (svgPassiveVertex in svg/helpers.ts): keeps a way from folding onto itself. */
        internal fun canJoin(node: Node, other: Node): Boolean {
            if (node === other) return false
            // A vertex does not join a standalone point that makes no sense on a line, such as a shop.
            if (node.parentWays.isNotEmpty() && other.parentWays.isEmpty() && other.isTagged &&
                other.keys.keys.none(VERTEX_KEYS::contains)
            ) return false
            return node.parentWays.filter { it.containsNode(other) }.all { way ->
                val distinct = way.nodes.toSet().size
                distinct > (if (way.isClosed) 3 else 2) &&
                    (other in way.getNeighbours(node) || !way.isClosed && !isNear(way, node, other, 2))
            }
        }

        /** The same for the segment [a]–[b], in every way that has it. */
        internal fun canJoin(node: Node, a: Node, b: Node): Boolean {
            if (node === a || node === b) return false
            return a.parentWays.filter { it.containsNode(node) && hasSegment(it, a, b) }
                .none { it.isClosed || isNear(it, node, a, 1) || isNear(it, node, b, 1) }
        }

        private fun hasSegment(way: Way, a: Node, b: Node) =
            way.nodes.zipWithNext().any { (p, q) -> p === a && q === b || p === b && q === a }

        private fun isNear(way: Way, node: Node, other: Node, steps: Int): Boolean {
            val nodes = way.nodes
            return nodes.indices.any { i ->
                nodes[i] === node && (nodes.getOrNull(i - steps) === other || nodes.getOrNull(i + steps) === other)
            }
        }

        /** Moves [node] to [position] and adds it to every way that has the segment [a]–[b]. */
        internal fun joinLine(dataSet: DataSet, node: Node, a: Node, b: Node, position: LatLon): Command {
            val changes = a.parentWays.distinct().mapNotNull { way ->
                AddPointOnDoubleClick.withPoint(way, a, b, node)?.let { ChangeNodesCommand(dataSet, way, it) }
            }
            return SequenceCommand(tr("Connect point to line"), listOf(MoveCommand(node, position)) + changes)
        }
    }
}
