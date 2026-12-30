package org.openstreetmap.josm.plugins.idesque

import com.github.weisj.jsvg.parser.SVGLoader
import java.awt.Cursor
import java.awt.Point
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.image.BufferedImage
import org.openstreetmap.josm.tools.Logging

/**
 * The map cursors, drawn in GNOME's Adwaita style. [x] and [y] are the hot spot on the
 * drawing's 24-unit grid.
 */
enum class MapCursor(private val file: String, private val x: Int, private val y: Int) {
    // Adwaita originals
    ARROW("default", 3, 1),
    ADD("copy", 3, 1),
    PAN("grabbing", 9, 5),
    MOVE("all-resize", 12, 11),
    SCALE("nwse-resize", 11, 11),
    CROSS("crosshair", 11, 11),
    POINTER("pointer", 7, 5),
    ZOOM("zoom-in", 11, 10),

    // Assembled from Adwaita's arrow and crosshair
    REMOVE("select-remove", 3, 1),
    NODE("select-node", 3, 1),
    WAY("select-way", 3, 1),
    LASSO("lasso", 3, 1),
    DELETE("delete", 3, 1),
    DELETE_SEGMENT("delete-segment", 3, 1),
    EXTRUDE("extrude", 3, 1),
    PARALLEL("parallel", 3, 1),
    ROTATE("rotate", 12, 12),
    CROSS_NODE("crosshair-node", 11, 11),
    CROSS_WAY("crosshair-way", 11, 11),
    CROSS_ADD("crosshair-add", 11, 11),
    CROSS_DELETE("crosshair-delete", 11, 11),
    CROSS_LOCK("crosshair-lock", 11, 11),
    CROSS_NOTE("crosshair-note", 11, 11);

    /** The finished cursor, or null if the system does not support custom cursors. */
    val cursor: Cursor? by lazy {
        runCatching {
            val toolkit = Toolkit.getDefaultToolkit()
            // At the system's exact size, so that Java does not resize the image.
            val best = toolkit.getBestCursorSize(SIZE, SIZE)
            val size = minOf(best.width, best.height)
            if (size == 0) null
            else toolkit.createCustomCursor(image(size), hotSpot(size), "idesque-$file")
        }.onFailure(Logging::error).getOrNull()
    }

    internal fun hotSpot(size: Int) = Point(x * size / GRID, y * size / GRID)

    internal fun image(size: Int): BufferedImage {
        val url = checkNotNull(javaClass.getResource("/idesque/cursor/$file.svg")) { file }
        val svg = checkNotNull(SVGLoader().load(url)) { file }
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val drawn = svg.size()
        g.scale(size / drawn.width.toDouble(), size / drawn.height.toDouble())
        svg.render(null, g)
        g.dispose()
        for (py in 0 until size) for (px in 0 until size) image.setRGB(px, py, solid(image.getRGB(px, py)))
        return image
    }

    companion object {
        private const val SIZE = 32
        private const val GRID = 24

        /** Below this opacity, an edge pixel disappears. */
        private const val EDGE = 90

        /** Gray standing in for the map behind the edge pixels. */
        private const val BEHIND = 0x60

        /**
         * On Windows, Java has no partially transparent cursors: a pixel either disappears or turns
         * opaque, blended with black. Here the edge is blended with gray, which softens it.
         */
        internal fun solid(argb: Int): Int {
            val alpha = argb ushr 24
            if (alpha < EDGE) return 0
            fun mix(shift: Int) = (((argb shr shift) and 0xFF) * alpha + BEHIND * (255 - alpha)) / 255 shl shift
            return (0xFF shl 24) or mix(16) or mix(8) or mix(0)
        }
    }
}
