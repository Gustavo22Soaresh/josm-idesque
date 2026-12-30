package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.gui.mappaint.Cascade
import org.openstreetmap.josm.gui.mappaint.MapPaintStyles
import org.openstreetmap.josm.gui.mappaint.MultiCascade
import org.openstreetmap.josm.gui.mappaint.mapcss.MapCSSStyleSource
import org.openstreetmap.josm.gui.mappaint.styleelement.MapImage
import kotlin.math.roundToInt

/** Asks the bundled style how an object is drawn, so that the halo fits it. */
class ThemeLook(private val metersPer100Px: Double) {
    private val theme = MapPaintStyles.getStyles().styleSources
        .firstOrNull { it.active && it.url == BundledStyle.URL } as? MapCSSStyleSource

    /** Stroke width, including the casing. */
    fun lineWidth(way: Way): Double {
        val style = styleOf(way) ?: return DEFAULT_LINE_WIDTH
        return listOf("default", "casing").filter(style::hasLayer)
            .maxOf { style.getCascade(it).number("width") }.coerceAtLeast(1.0)
    }

    /** Icon of the node, or null when it is just a dot (or when the style is not active). */
    fun icon(node: Node): MapImage? {
        val source = theme ?: return null
        val cascade = styleOf(node)?.takeIf { it.hasLayer("default") }?.getCascade("default") ?: return null
        // On selection the style swaps icon-image for this property, and the plugin draws the icon.
        val path = (cascade["idesque-icon"] ?: cascade["icon-image"])?.let(::iconPath) ?: return null
        val x = cascade.number("icon-offset-x").roundToInt()
        val y = cascade.number("icon-offset-y").roundToInt()
        // Cached because JOSM loads the image in the background: a new one on every paint would flicker.
        return ICONS.getOrPut("$path $x $y") {
            MapImage(path, source).apply {
                offsetX = x
                offsetY = y
            }
        }
    }

    private fun styleOf(primitive: OsmPrimitive): MultiCascade? =
        theme?.let { MultiCascade().apply { it.apply(this, primitive, metersPer100Px, false) } }

    private fun iconPath(value: Any): String? = when (value) {
        is MapPaintStyles.IconReference -> value.iconName
        else -> value.toString()
    }.takeIf { it.endsWith(".svg") }

    private fun Cascade.number(key: String): Double = get(key, 0f, Float::class.javaObjectType).toDouble()

    companion object {
        fun isAddress(icon: MapImage) = icon.name.endsWith("/_address.svg")

        /** Circles are centered on the node, unlike pins: vertices, and points with a direction up close. */
        fun isCircle(icon: MapImage) = "/vertex/" in icon.name

        /** Point with a direction but no preset icon. */
        fun isDot(icon: MapImage) = icon.name.endsWith("/vertex/_.svg")

        private const val DEFAULT_LINE_WIDTH = 3.0
        private val ICONS = HashMap<String, MapImage>()
    }
}
