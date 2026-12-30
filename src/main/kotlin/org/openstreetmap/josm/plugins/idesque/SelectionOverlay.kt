package org.openstreetmap.josm.plugins.idesque

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.Path2D
import org.openstreetmap.josm.actions.mapmode.DrawAction
import org.openstreetmap.josm.data.Bounds
import org.openstreetmap.josm.data.osm.BBox
import org.openstreetmap.josm.data.osm.DataSelectionListener
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.osm.event.SelectionEventManager
import org.openstreetmap.josm.data.preferences.BooleanProperty
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.gui.PrimitiveHoverListener
import org.openstreetmap.josm.gui.layer.MapViewPaintable
import org.openstreetmap.josm.gui.mappaint.styleelement.MapImage
import kotlin.math.roundToInt

/**
 * Paints on top of the map what the style cannot: the halo of the object under the mouse, selected
 * icons, the vertices of the active way and the members of the selected relation.
 */
class SelectionOverlay(private val mapView: MapView) : MapViewPaintable {
    private var hovered: OsmPrimitive? = null

    /** The line the dragged point is snapped to, highlighted as if it were under the mouse. */
    var connecting: Way? = null
        set(value) {
            if (field === value) return
            field = value
            mapView.repaint()
        }

    private val selectionListener = DataSelectionListener { mapView.repaint() }
    private val hoverListener = PrimitiveHoverListener { event ->
        hovered = event.hoveredPrimitive as? OsmPrimitive
        mapView.repaint()
    }

    fun install() {
        mapView.addTemporaryLayer(this)
        mapView.addPrimitiveHoverListener(hoverListener)
        SelectionEventManager.getInstance().addSelectionListenerForEdt(selectionListener)
    }

    fun uninstall() {
        SelectionEventManager.getInstance().removeSelectionListener(selectionListener)
        mapView.removePrimitiveHoverListener(hoverListener)
        mapView.removeTemporaryLayer(this)
        hovered = null
    }

