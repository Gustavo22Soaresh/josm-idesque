package org.openstreetmap.josm.plugins.idesque

import java.awt.Color
import javax.swing.JCheckBoxMenuItem
import org.openstreetmap.josm.data.preferences.BooleanProperty
import org.openstreetmap.josm.data.preferences.NamedColorProperty
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapFrame
import org.openstreetmap.josm.plugins.Plugin
import org.openstreetmap.josm.plugins.PluginInformation
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.tools.Logging

/** Entry point: activates the style and hooks the mouse and selection behaviour up to the map. */
class IdesquePlugin(info: PluginInformation) : Plugin(info) {
    private var overlay: SelectionOverlay? = null
    private var pinGrab: PinGrab? = null
    private var cursors: CursorTheme? = null
    private var lasso: Lasso? = null
    private var dragConnect: DragConnect? = null
    private var mergeAreas: MergeAreasAction? = null

    init {
        // A problem with the styles must not keep the plugin from loading.
        runCatching { BundledStyle.install() }.onFailure(Logging::error)
        runCatching { SmoothMapRenderer.install() }.onFailure(Logging::error)
        hideVirtualNodes()
        replaceHighlight()
    }

    override fun mapFrameInitialized(oldFrame: MapFrame?, newFrame: MapFrame?) {
        overlay?.uninstall()
        overlay = newFrame?.let { SelectionOverlay(it.mapView).apply { install() } }
        pinGrab?.uninstall()
        pinGrab = newFrame?.let { PinGrab(it.mapView).apply { install() } }
        cursors?.uninstall()
        cursors = newFrame?.let { CursorTheme(it.mapView).apply { install() } }
        lasso?.uninstall()
        lasso = newFrame?.let { Lasso(it.mapView).apply { install() } }
        dragConnect?.uninstall()
        // After PinGrab: both shift the mouse, and this one starts from the other's result.
        dragConnect = newFrame?.let { frame -> DragConnect(frame.mapView, ::showTarget).apply { install() } }
        if (newFrame != null) addMenu()
        // These go away together with the old map, so they never need to be removed.
        newFrame?.mapView?.let { map ->
            map.addMouseListener(AddPointOnDoubleClick(map))
            mergeAreas?.let { map.addMouseListener(it.RightClick(map)) }
        }
    }

    private fun showTarget(target: DragConnect.Target?) {
        overlay?.connecting = (target as? DragConnect.OnLine)?.way
        cursors?.override = when (target) {
            is DragConnect.OnNode -> MapCursor.CROSS_NODE
            is DragConnect.OnLine -> MapCursor.CROSS_WAY
            null -> null
        }
    }

    /** The plugin loads before the menu exists, so the items are only added with the first map. */
    private fun addMenu() {
        if (mergeAreas != null) return
        val merge = MergeAreasAction().also { mergeAreas = it }
        val toggle = DragConnect.Toggle()
        val item = JCheckBoxMenuItem(toggle)
        toggle.addButtonModel(item.model)
        MainApplication.getMenu().toolsMenu.apply {
            add(merge)
            add(item)
        }
    }

    /**
     * Turns off the small yellow crosses in the middle of segments; double-clicking replaces them.
     * Only the first time: they can be turned back on in the JOSM preferences.
     */
    private fun hideVirtualNodes() {
        if (VIRTUAL_NODES_HIDDEN.get()) return
        Config.getPref().putInt("mappaint.node.virtual-size", 0)
        VIRTUAL_NODES_HIDDEN.put(true)
    }

    /**
     * Replaces JOSM's red hover highlight with iD's halo, painted in [SelectionOverlay].
     * The highlight of a node about to be merged while dragging is still JOSM's, but in iD's color.
     */
    private fun replaceHighlight() {
        if (HIGHLIGHT_REPLACED.get()) return
        Config.getPref().putBoolean("draw.target-highlight", false)
        NamedColorProperty("highlight", Color.RED).let { if (!it.isSet) it.put(Halo.COLOR) }
        HIGHLIGHT_REPLACED.put(true)
    }

    private companion object {
        val HIGHLIGHT_REPLACED = BooleanProperty("idesque.highlight.replaced", false)
        val VIRTUAL_NODES_HIDDEN = BooleanProperty("idesque.virtual-nodes.hidden", false)
    }
}
