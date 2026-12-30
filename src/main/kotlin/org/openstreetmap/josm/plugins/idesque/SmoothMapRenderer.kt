package org.openstreetmap.josm.plugins.idesque

import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.atan2
import org.openstreetmap.josm.data.osm.INode
import org.openstreetmap.josm.data.osm.IPrimitive
import org.openstreetmap.josm.data.osm.IWay
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.visitor.paint.MapRendererFactory
import org.openstreetmap.josm.data.osm.visitor.paint.OffsetIterator
import org.openstreetmap.josm.data.osm.visitor.paint.StyledMapRenderer
import org.openstreetmap.josm.gui.NavigatableComponent
import org.openstreetmap.josm.gui.draw.MapViewPath
import org.openstreetmap.josm.gui.mappaint.mapcss.Selector.GeneralSelector
import org.openstreetmap.josm.gui.mappaint.styleelement.MapImage
import org.openstreetmap.josm.gui.mappaint.styleelement.RepeatImageElement.LineImageAlignment
import org.openstreetmap.josm.gui.mappaint.styleelement.Symbol
import org.openstreetmap.josm.gui.mappaint.styleelement.placement.PositionForAreaStrategy
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.tools.I18n.tr

/**
 * JOSM's regular renderer with three differences: the arrows and triangles on lines are painted as vectors
 * (JOSM turns them into images a few pixels wide and rotates them without smoothing, which looks jagged),
 * area icons do not get the red selection rectangle, and nodes with a direction get iD's cone.
 */
class SmoothMapRenderer(g: Graphics2D, nc: NavigatableComponent, isInactiveMode: Boolean) :
    StyledMapRenderer(g, nc, isInactiveMode) {

    override fun drawRepeatImage(
        way: IWay<*>, pattern: MapImage, disabled: Boolean, offset: Double, spacing: Double, phase: Double,
        opacity: Float, align: LineImageAlignment,
    ) {
        val marker = LineMarker.of(pattern.name)
            ?: return super.drawRepeatImage(way, pattern, disabled, offset, spacing, phase, opacity, align)
        val repeat = marker.width + spacing
        val across = align.alignmentOffset * marker.height
        val path = MapViewPath(mapState)
        OffsetIterator(mapState, way.nodes, offset).let { points ->
            if (points.hasNext()) path.moveTo(points.next())
            while (points.hasNext()) path.lineTo(points.next())
        }
        val places = ArrayList<AffineTransform>()
        path.visitClippedLine(repeat) { before, start, end, _ ->
            val length = start.distanceToInView(end)
            if (length < 0.1 || length > repeat * 500) return@visitClippedLine
            val dx = end.inViewX - start.inViewX
            val dy = end.inViewY - start.inViewY
            for (at in LineMarker.positions(before, length, phase + marker.width / 2, repeat)) {
                places += AffineTransform.getTranslateInstance(
                    start.inViewX + dx * at / length, start.inViewY + dy * at / length,
                ).apply {
                    rotate(atan2(dy, dx))
                    translate(0.0, across)
                }
            }
        }
        if (places.isEmpty()) return
        val composite = g.composite
        val antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING)
        val control = g.getRenderingHint(RenderingHints.KEY_STROKE_CONTROL)
        g.composite = AlphaComposite.SrcOver.derive(opacity)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        for ((shape, color) in marker.parts) {
            g.color = if (disabled) inactiveColor else color
            g.fill(Path2D.Double().apply { places.forEach { append(shape.getPathIterator(it), false) } })
        }
        g.composite = composite
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, control)
    }

    /** Up close and only with the bundled style, which turns the pins of these nodes into circles. */
    private val showsDirections = !isInactiveMode &&
        GeneralSelector.fromLevel(MIN_ZOOM_DIRECTIONS, Int.MAX_VALUE).contains(nc.dist100Pixel) && BundledStyle.isActive()

    /** A node has several style elements; the cones go once, under the first of them. */
    private val directed: MutableSet<INode> = Collections.newSetFromMap(IdentityHashMap())

    override fun drawNodeIcon(
        n: INode, img: MapImage, disabled: Boolean, selected: Boolean, member: Boolean, theta: Double,
    ) {
        drawDirections(n)
        super.drawNodeIcon(n, img, disabled, selected, member, theta)
    }

    override fun drawNodeSymbol(n: INode, s: Symbol, fillColor: Color?, strokeColor: Color?) {
        drawDirections(n)
        super.drawNodeSymbol(n, s, fillColor, strokeColor)
    }

    private fun drawDirections(n: INode) {
        if (!showsDirections || n !is Node || !n.isTagged || n.isDisabled || !directed.add(n)) return
        val directions = Directions.of(n)
        if (directions.isEmpty()) return
        val p = mapState.getPointFor(n)
        ViewCone.paint(g, p.inViewX, p.inViewY, directions)
    }

    /** In iD the selection shows on the outline of the area, not on the icon. */
    override fun drawAreaIcon(
        osm: IPrimitive, img: MapImage, disabled: Boolean, selected: Boolean, member: Boolean, theta: Double,
        iconPosition: PositionForAreaStrategy,
    ) {
        val plain = img.name?.contains("idesque/") == true
        super.drawAreaIcon(osm, img, disabled, selected && !plain, member && !plain, theta, iconPosition)
    }

    companion object {
        /** Same as in iD, and as the `.DIR` rules of the style. */
        private const val MIN_ZOOM_DIRECTIONS = 18
        /** Takes the place of the default renderer, even after the user turns wireframe view on and off. */
        fun install() {
            val factory = MapRendererFactory.getInstance()
            factory.register(SmoothMapRenderer::class.java, "iDesque", tr("JOSM renderer with smooth arrows on lines"))
            replaceDefault(factory)
            Config.getPref().addKeyPreferenceChangeListener(MapRendererFactory.PREF_KEY_RENDERER_CLASS_NAME) {
                replaceDefault(factory)
            }
        }

        private fun replaceDefault(factory: MapRendererFactory) {
            if (!factory.isMapRendererActive(StyledMapRenderer::class.java)) return
            factory.activate(SmoothMapRenderer::class.java)
            // The preferences keep the default, so JOSM starts without errors if the plugin is removed.
            Config.getPref().put(MapRendererFactory.PREF_KEY_RENDERER_CLASS_NAME, StyledMapRenderer::class.java.name)
        }
    }
}
