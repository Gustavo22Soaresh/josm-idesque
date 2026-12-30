package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.Way

/**
 * Which vertices to show. The style already draws iD's permanent ones (tagged, line ends and
 * connections); these are the rest, which only appear while the way or area is active.
 */
object VertexRules {
    private val LINE_KEYS = listOf("highway", "railway", "waterway", "barrier", "aeroway")

    /**
     * Vertices still to be drawn for the [active] objects (selected or under the mouse).
     * As in iD, an active node also shows the other vertices of the ways it belongs to.
     * [wayFilter] allows off-screen ways to be discarded early.
     */
    fun of(active: Collection<OsmPrimitive>, wayFilter: (Way) -> Boolean = { true }): Set<Node> {
        val ways = LinkedHashSet<Way>()
        for (primitive in active) {
            when (primitive) {
                is Way -> ways += primitive
                is Node -> ways += primitive.parentWays
                is Relation -> if (primitive.isMultipolygon) ways += memberWays(primitive)
            }
        }
        return ways.asSequence()
            .filter { it.isDrawable && wayFilter(it) }
            .flatMap { it.nodes }
            .filterTo(LinkedHashSet()) { it.isDrawable && !isShownByStyle(it) }
    }

    fun memberWays(relation: Relation): List<Way> = relation.memberPrimitivesList.filterIsInstance<Way>()

    /** Vertex used by more than one way: iD paints it gray. */
    fun isShared(node: Node): Boolean = node.parentWays.size > 1

    /** Mirrors the "Points and vertices" section of scripts/generate_theme.py. */
    fun isShownByStyle(node: Node): Boolean {
        if (node.isTagged || node.isSelected) return true
        val parents = node.parentWays.filter { it.isTagged }
        return parents.any { !it.isClosed && it.isFirstLastNode(node) } ||
            isShared(node) && parents.any(::isLine)
    }

    private fun isLine(way: Way): Boolean =
        !way.isClosed || LINE_KEYS.any(way::hasKey) && !way.hasTag("area", "yes")
}
