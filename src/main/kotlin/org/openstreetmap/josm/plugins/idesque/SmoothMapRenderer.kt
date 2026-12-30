package org.openstreetmap.josm.plugins.idesque

import java.awt.AlphaComposite
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import kotlin.math.atan2
import org.openstreetmap.josm.data.osm.IPrimitive
import org.openstreetmap.josm.data.osm.IWay
import org.openstreetmap.josm.data.osm.visitor.paint.MapRendererFactory
import org.openstreetmap.josm.data.osm.visitor.paint.OffsetIterator
import org.openstreetmap.josm.data.osm.visitor.paint.StyledMapRenderer
import org.openstreetmap.josm.gui.NavigatableComponent
import org.openstreetmap.josm.gui.draw.MapViewPath
import org.openstreetmap.josm.gui.mappaint.styleelement.MapImage
import org.openstreetmap.josm.gui.mappaint.styleelement.RepeatImageElement.LineImageAlignment
import org.openstreetmap.josm.gui.mappaint.styleelement.placement.PositionForAreaStrategy
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.tools.I18n.tr

/**
 * JOSM's regular renderer with two differences: the arrows and triangles on lines are painted as vectors
 * (JOSM turns them into images a few pixels wide and rotates them without smoothing, which looks jagged),
 * and area icons do not get the red selection rectangle.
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

    /** In iD the selection shows on the outline of the area, not on the icon. */
    override fun drawAreaIcon(
        osm: IPrimitive, img: MapImage, disabled: Boolean, selected: Boolean, member: Boolean, theta: Double,
        iconPosition: PositionForAreaStrategy,
    ) {
        val plain = img.name?.contains("idesque/") == true
        super.drawAreaIcon(osm, img, disabled, selected && !plain, member && !plain, theta, iconPosition)
    }

    companion object {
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
