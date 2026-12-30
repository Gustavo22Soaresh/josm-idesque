package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.command.AddCommand
import org.openstreetmap.josm.command.ChangeMembersCommand
import org.openstreetmap.josm.command.ChangePropertyCommand
import org.openstreetmap.josm.command.Command
import org.openstreetmap.josm.command.DeleteCommand
import org.openstreetmap.josm.command.SequenceCommand
import org.openstreetmap.josm.data.osm.AbstractPrimitive
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.MultipolygonBuilder
import org.openstreetmap.josm.data.osm.MultipolygonBuilder.JoinedPolygon
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.RelationMember
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.tools.Geometry
import org.openstreetmap.josm.tools.Geometry.PolygonIntersection
import org.openstreetmap.josm.tools.I18n.tr

/**
 * Merges areas into a multipolygon, like iD's "Merge" operation (modules/actions/merge_polygon.ts):
 * whatever is inside becomes a hole, and the outer area's tags move to the relation. Unlike iD,
 * refuses anything that would give an invalid multipolygon or mix different tags.
 */
object MergeAreas {
    sealed interface Result
    class Done(val command: Command, val relation: Relation) : Result
    class Refused(val reason: String) : Result

    /** What will be merged, or null when the selection is not suitable. */
    fun pieces(selection: Collection<OsmPrimitive>): Set<OsmPrimitive>? {
        // The lasso and the rectangle also select the vertices of the areas.
        val chosen = selection.filterNot { it is Node && !it.isTagged && it.parentWays.isNotEmpty() }
        if (chosen.size !in 2..MAX) return null
        val pieces = chosen.mapTo(LinkedHashSet()) {
            when (it) {
                is Way -> multipolygonDrawnBy(it) ?: it.takeIf(::isArea)
                is Relation -> it.takeIf { r -> r.isMultipolygon && !r.hasIncompleteMembers() }
                else -> null
            } ?: return null
        }
        val ways = pieces.filterIsInstance<Way>()
        val relations = pieces.filterIsInstance<Relation>()
        if (pieces.size < 2 || ways.any { way -> relations.any { it in way.referrers } }) return null
        // They already form a multipolygon of their own.
        if (relations.isEmpty() && ways.first().referrers.any { r ->
                r is Relation && r.isMultipolygon && r.membersCount == ways.size && r.memberPrimitives.containsAll(ways)
            }
        ) return null
        return pieces
    }

    /** In JOSM, clicking a multipolygon selects its outline; here that stands for the whole relation. */
    internal fun multipolygonDrawnBy(way: Way): Relation? {
        if (way.isTagged) return null
        return way.referrers.filterIsInstance<Relation>().filter { it.isMultipolygon }.singleOrNull()?.takeIf { relation ->
            !relation.hasIncompleteMembers() && relation.members.any { it.member === way && it.role != "inner" }
        }
    }

    /** Roundabouts and other closed roads are lines, not areas. */
    internal fun isArea(way: Way): Boolean = way.isClosed && way.nodesCount > 3 && !way.hasIncompleteNodes() &&
        (way.hasTag("area", "yes") || LINES.none(way::hasKey))

    fun merge(dataSet: DataSet, pieces: Set<OsmPrimitive>): Result {
        val ways = pieces.filterIsInstance<Way>()
        // The oldest relation is kept, along with its history.
        val relations = pieces.filterIsInstance<Relation>().sortedWith(compareBy({ it.isNew }, { it.uniqueId }))
        val extra = relations.drop(1)
        if (extra.any { it.referrers.isNotEmpty() }) {
            return Refused(tr("One of the multipolygons is a member of another relation."))
        }

        val rings = runCatching {
            ways.map(::JoinedPolygon) + relations.flatMap { MultipolygonBuilder.joinWays(it.getMemberPrimitives(Way::class.java)) }
        }.getOrElse { return Refused(tr("One of the multipolygons has an open outline.")) }
        val depth = IntArray(rings.size)
        for (i in rings.indices) for (j in 0 until i) {
            if (sides(rings[i]).any(sides(rings[j])::contains)) return Refused(tr("The areas share a side."))
            when (Geometry.polygonIntersection(rings[i].nodes, rings[j].nodes)) {
                PolygonIntersection.FIRST_INSIDE_SECOND -> depth[i]++
                PolygonIntersection.SECOND_INSIDE_FIRST -> depth[j]++
                PolygonIntersection.CROSSING -> return Refused(tr("The outlines of the areas cross each other."))
                else -> {}
            }
        }
        val roles = rings.indices.flatMap { i -> rings[i].ways.map { it to if (depth[i] % 2 == 0) "outer" else "inner" } }
        // Labels and other members that are not ways stay in the relation.
        val others = relations.flatMap { it.members }.filter { it.member !is Way }
        val members = roles.sortedByDescending { it.second }.map { (way, role) -> RelationMember(role, way) } + others

        val outer = roles.filter { it.second == "outer" }.mapTo(HashSet()) { it.first }
        val tags = LinkedHashMap<String, String>()
        relations.firstOrNull()?.keys?.let(tags::putAll)
        val commands = ArrayList<Command>()
        for (source in extra + ways.filter(outer::contains)) {
            val moved = source.keys.filterKeys { it != "type" }.filter { (key, value) -> !isLineOnly(key, value) }
            for ((key, value) in moved) {
                val current = tags[key]
                if (current != null && current != value && key !in AbstractPrimitive.getUninterestingKeys()) {
                    return Refused(tr("The areas have different values for {0}: {1} and {2}.", key, current, value))
                }
                tags.putIfAbsent(key, value)
            }
            if (source is Way && moved.isNotEmpty()) {
                commands += ChangePropertyCommand(dataSet, listOf(source), moved.mapValues { null })
            }
        }
        tags.remove("area")
        tags["type"] = "multipolygon"

        val kept = relations.firstOrNull()
        if (kept == null) {
            val relation = Relation()
            relation.setKeys(tags)
            relation.members = members
            commands += AddCommand(dataSet, relation)
            return Done(SequenceCommand(tr("Create multipolygon"), commands), relation)
        }
        commands += ChangeMembersCommand(dataSet, kept, members)
        val changed = tags.filter { (key, value) -> kept[key] != value } + if (kept.hasKey("area")) mapOf("area" to null) else emptyMap()
        if (changed.isNotEmpty()) commands += ChangePropertyCommand(dataSet, listOf(kept), changed)
        if (extra.isNotEmpty()) commands += DeleteCommand(dataSet, extra)
        return Done(SequenceCommand(tr("Merge into multipolygon"), commands), kept)
    }

    private fun sides(ring: JoinedPolygon): Set<Set<Node>> =
        (ring.nodes + ring.nodes.first()).zipWithNext { a, b -> setOf(a, b) }.filterTo(HashSet()) { it.size == 2 }

    /** osmWayOnlyTags in iD's modules/osm/tags.ts. */
    private fun isLineOnly(key: String, value: String) = key == "natural" && value == "coastline"

    private const val MAX = 200
    private val LINES = listOf("highway", "railway")
}
