package org.openstreetmap.josm.plugins.idesque

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.openstreetmap.josm.command.Command
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.RelationMember
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.projection.ProjectionRegistry
import org.openstreetmap.josm.data.projection.Projections
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class MergePointsTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"))
        ds = DataSet()
    }

    /** With an [id], the node is already in OSM. */
    private fun node(x: Int, y: Int, vararg tags: Pair<String, String>, id: Long = 0): Node {
        val node = if (id == 0L) Node(LatLon(y * 0.001, x * 0.001)) else Node(id, 1).also { it.coor = LatLon(y * 0.001, x * 0.001) }
        tags.forEach { (k, v) -> node.put(k, v) }
        ds.addPrimitive(node)
        return node
    }
    private fun way(nodes: List<Node>, vararg tags: Pair<String, String>) = Way().also {
        it.nodes = nodes
        tags.forEach { (k, v) -> it.put(k, v) }
        ds.addPrimitive(it)
    }
    private fun square(vararg tags: Pair<String, String>, id: Long = 0): Way {
        val corners = listOf(0 to 0, 10 to 0, 10 to 10, 0 to 10)
            .mapIndexed { i, (x, y) -> node(x, y, id = if (id == 0L) 0 else id + i) }
        return way(corners + corners.first(), *tags)
    }
    private fun relation(type: String, vararg members: Pair<String, OsmPrimitive>) = Relation().also {
        it.put("type", type)
        it.members = members.map { (role, member) -> RelationMember(role, member) }
        ds.addPrimitive(it)
    }
    private fun pieces(vararg selected: OsmPrimitive) = MergePoints.pieces(selected.toList())
    private fun merge(vararg selected: OsmPrimitive, choices: Map<String, String> = emptyMap()): Command =
        MergePoints.merge(ds, assertNotNull(pieces(*selected)), choices).also { it.executeCommand() }

    @Test
    fun `new point gives its tags to the area and goes away`() {
        val area = square("barrier" to "wall")
        val point = node(5, 5, "landuse" to "cemetery", "name" to "Itaguá")
        val command = merge(point, area)
        assertEquals(mapOf("barrier" to "wall", "landuse" to "cemetery", "name" to "Itaguá"), area.keys.toMap())
        assertTrue(point.isDeleted)
        command.undoCommand()
        assertFalse(point.isDeleted)
        assertEquals("Itaguá", point["name"])
        assertEquals(mapOf("barrier" to "wall"), area.keys.toMap())
    }

    @Test
    fun `point already in OSM becomes a node of the area`() {
        val area = square(id = 100)
        val corner = area.getNode(0)
        val place = corner.coor
        val point = node(5, 5, "shop" to "bakery", id = 7)
        val command = merge(point, area)
        assertEquals("bakery", area["shop"])
        assertFalse(point.isDeleted || point.isTagged)
        assertTrue(corner.isDeleted)
        assertTrue(area.isClosed && area.nodesCount == 5)
        assertSame(point, area.getNode(0))
        assertTrue(point.coor.equalsEpsilon(place))
        command.undoCommand()
        assertSame(corner, area.getNode(0))
        assertEquals("bakery", point["shop"])
        assertTrue(point.coor.equalsEpsilon(LatLon(0.005, 0.005)))
    }

    @Test
    fun `new nodes are replaced first, and shared or tagged ones never`() {
        val (shared, gate, fresh) = listOf(node(0, 0, id = 1), node(5, 0, "barrier" to "gate", id = 2), node(9, 0))
        val line = way(listOf(shared, gate, fresh))
        way(listOf(shared, node(0, 9)))
        val (a, b) = node(3, 3, "name" to "x", id = 8) to node(4, 4, "ref" to "2", id = 9)
        merge(a, b, line)
        assertEquals(listOf(shared, gate, a), line.nodes)
        assertTrue(b.isDeleted && fresh.isDeleted)
    }

    @Test
    fun `different values are up to the user`() {
        val area = square("building" to "yes", "source" to "Bing")
        val point = node(5, 5, "building" to "church", "source" to "survey", "name" to "Matriz")
        val pieces = assertNotNull(pieces(area, point))
        assertEquals(mapOf("building" to listOf("yes", "church")), MergePoints.conflicts(pieces))
        merge(area, point, choices = mapOf("building" to "church"))
        assertEquals(mapOf("building" to "church", "source" to "Bing;survey", "name" to "Matriz"), area.keys.toMap())
    }

    @Test
    fun `blank choice removes the tag`() {
        val area = square("name" to "A")
        merge(area, node(5, 5, "name" to "B"), choices = mapOf("name" to " "))
        assertFalse(area.hasKey("name"))
    }

    @Test
    fun `area takes the place of the point in relations`() {
        val area = square("building" to "yes")
        val point = node(5, 5, "amenity" to "school")
        val site = relation("site", "entrance" to node(1, 1), "main" to point)
        merge(point, area)
        assertEquals(listOf("entrance", "main"), site.members.map { it.role })
        assertSame(area, site.getMember(1).member)
    }

    @Test
    fun `tags go to the multipolygon even when its outline is selected`() {
        val outline = square()
        val point = node(5, 5, "natural" to "water", "type" to "lake")
        val lake = relation("multipolygon", "outer" to outline, "label" to point)
        assertSame(lake, pieces(point, outline)?.target)
        merge(point, outline)
        assertEquals(mapOf("type" to "multipolygon", "natural" to "water"), lake.keys.toMap())
        assertEquals(listOf<OsmPrimitive>(outline), lake.memberPrimitivesList)
        assertFalse(outline.isTagged)
    }

    @Test
    fun `what does not fit is not accepted`() {
        val area = square()
        val point = node(5, 5, "shop" to "yes")
        assertNull(pieces(point))
        assertNull(pieces(area))
        assertNull(pieces(point, node(6, 6, "shop" to "yes")))
        assertNull(pieces(point, area, square()))
        assertNull(pieces(node(4, 4), area))
        assertNull(pieces(area, *area.nodes.toTypedArray()))
        val town = node(3, 3, "place" to "town")
        assertNull(pieces(town, relation("boundary", "outer" to area, "label" to town)))
        assertNull(pieces(town, area))
        assertNull(MergeAreas.pieces(listOf(point, square("building" to "yes"))))
    }
}
