package org.openstreetmap.josm.plugins.idesque

import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Which way the object at a node faces: cameras, benches, signs, traffic signals and so on.
 * Same rules as osmNode.directions in iD's modules/osm/node.ts.
 */
object Directions {
    /** [angle] in degrees, clockwise from north. [isSide] when the tag tells a side of the way, not a direction. */
    data class Direction(val angle: Double, val isSide: Boolean = false)

    private val CARDINAL = listOf(
        "north" to "n", "northnortheast" to "nne", "northeast" to "ne", "eastnortheast" to "ene",
        "east" to "e", "eastsoutheast" to "ese", "southeast" to "se", "southsoutheast" to "sse",
        "south" to "s", "southsouthwest" to "ssw", "southwest" to "sw", "westsouthwest" to "wsw",
        "west" to "w", "westnorthwest" to "wnw", "northwest" to "nw", "northnorthwest" to "nnw",
    ).flatMapIndexed { i, (long, short) -> listOf(long to i * 22.5, short to i * 22.5) }.toMap()
    private val NUMBER = Regex("""[+-]?(\d+\.?\d*|\.\d+)""")
    private val SIDE_TAGS = listOf("side", "railway:signal:position")
    private val SIDES = setOf("left", "right", "both")
    private const val SUFFIX = ":direction"

    fun of(node: Node): Set<Direction> {
        if (!node.isTagged || !node.isLatLonKnown) return emptySet()
        val roads = node.parentWays.count { it.hasKey("highway") && !isArea(it) }
        if (roads > 1 && node["stop"].equals("all", ignoreCase = true)) return alongWays(node, "all", false)
        node["railway:turnout_side"]?.takeIf { node.parentWays.size > 1 }?.let { return turnout(node, it.lowercase()) }

        val result = LinkedHashSet<Direction>()
        sideOf(node)?.let { result += alongWays(node, it, true) }
        // A more specific tag, such as camera:direction, wins over the plain one.
        val key = node.keys.keys.firstOrNull { it.endsWith(SUFFIX, ignoreCase = true) } ?: "direction"
        for (value in node[key].orEmpty().lowercase().split(';').map(String::trim)) {
            val angle = CARDINAL[value] ?: value.takeIf(NUMBER::matches)?.toDouble()
            if (angle != null) result += Direction(angle.mod(360.0)) else result += alongWays(node, value, false)
        }
        return result
    }

    private fun sideOf(node: Node): String? {
        // The side is from the cyclist's point of view, which is unknown without a direction.
        val isAmbiguous = isWaitingAid(node) && node["side"] != "both" && node["direction"] !in listOf("forward", "backward")
        return SIDE_TAGS.firstNotNullOfOrNull(node::get)?.lowercase()?.takeIf { it in SIDES && !isAmbiguous }
    }

    private fun isWaitingAid(node: Node) = node.hasTag("highway", "cyclist_waiting_aid")

    /** Values relative to the ways the node is on: forward, backward, left, right, both and all. */
    private fun alongWays(node: Node, value: String, isSide: Boolean): Set<Direction> {
        val everywhere = value == "both" || value == "all"
        val backward = everywhere || value == (if (isSide) "left" else "backward") || node.hasKey("traffic_sign:backward")
        val forward = everywhere || value == (if (isSide) "right" else "forward") || node.hasKey("traffic_sign:forward")
        val turn = if (!isSide) 0 else if (isWaitingAid(node) && node["direction"] == "backward") 90 else -90
        return neighbours(node, node.parentWays.filter { isRelevant(node, it) }, forward, backward)
            .mapTo(LinkedHashSet()) { Direction((bearing(node, it) + turn).mod(360.0), isSide) }
    }

    /** What faces traffic going forward looks at the previous node, and the other way around. */
    private fun neighbours(node: Node, ways: List<Way>, forward: Boolean, backward: Boolean): Set<Node> {
        val result = LinkedHashSet<Node>()
        for (way in ways) {
            val nodes = way.nodes
            for (i in nodes.indices) {
                if (nodes[i] !== node) continue
                if (forward) nodes.getOrNull(i - 1)?.let(result::add)
                if (backward) nodes.getOrNull(i + 1)?.let(result::add)
            }
        }
        return result.filterTo(LinkedHashSet()) { it.isLatLonKnown }
    }

    /** osmShouldRenderDirection in iD's modules/osm/tags.ts: a road sign ignores the fence it is also on. */
    private fun isRelevant(node: Node, way: Way): Boolean = when {
        listOf("highway", "traffic_sign", "traffic_calming", "barrier").any(node::hasKey) ->
            way.hasKey("highway") || way.hasKey("railway")
        node.hasKey("railway") -> way.hasKey("railway")
        node.hasKey("waterway") -> way.hasKey("waterway")
        node.hasTag("cycleway", "asl") -> way.hasKey("highway")
        else -> true
    }

    /** Railway switch: the side is seen from the track that splits in two. */
    private fun turnout(node: Node, side: String): Set<Direction> {
        val turn = when (side) {
            "left" -> 90
            "right" -> -90
            else -> return emptySet()
        }
        val branches = neighbours(node, node.parentWays.filter { it.hasKey("railway") && !isArea(it) }, true, true).toList()
        if (branches.size != 3) return emptySet()
        val vectors = branches.associateWith {
            val d = it.eastNorth.subtract(node.eastNorth)
            val length = hypot(d.east(), d.north())
            if (length == 0.0) return emptySet()
            d.east() / length to d.north() / length
        }
        // The two tracks that go the same way add up; the third one is where the train comes from.
        val alignment = branches.associateWith { branch ->
            val others = vectors.filterKeys { it !== branch }.values
            hypot(others.sumOf { it.first }, others.sumOf { it.second })
        }
        val (stem, next) = branches.sortedByDescending(alignment::getValue)
        if (alignment.getValue(stem) < 2 * alignment.getValue(next)) return emptySet()
        return setOf(Direction((bearing(node, stem) + turn).mod(360.0), true))
    }

    private fun isArea(way: Way) = way.isClosed && way.hasTag("area", "yes")

    /** On the map, where up is north, as opposed to on the ground. */
    private fun bearing(from: Node, to: Node): Double {
        val d = to.eastNorth.subtract(from.eastNorth)
        return Math.toDegrees(atan2(d.east(), d.north()))
    }
}