    override fun paint(g: Graphics2D, mv: MapView, bbox: Bounds) {
        val dataSet = mv.layerManager.activeDataSet ?: return
        // The object under the mouse may have been deleted or belong to another layer.
        val under = (connecting ?: hovered)?.takeIf { it.dataSet === dataSet && it.isDrawable }
        if (under == null && dataSet.selectionEmpty()) return

        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val look = ThemeLook(mv.dist100Pixel)
            if (under is Way && !under.isSelected) paintHoveredWay(g2, mv, under, look)
            if (mv.dist100Pixel > MAX_METERS_PER_100_PX) return

            // The bbox parameter is unusable: JOSM 19700 computes it with zero width and height
            // for temporary layers (MapView.paint), so everything would count as off-screen.
            val view = mv.realBounds.toBBox()
            paintMembersAndVertices(g2, mv, dataSet, under.takeIf { SHOW_ON_HOVER.get() }, view)
            if (under is Node && !under.isSelected) paintNode(g2, mv, under, look.icon(under), Halo.HOVER_NODE)
            for (node in dataSet.selectedNodes) {
                if (!node.isDrawable || !view.bounds(node.coor)) continue
                // The start of a new line is still a standalone node, but in iD it is already a vertex.
                val isLineStart = !node.isTagged && MainApplication.getMap()?.mapMode is DrawAction
                val hasIcon = !isLineStart && (node.isTagged || node.parentWays.isEmpty())
                paintNode(g2, mv, node, if (hasIcon) look.icon(node) else null, Halo.SELECTED, isLineStart)
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintHoveredWay(g: Graphics2D, mv: MapView, way: Way, look: ThemeLook) {
        // Multipolygon outline: in iD the whole area lights up.
        val ways = if (way.isTagged) listOf(way) else {
            way.referrers.filterIsInstance<Relation>().filter { it.isMultipolygon }
                .flatMap(VertexRules::memberWays).filter { it.isDrawable && !it.isSelected }.ifEmpty { listOf(way) }
        }.distinct()
        val wide = way.hasKey("highway") || way.hasTag("waterway", "river")
        val glow = ways.map { Halo.stroked(outline(mv, it), if (wide) 20.0 else 16.0) }
        val holes = ways.map { Halo.stroked(outline(mv, it), look.lineWidth(it)) }.toMutableList<Shape>()
        if (mv.dist100Pixel <= MAX_METERS_PER_100_PX) {
            ways.flatMap { it.nodes }.filter { it.isDrawable && VertexRules.isShownByStyle(it) }
                .mapTo(holes) { Halo.circle(mv.getPoint2D(it), vertexRadius(mv, it) + 0.5) }
        }
        Halo.paint(g, Rectangle(0, 0, mv.width, mv.height), Halo.HOVER_LINE, glow, holes)
    }

    /** Halo of a node and, if selected, its icon, which the style leaves to the plugin. */
    private fun paintNode(
        g: Graphics2D, mv: MapView, node: Node, icon: MapImage?, opacity: Float, isLineStart: Boolean = false,
    ) {
        val p = mv.getPoint2D(node)
        val isAddress = icon != null && ThemeLook.isAddress(icon)
        val body = when {
            isAddress -> Halo.addressPlate(p)
            icon != null && !ThemeLook.isCircle(icon) -> Halo.pin(p)
            else -> null
        }
        if (body != null) {
            val view = Rectangle(0, 0, mv.width, mv.height)
            Halo.paint(g, view, opacity, listOf(Halo.stroked(body, 16.0)), listOf(body))
        } else {
            val radius = if (icon != null && !ThemeLook.isDot(icon)) 8.0 else vertexRadius(mv, node)
            Halo.paintRing(g, opacity, p, radius + 0.5, radius + 4)
        }
        if (!node.isSelected) return
        if (icon == null) {
            if (isLineStart && node.parentWays.isEmpty()) {
                // The style removed the pin on selection and put nothing in its place.
                val circle = Halo.circle(p, vertexRadius(mv, node))
                g.color = Color.WHITE
                g.fill(circle)
                g.stroke = BasicStroke(1f)
                g.color = OUTLINE
                g.draw(circle)
            }
            // JOSM paints the small dot of tagged vertices red.
            g.color = Color.BLACK
            if (node.isTagged) g.fill(Halo.circle(p, 1.5))
            return
        }

        val image = icon.getImage(false)
        val x = p.x.roundToInt() - image.getWidth(null) / 2 + icon.offsetX
        val y = p.y.roundToInt() - image.getHeight(null) / 2 + icon.offsetY
        g.drawImage(image, x, y, mv)
        if (isAddress) {
            val text = node["addr:housename"].takeIf { node["addr:housenumber"] == null } ?: node["addr:housenumber"]
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 10)
            g.color = Color(0x33, 0x33, 0x33)
            val metrics = g.fontMetrics
            g.drawString(text, (p.x - metrics.stringWidth(text) / 2.0).toFloat(), (p.y + metrics.ascent / 2.0 - 1).toFloat())
        }
    }

    private fun paintMembersAndVertices(g: Graphics2D, mv: MapView, dataSet: DataSet, under: OsmPrimitive?, view: BBox) {
        val active = LinkedHashSet(dataSet.selected)
        under?.let(active::add)
        val nodes = VertexRules.of(active) { it.bBox.intersects(view) }
        val members = dataSet.selectedRelations.flatMap(VertexRules::memberWays)
            .filterTo(LinkedHashSet()) { it.isDrawable && !it.isSelected && it.bBox.intersects(view) }

        g.stroke = BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = MEMBER
        for (way in members) g.draw(outline(mv, way))

        g.stroke = BasicStroke(1f)
        val radius = baseRadius(mv)
        for (node in nodes) {
            val p = mv.getPoint2D(node)
            if (p.x < -radius || p.y < -radius || p.x > mv.width + radius || p.y > mv.height + radius) continue
            val circle = Halo.circle(p, radius)
            g.color = if (VertexRules.isShared(node)) SHARED_FILL else Color.WHITE
            g.fill(circle)
            g.color = OUTLINE
            g.draw(circle)
        }
    }

    /** iD's radii: 2.5 px from afar and 3.5 px up close. */
    private fun baseRadius(mv: MapView) = if (mv.dist100Pixel > 60) 2.5 else 3.5

    /** Loose ends are slightly larger, as in the style. */
    private fun vertexRadius(mv: MapView, node: Node): Double {
        val looseEnd = node.parentWays.singleOrNull()?.let { !it.isClosed && it.isTagged && it.isFirstLastNode(node) }
        return baseRadius(mv) + if (looseEnd == true) 1.5 else 0.0
    }

    private fun outline(mv: MapView, way: Way) = Path2D.Double().apply {
        way.nodes.filter { it.isLatLonKnown }.forEachIndexed { i, node ->
            val p = mv.getPoint2D(node)
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
    }

    private companion object {
        // Colors of g.vertex in iD's css/20_map.css
        val OUTLINE = Color(0x66, 0x66, 0x66)
        val SHARED_FILL = Color(0xbb, 0xbb, 0xbb)

        /** Highlight of the selected relation's members, translucent so the way shows through. */
        val MEMBER = Color(0xff, 0xde, 0x70, 0x90)

        /** Around zoom 16, the same limit as the vertices in the style. */
        const val MAX_METERS_PER_100_PX = 300.0

        val SHOW_ON_HOVER = BooleanProperty("idesque.vertices.hover", true)
    }
}
