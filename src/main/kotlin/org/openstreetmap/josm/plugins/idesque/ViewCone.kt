package org.openstreetmap.josm.plugins.idesque

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D

/** The shapes iD draws around a node to show its direction: viewfield markers in modules/svg/defs.ts. */
object ViewCone {
    private val FILL = Color(0x33, 0x33, 0x33, 0xbf)
    private val OUTLINE = Color(0xff, 0xff, 0xff, 0xbf)

    /** The markers have 16 units and are 4 times as wide as their 6 px line. */
    private const val SCALE = 1.5
    private val STROKE = BasicStroke((0.5 * SCALE).toFloat())

    /** Cone, for directions. The node is at (8, 16) and the cone points up. */
    private val CONE = Path2D.Double().apply {
        moveTo(6.0, 14.0)
        curveTo(8.0, 13.4, 8.0, 13.4, 10.0, 14.0)
        lineTo(16.0, 3.0)
        curveTo(12.0, 0.0, 4.0, 0.0, 0.0, 3.0)
        closePath()
    }

    /** Triangle, for sides of a way. */
    private val SIDE = Path2D.Double().apply {
        moveTo(3.0, 14.0)
        curveTo(8.0, 13.0, 8.0, 13.0, 13.0, 14.0)
        lineTo(8.0, 5.0)
        closePath()
    }

    internal fun shape(x: Double, y: Double, direction: Directions.Direction) =
        AffineTransform.getTranslateInstance(x, y).apply {
            rotate(Math.toRadians(direction.angle))
            scale(SCALE, SCALE)
            translate(-8.0, -16.0)
        }.createTransformedShape(if (direction.isSide) SIDE else CONE)

    fun paint(g: Graphics2D, x: Double, y: Double, directions: Collection<Directions.Direction>) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g2.stroke = STROKE
        for (direction in directions) {
            val shape = shape(x, y, direction)
            g2.color = FILL
            g2.fill(shape)
            g2.color = OUTLINE
            g2.draw(shape)
        }
        g2.dispose()
    }
}
