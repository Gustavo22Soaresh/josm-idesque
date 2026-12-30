package org.openstreetmap.josm.plugins.idesque

import java.awt.KeyEventDispatcher
import java.awt.GridBagLayout
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.MenuElement
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import org.openstreetmap.josm.actions.JosmAction
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.data.UndoRedoHandler
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.gui.Notification
import org.openstreetmap.josm.tools.GBC
import org.openstreetmap.josm.tools.I18n.tr
import org.openstreetmap.josm.tools.ImageProvider
import org.openstreetmap.josm.tools.Shortcut

/**
 * iD's "Merge": areas into a multipolygon ([MergeAreas]) or points into a line or area ([MergePoints]).
 * It is in the Tools menu, on right-clicking the map and on the C key, as in iD. That key is JOSM's
 * "Combine Way", and the "Merge Nodes" key (M) opens the same menu as the right button. Both keys stay
 * with JOSM when the selection is neither of these.
 */
class MergeAction : JosmAction(
    tr("Merge, as in iD"), ImageProvider("multipoly_create"),
    tr("Merges the selected areas into a multipolygon, or a point into the selected line or area (C key)."),
    Shortcut.registerShortcut("idesque:mergeareas", tr("Merge, as in iD"), 0, Shortcut.NONE),
    true, "idesque/mergeareas", true,
), KeyEventDispatcher {
    private var swallowTyped = false

    init {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this)
    }

    override fun actionPerformed(e: ActionEvent?) {
        val dataSet = layerManager.editDataSet?.takeUnless { it.isLocked } ?: return
        val points = MergePoints.pieces(dataSet.selected)
        if (points != null) return mergePoints(dataSet, points)
        when (val result = MergeAreas.merge(dataSet, MergeAreas.pieces(dataSet.selected) ?: return)) {
            is MergeAreas.Refused ->
                Notification(tr("Cannot merge: {0}", result.reason)).setIcon(JOptionPane.WARNING_MESSAGE).show()
            is MergeAreas.Done -> {
                UndoRedoHandler.getInstance().add(result.command)
                dataSet.setSelected(result.relation)
            }
        }
    }

    private fun mergePoints(dataSet: DataSet, pieces: MergePoints.Pieces) {
        val conflicts = MergePoints.conflicts(pieces)
        val choices = if (conflicts.isEmpty()) emptyMap() else askValues(conflicts) ?: return
        UndoRedoHandler.getInstance().add(MergePoints.merge(dataSet, pieces, choices))
        dataSet.setSelected(pieces.target)
    }

    /** One editable list per tag, starting with the value of the line or area. Null when canceled. */
    private fun askValues(conflicts: Map<String, List<String>>): Map<String, String>? {
        val panel = JPanel(GridBagLayout())
        panel.add(JLabel(tr("The objects have different values. Choose which ones to keep:")), GBC.eol().insets(0, 0, 0, 10))
        val fields = conflicts.mapValues { (key, values) ->
            JComboBox((values + MergePoints.joined(values)).toTypedArray()).also {
                it.isEditable = true
                panel.add(JLabel(key), GBC.std().insets(0, 2, 10, 2))
                panel.add(it, GBC.eol().fill(GBC.HORIZONTAL).insets(0, 2, 0, 2))
            }
        }
        val answer = JOptionPane.showConfirmDialog(
            MainApplication.getMainFrame(), JScrollPane(panel).apply { border = null }, name(),
            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE,
        )
        if (answer != JOptionPane.OK_OPTION) return null
        return fields.mapValues { (_, field) -> field.editor.item?.toString().orEmpty() }
    }

    /** What the action does with the current selection. */
    private fun name(): String = when (MergePoints.pieces(layerManager.editDataSet?.selected.orEmpty())?.isArea) {
        true -> tr("Merge point into area")
        false -> tr("Merge point into line")
        null -> tr("Merge into multipolygon")
    }

    override fun updateEnabledState() = updateEnabledStateOnCurrentSelection()

    override fun updateEnabledState(selection: Collection<OsmPrimitive>) {
        isEnabled = layerManager.editDataSet?.isLocked == false &&
            (MergePoints.pieces(selection) != null || MergeAreas.pieces(selection) != null)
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
        val first = popup.add(this).also { it.text = name() }
        // With points in the selection, the user may really want to merge the points.
        if (layerManager.editDataSet?.selectedNodes?.isNotEmpty() == true) popup.add(MainApplication.getMenu().mergeNodes)
        popup.show(mapView, at.x, at.y)
        MenuSelectionManager.defaultManager().selectedPath = arrayOf<MenuElement>(popup, first)
    }

    private fun isCurrentlyEnabled(): Boolean {
        updateEnabledState()
        return isEnabled
    }

    /** Right-clicking with something to merge selected opens the menu. Dragging still moves the map. */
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
