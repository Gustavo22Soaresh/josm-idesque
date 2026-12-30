package org.openstreetmap.josm.plugins.idesque

import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import kotlin.math.ceil

/**
 * iD's salmon halo (the .shadow classes in css/20_map.css). The plugin paints on top of the map,
 * while in iD the halo is behind the stroke: that is why it is cut out where the object itself is.
 */
object Halo {
    val COLOR = Color(0xf6, 0x63, 0x4f)

    const val HOVER_LINE = 0.4f
    const val HOVER_NODE = 0.5f
    const val SELECTED = 0.7f

    /** Paints the [glow] shapes and erases whatever falls on the shapes in [holes]. */
    fun paint(g: Graphics2D, view: Rectangle, opacity: Float, glow: List<Shape>, holes: List<Shape>) {
        val area = glow.map { it.bounds }.reduceOrNull(Rectangle::union)?.intersection(view) ?: return
        if (area.isEmpty) return
        // On a scaled display (125%, for example) the image follows the scale so it does not blur.
        val scale = g.transform.scaleX.coerceAtLeast(1.0)
        val image = BufferedImage(
            ceil(area.width * scale).toInt(), ceil(area.height * scale).toInt(), BufferedImage.TYPE_INT_ARGB,
        )
        val layer = image.createGraphics()
        try {
            layer.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            layer.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            layer.scale(scale, scale)
            layer.translate(-area.x, -area.y)
            layer.color = COLOR
            glow.forEach(layer::fill)
            layer.composite = AlphaComposite.DstOut
            holes.forEach(layer::fill)
        } finally {
            layer.dispose()
        }
        val before = g.composite
        g.composite = AlphaComposite.SrcOver.derive(opacity)
        g.drawImage(image, area.x, area.y, area.width, area.height, null)
        g.composite = before
    }

    /** Halo of vertices: a plain ring, no image, because thousands of them may be selected. */
    fun paintRing(g: Graphics2D, opacity: Float, center: Point2D, inner: Double, outer: Double) {
        g.color = Color(COLOR.red, COLOR.green, COLOR.blue, (opacity * 255).toInt())
        g.fill(Path2D.Double(Path2D.WIND_EVEN_ODD).apply {
            append(circle(center, outer), false)
            append(circle(center, inner), false)
        })
    }

    fun stroked(shape: Shape, width: Double): Shape =
        BasicStroke(width.toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(shape)

    fun circle(center: Point2D, radius: Double) =
        Ellipse2D.Double(center.x - radius, center.y - radius, radius * 2, radius * 2)

    /** Outline of the point pin: markerPath in modules/svg/points.js. */
    fun pin(tip: Point2D): Shape = Path2D.Double().apply {
        val x = tip.x - 8
        val y = tip.y - 23
        moveTo(x + 17, y + 8)
        curveTo(x + 17, y + 13, x + 11, y + 21, x + 8.5, y + 23.5)
        curveTo(x + 6, y + 21, x, y + 13, x, y + 8)
        curveTo(x, y + 4, x + 4, y - 0.5, x + 8.5, y - 0.5)
        curveTo(x + 13, y - 0.5, x + 17, y + 4, x + 17, y + 8)
        closePath()
    }

    /** Plate of points that are just an address. */
    fun addressPlate(center: Point2D): Shape =
        RoundRectangle2D.Double(center.x - 14, center.y - 8, 28.0, 16.0, 6.0, 6.0)
}
