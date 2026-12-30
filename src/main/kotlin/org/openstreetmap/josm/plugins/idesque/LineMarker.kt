package org.openstreetmap.josm.plugins.idesque

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Arrow or triangle that the style repeats along lines, as a vector shape centered on (0, 0).
 * Only reads the simple SVG that scripts/generate_theme.py writes for these markers.
 */
class LineMarker(val width: Double, val height: Double, val parts: List<Pair<Shape, Color>>) {
    companion object {
        private val cache = ConcurrentHashMap<String, Optional<LineMarker>>()
        private val TOKEN = Regex("""[A-Za-z]|-?\d*\.?\d+""")

        /** The style's marker [name], or null if it is not ours or uses something this parser does not know. */
        fun of(name: String?): LineMarker? {
            if (name == null || !name.startsWith("idesque/")) return null
            return cache.computeIfAbsent(name) {
                val svg = LineMarker::class.java.getResource("/images/$it")?.readText()
                Optional.ofNullable(svg?.let(::parse))
            }.orElse(null)
        }

        /**
         * Where the marker centers fall within a segment. [before] is the length of line already covered,
         * [first] the center of the first marker and [repeat] the distance between them. Each marker is drawn
         * whole on the segment that holds its center, instead of being cut at the bend.
         */
        internal fun positions(before: Double, length: Double, first: Double, repeat: Double): List<Double> =
            generateSequence((first - before).mod(repeat)) { it + repeat }.takeWhile { it < length }.toList()

        internal fun parse(svg: String): LineMarker? {
            if ("<g" in svg || "transform" in svg) return null
            val root = svg.substringAfter("<svg").substringBefore('>')
            val width = attribute(root, "width")?.toDoubleOrNull() ?: return null
            val height = attribute(root, "height")?.toDoubleOrNull() ?: return null
            val box = attribute(root, "viewBox")?.split(' ')?.mapNotNull(String::toDoubleOrNull)
            if (box?.size != 4) return null
            // As in SVG: keeps the aspect ratio and centers within the image area.
            val scale = minOf(width / box[2], height / box[3])
            val fit = AffineTransform.getScaleInstance(scale, scale)
            fit.translate(-box[0] - box[2] / 2, -box[1] - box[3] / 2)
            val parts = svg.split("<path").drop(1).flatMap { tag ->
                val path = path(attribute(tag, "d") ?: return null) ?: return null
                val stroke = attribute(tag, "stroke")?.let { color ->
                    val line = BasicStroke(attribute(tag, "stroke-width")?.toFloat() ?: 1f)
                    fit.createTransformedShape(line.createStrokedShape(path)) to color(color)
                }
                listOfNotNull(fit.createTransformedShape(path) to color(attribute(tag, "fill") ?: "#000"), stroke)
            }
            return LineMarker(width, height, parts)
        }

        private fun attribute(tag: String, name: String) = Regex("""\s$name="([^"]*)"""").find(tag)?.groupValues?.get(1)

        private fun color(hex: String): Color =
            Color.decode(if (hex.length == 4) "#" + hex.drop(1).map { "$it$it" }.joinToString("") else hex)

        private fun path(data: String): Path2D.Double? {
            val tokens = TOKEN.findAll(data).map { it.value }.toList()
            val path = Path2D.Double()
            var i = 0
            var command = ' '
            fun number() = tokens[i++].toDouble()
            while (i < tokens.size) {
                if (tokens[i][0].isLetter()) command = tokens[i++][0]
                val x = path.currentPoint?.x ?: 0.0
                val y = path.currentPoint?.y ?: 0.0
                when (command) {
                    'M' -> path.moveTo(number(), number())
                    'L' -> path.lineTo(number(), number())
                    'l' -> path.lineTo(x + number(), y + number())
                    'c' -> path.curveTo(x + number(), y + number(), x + number(), y + number(), x + number(), y + number())
                    'z', 'Z' -> path.closePath()
                    else -> return null
                }
            }
            return path
        }
    }
}
