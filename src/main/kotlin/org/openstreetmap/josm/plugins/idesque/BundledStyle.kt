package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.data.preferences.BooleanProperty
import org.openstreetmap.josm.data.preferences.sources.MapPaintPrefHelper
import org.openstreetmap.josm.data.preferences.sources.SourceEntry
import org.openstreetmap.josm.data.preferences.sources.SourceType
import org.openstreetmap.josm.gui.mappaint.MapPaintStyles
import org.openstreetmap.josm.tools.Logging

/** Adds the style bundled with the plugin to JOSM's list of map paint styles. */
object BundledStyle {
    const val URL = "resource://idesque/idesque.mapcss"

    private val ACTIVATED = BooleanProperty("idesque.style.activated", false)

    /**
     * The first time, activates the style and deactivates the others, which would mix with it.
     * Nothing is deleted, and from then on whatever the user picks in the style list is respected.
     */
    fun install() {
        if (ACTIVATED.get()) return
        val entries = withStyle(MapPaintPrefHelper.INSTANCE.get())
        MapPaintPrefHelper.INSTANCE.put(entries)
        ACTIVATED.put(true)
        Logging.info("idesque: map style activated")
        // Plugin installed while JOSM was running: the styles were already read, so read them again.
        if (MapPaintStyles.getStyles().styleSources.isNotEmpty()) MapPaintStyles.readFromPreferences()
    }

    fun isActive(): Boolean = MapPaintStyles.getStyles().styleSources.any { it.active && it.url == URL }

    internal fun withStyle(current: List<SourceEntry>): List<SourceEntry> =
        current.filter { it.url != URL }.map { old ->
            SourceEntry(old.type, old.url, old.name, old.title, false)
        } + SourceEntry(SourceType.MAP_PAINT_STYLE, URL, "idesque", "iDesque", true)
}
