package org.openstreetmap.josm.plugins.idesque

import java.awt.Component
import java.awt.Cursor
import java.awt.EventQueue
import java.awt.event.MouseEvent
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import javax.swing.SwingUtilities
import org.openstreetmap.josm.actions.mapmode.DeleteAction
import org.openstreetmap.josm.actions.mapmode.MapMode
import org.openstreetmap.josm.actions.mapmode.ParallelWayAction
import org.openstreetmap.josm.actions.mapmode.SelectAction
import org.openstreetmap.josm.data.preferences.BooleanProperty
import org.openstreetmap.josm.gui.MainApplication
import org.openstreetmap.josm.gui.MapView
import org.openstreetmap.josm.tools.Logging

/**
 * Replaces JOSM's map cursors with those in [MapCursor]. Every cursor change goes through the
 * map's CursorManager; here an invisible component receives the cursor in place of the map and
 * hands it the equivalent one. Anything not recognized stays the way JOSM drew it.
 */
class CursorTheme(private val mapView: MapView) {
    private val translator = object : Component() {
        override fun setCursor(cursor: Cursor?) {
            val ours = runCatching { find(cursor, MainApplication.getMap()?.mapMode, isPanning())?.cursor }
                .onFailure(Logging::debug).getOrNull()
            plain = ours ?: cursor
            mapView.cursor = override?.cursor ?: plain
        }
    }

    /** The cursor JOSM asked for most recently. */
    private var plain: Cursor? = null

    /** While not null, takes the place of whatever JOSM asks for. */
    var override: MapCursor? = null
        set(value) {
            if (field == value || !ENABLED.get()) return
            field = value
            mapView.cursor = value?.cursor ?: plain
        }

    fun install() {
        if (!ENABLED.get()) return
        mapView.cursorManager.removeComponent(mapView)
        mapView.cursorManager.addComponent(translator)
    }

    fun uninstall() {
        if (!ENABLED.get()) return
        mapView.cursorManager.removeComponent(translator)
        mapView.cursorManager.addComponent(mapView)
    }

    /** JOSM uses one cursor for moving both objects and the map; the map moves with the right button. */
    private fun isPanning(): Boolean =
        (EventQueue.getCurrentEvent() as? MouseEvent)?.let(SwingUtilities::isRightMouseButton) ?: false

    companion object {
        private val ENABLED = BooleanProperty("idesque.cursors", true)

        private val SELECT = SelectAction::class.java.name + "\$SelectActionCursor"
        private val DELETE = DeleteAction::class.java.name + "\$DeleteMode"

        /** The cursors JOSM keeps in the constants of these classes. */
        internal val CONSTANTS = mapOf(
            SELECT to mapOf(
                "rect" to MapCursor.ARROW, "rect_add" to MapCursor.ADD, "rect_rm" to MapCursor.REMOVE,
                "way" to MapCursor.WAY, "way_add" to MapCursor.ADD, "way_rm" to MapCursor.REMOVE,
                "node" to MapCursor.NODE, "node_add" to MapCursor.ADD, "node_rm" to MapCursor.REMOVE,
                "virtual_node" to MapCursor.ADD, "scale" to MapCursor.SCALE, "rotate" to MapCursor.ROTATE,
                "merge" to MapCursor.CROSS, "merge_to_node" to MapCursor.CROSS_NODE, "lasso" to MapCursor.LASSO,
            ),
            DELETE to mapOf(
                "none" to MapCursor.DELETE, "segment" to MapCursor.DELETE_SEGMENT,
                "node" to MapCursor.DELETE, "node_with_references" to MapCursor.DELETE,
                "way" to MapCursor.DELETE, "way_with_references" to MapCursor.DELETE,
                "way_with_nodes" to MapCursor.DELETE,
            ),
        )

        /** The cursors each tool keeps in its own fields. "cursor" is the initial one. */
        internal val FIELDS = mapOf(
            "SelectAction.cursor" to MapCursor.ARROW,
            "SelectLassoAction.cursor" to MapCursor.LASSO,
            "DeleteAction.cursor" to MapCursor.DELETE,
            "DrawAction.cursor" to MapCursor.CROSS,
            "DrawAction.cursorJoinNode" to MapCursor.CROSS_NODE,
            "DrawAction.cursorJoinWay" to MapCursor.CROSS_WAY,
            "ExtrudeAction.cursor" to MapCursor.EXTRUDE,
            "ExtrudeAction.cursorCreateNew" to MapCursor.EXTRUDE,
            "ExtrudeAction.cursorTranslate" to MapCursor.MOVE,
            "ExtrudeAction.cursorCreateNodes" to MapCursor.ADD,
            "ParallelWayAction.cursor" to MapCursor.PARALLEL,
            "ImproveWayAccuracyAction.cursorSelect" to MapCursor.ARROW,
            "ImproveWayAccuracyAction.cursorSelectHover" to MapCursor.POINTER,
            "ImproveWayAccuracyAction.cursorImprove" to MapCursor.CROSS,
            "ImproveWayAccuracyAction.cursorImproveAdd" to MapCursor.CROSS_ADD,
            "ImproveWayAccuracyAction.cursorImproveDelete" to MapCursor.CROSS_DELETE,
            "ImproveWayAccuracyAction.cursorImproveAddLock" to MapCursor.CROSS_LOCK,
            "ImproveWayAccuracyAction.cursorImproveLock" to MapCursor.CROSS_LOCK,
            "AddNoteAction.cursor" to MapCursor.CROSS_NOTE,
            "SplitMode.cursor" to MapCursor.CROSS,
            "ZoomAction.cursor" to MapCursor.ZOOM,
            "ImageryAdjustAction.cursor" to MapCursor.MOVE,
        )

        private val constants: Map<Cursor, MapCursor> by lazy {
            val known = IdentityHashMap<Cursor, MapCursor>()
            for ((type, names) in CONSTANTS) runCatching {
                val owner = Class.forName(type)
                val field = owner.getDeclaredField("c").apply { isAccessible = true }
                for (constant in owner.enumConstants) {
                    val cursor = field.get(constant) as? Cursor ?: continue
                    names[(constant as Enum<*>).name]?.let { known[cursor] = it }
                }
            }.onFailure(Logging::debug)
            known
        }

        internal fun find(cursor: Cursor?, mode: MapMode?, panning: Boolean): MapCursor? = when (cursor?.type) {
            null, Cursor.DEFAULT_CURSOR -> MapCursor.ARROW
            Cursor.MOVE_CURSOR -> if (panning) MapCursor.PAN else MapCursor.MOVE
            Cursor.HAND_CURSOR -> MapCursor.POINTER
            Cursor.CROSSHAIR_CURSOR -> MapCursor.CROSS
            Cursor.CUSTOM_CURSOR -> constants[cursor] ?: mode?.let { fieldOf(it, cursor) }
            else -> null
        }

        private fun fieldOf(mode: MapMode, cursor: Cursor): MapCursor? {
            // This tool creates new cursors on every key press without keeping them.
            if (mode is ParallelWayAction) return MapCursor.PARALLEL
            for (owner in generateSequence<Class<*>>(mode.javaClass) { it.superclass }) {
                for (field in owner.declaredFields) {
                    if (field.type != Cursor::class.java || Modifier.isStatic(field.modifiers)) continue
                    field.isAccessible = true
                    if (field.get(mode) === cursor) FIELDS["${mode.javaClass.simpleName}.${field.name}"]?.let { return it }
                }
                if (owner == MapMode::class.java) break
            }
            return null
        }
    }
}
