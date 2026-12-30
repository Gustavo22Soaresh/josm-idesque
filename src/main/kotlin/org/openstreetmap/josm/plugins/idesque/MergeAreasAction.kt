package org.openstreetmap.josm.plugins.idesque

import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JOptionPane
import javax.swing.JPopupMenu
import javax.swing.MenuElement
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import org.openstreetmap.josm.actions.JosmAction
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.data.UndoRedoHandler
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.gui.Notification
import org.openstreetmap.josm.tools.I18n.tr
import org.openstreetmap.josm.tools.ImageProvider
import org.openstreetmap.josm.tools.Shortcut

/**
 * "Merge into multipolygon": in the Tools menu, on right-clicking the map and on the C key, as in iD.
 * That key is JOSM's "Combine Way", and the "Merge Nodes" key (M) opens the same menu as the right
 * button. Both keys stay with JOSM when the selection is not made of areas.
 */
class MergeAreasAction : JosmAction(
    tr("Merge into multipolygon"), ImageProvider("multipoly_create"),
    tr("Merges the selected areas: the inner one becomes a hole in the outer one (C key)."),
    Shortcut.registerShortcut("idesque:mergeareas", tr("Merge into multipolygon"), 0, Shortcut.NONE),
    true, "idesque/mergeareas", true,
), KeyEventDispatcher {
    private var swallowTyped = false

    init {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this)
    }

    override fun actionPerformed(e: ActionEvent?) {
        val dataSet = layerManager.editDataSet?.takeUnless { it.isLocked } ?: return
        when (val result = MergeAreas.merge(dataSet, MergeAreas.pieces(dataSet.selected) ?: return)) {
            is MergeAreas.Refused ->
                Notification(tr("Cannot merge: {0}", result.reason)).setIcon(JOptionPane.WARNING_MESSAGE).show()
            is MergeAreas.Done -> {
                UndoRedoHandler.getInstance().add(result.command)
                dataSet.setSelected(result.relation)
            }
        }
    }

    override fun updateEnabledState() = updateEnabledStateOnCurrentSelection()

    override fun updateEnabledState(selection: Collection<OsmPrimitive>) {
        isEnabled = layerManager.editDataSet?.isLocked == false && MergeAreas.pieces(selection) != null
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // The same key press also produces a "key typed" event, which JOSM must not see.
        if (e.id == KeyEvent.KEY_TYPED && swallowTyped) return true
        if (e.id == KeyEvent.KEY_RELEASED) swallowTyped = false
        if (e.id != KeyEvent.KEY_PRESSED || e.component is JTextComponent) return false
        if (SwingUtilities.getWindowAncestor(e.component ?: return false) !== MainApplication.getMainFrame()) return false
        val menu = MainApplication.getMenu() ?: return false
        val combine = menu.combineWay.shortcut?.isEvent(e) == true
        val merge = menu.mergeNodes.shortcut?.isEvent(e) == true
        if (!combine && !merge || !isCurrentlyEnabled()) return false
        val map = MainApplication.getMap()?.mapView ?: return false
        swallowTyped = true
        if (combine) actionPerformed(null)
        else showMenu(map, map.mousePosition ?: Point(map.width / 2, map.height / 2))
        return true
    }

    /** With the first option already highlighted: Enter confirms and Esc cancels. */
    private fun showMenu(mapView: MapView, at: Point) {
        val popup = JPopupMenu()
        val first = popup.add(this)
        // With points in the selection, the user may really want to merge the points.
        if (layerManager.editDataSet?.selectedNodes?.isNotEmpty() == true) popup.add(MainApplication.getMenu().mergeNodes)
        popup.show(mapView, at.x, at.y)
        MenuSelectionManager.defaultManager().selectedPath = arrayOf<MenuElement>(popup, first)
    }

    private fun isCurrentlyEnabled(): Boolean {
        updateEnabledState()
        return isEnabled
    }

    /** Right-clicking with areas selected opens the menu. Dragging still moves the map. */
    inner class RightClick(private val mapView: MapView) : MouseAdapter() {
        private var pressed: Point? = null

        override fun mousePressed(e: MouseEvent) {
            pressed = if (e.button == MouseEvent.BUTTON3) e.point else null
        }

        override fun mouseReleased(e: MouseEvent) {
            val start = pressed ?: return
            pressed = null
            if (e.button != MouseEvent.BUTTON3 || start.distance(e.point) > 4) return
            if (MainApplication.getMap()?.mapMode !is SelectAction || !isCurrentlyEnabled()) return
            showMenu(mapView, e.point)
        }
    }
}
