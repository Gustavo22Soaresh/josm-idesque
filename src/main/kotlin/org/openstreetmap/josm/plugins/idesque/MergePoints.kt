package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.command.ChangeMembersCommand
import org.openstreetmap.josm.command.ChangeNodesCommand
import org.openstreetmap.josm.command.ChangePropertyCommand
import org.openstreetmap.josm.command.Command
import org.openstreetmap.josm.command.DeleteCommand
import org.openstreetmap.josm.command.MoveCommand
import org.openstreetmap.josm.command.SequenceCommand
import org.openstreetmap.josm.data.osm.AbstractPrimitive
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.RelationMember
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.tools.I18n.tr

/**
 * Merges standalone points into a line or area, like iD's "Merge" operation (modules/actions/merge.ts):
 * the tags and the relations of the points move to the line or area. A point that is already in OSM
 * becomes one of its nodes, which keeps the point's history. Unlike iD, which joins different values
 * with a semicolon, the user chooses one of them: see [conflicts].
 */
object MergePoints {
    /** [target] is a way or a multipolygon. */
    class Pieces(val points: List<Node>, val target: OsmPrimitive) {
        val isArea get() = target is Relation || target is Way && MergeAreas.isArea(target)
    }

    /** What will be merged, or null when the selection is not suitable. */
    fun pieces(selection: Collection<OsmPrimitive>): Pieces? {
        val (nodes, others) = selection.partition { it is Node }
        // As in iD, vertices that are also selected do not matter.
        val points = nodes.filterIsInstance<Node>().filter { it.parentWays.isEmpty() }
        if (points.isEmpty() || points.any { !it.isTagged || !it.isLatLonKnown }) return null
        val target = when (val chosen = others.singleOrNull()) {
            is Way -> MergeAreas.multipolygonDrawnBy(chosen)
                // The tags belong to a relation that is not fully downloaded, not to this outline.
                ?: chosen.takeUnless { !it.isTagged && it.referrers.any { r -> r is Relation && r.isMultipolygon } }
            else -> chosen
        }
        val isSuitable = when (target) {
            is Way -> target.nodesCount > 1 && !target.hasIncompleteNodes()
            // JOSM also treats boundaries as multipolygons, but their points are labels and capitals.
            is Relation -> target.hasTag("type", "multipolygon") && !target.hasIncompleteMembers()
            else -> false
        }
        return if (isSuitable) Pieces(points, target!!) else null
    }

    /** Tags with more than one value, with the target's first. */
    fun conflicts(pieces: Pieces): Map<String, List<String>> =
        values(pieces).filter { (key, values) -> values.size > 1 && !AbstractPrimitive.isUninterestingKey(key) }

    private fun values(pieces: Pieces): Map<String, List<String>> {
        val result = LinkedHashMap<String, LinkedHashSet<String>>()
        for (source in listOf(pieces.target) + pieces.points) for ((key, value) in source.keys) {
            if (key == "type" && pieces.target is Relation && source !== pieces.target) continue
            result.getOrPut(key, ::LinkedHashSet) += value
        }
        return result.mapValues { it.value.toList() }
    }

    /** All the values in one, as OSM does for lists. */
    fun joined(values: List<String>): String =
        values.flatMap { it.split(';') }.map(String::trim).distinct().joinToString(";").take(MAX_VALUE)

    /** [choices] has a value for each of the [conflicts]; a blank one removes the tag. */
    fun merge(dataSet: DataSet, pieces: Pieces, choices: Map<String, String> = emptyMap()): Command {
        val (points, target) = pieces.points to pieces.target
        val commands = ArrayList<Command>()

        val tags = values(pieces).mapValues { (key, values) -> choices[key]?.trim() ?: joined(values) }
        val changed = tags.filter { (key, value) -> target[key].orEmpty() != value }
        if (changed.isNotEmpty()) commands += ChangePropertyCommand(dataSet, listOf(target), changed)

        val relations = points.flatMap { it.referrers }.filterIsInstance<Relation>().distinct()
        for (relation in relations) commands += ChangeMembersCommand(dataSet, relation, membersWithout(relation, points, target))

        // Only the first outline of a multipolygon receives points, as in iD.
        val way = target as? Way ?: (target as Relation).getMemberPrimitives(Way::class.java).first()
        val swaps = swaps(way, points)
        for ((node, point) in swaps) {
            val moved = point.keys.mapValues { null } + node.keys
            commands += ChangePropertyCommand(dataSet, listOf(point), moved)
            commands += MoveCommand(point, node.coor)
        }
        if (swaps.isNotEmpty()) commands += ChangeNodesCommand(dataSet, way, way.nodes.map { swaps[it] ?: it })
        commands += DeleteCommand(dataSet, points - swaps.values.toSet() + swaps.keys)
        return SequenceCommand(if (pieces.isArea) tr("Merge point into area") else tr("Merge point into line"), commands)
    }

    /** The target takes the place of the points, once. */
    private fun membersWithout(relation: Relation, points: List<Node>, target: OsmPrimitive): List<RelationMember> {
        var isMember = relation === target || relation.members.any { it.member === target }
        return relation.members.mapNotNull {
            when {
                it.member !in points -> it
                isMember -> null
                else -> RelationMember(it.role, target).also { isMember = true }
            }
        }
    }

    /** Which node of the way gives its place to each point already in OSM: a new one or, failing that, an untagged one. */
    private fun swaps(way: Way, points: List<Node>): Map<Node, Node> {
        val free = way.nodes.distinct().filterTo(ArrayList()) { it.referrers.size == 1 }
        val result = LinkedHashMap<Node, Node>()
        for (point in points.filterNot { it.isNew }) {
            val node = free.firstOrNull { it.isNew } ?: free.firstOrNull { !it.isTagged } ?: break
            free -= node
            result[node] = point
        }
        return result
    }

    private const val MAX_VALUE = 255
}
