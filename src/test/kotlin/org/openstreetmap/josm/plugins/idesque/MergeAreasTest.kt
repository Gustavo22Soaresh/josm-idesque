package org.openstreetmap.josm.plugins.idesque

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.OsmPrimitive
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.projection.ProjectionRegistry
import org.openstreetmap.josm.data.projection.Projections
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class MergeAreasTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"))
        ds = DataSet()
    }

    private fun way(vararg nodes: Node) = Way().also {
        it.nodes = nodes.toList()
        ds.addPrimitive(it)
    }
    private fun node(x: Int, y: Int) = Node(LatLon(y * 0.001, x * 0.001)).also(ds::addPrimitive)

    /** Square with its corner at ([at], [at]). */
    private fun square(at: Int, size: Int, vararg tags: Pair<String, String>): Way {
        val start = node(at, at)
        return way(start, node(at + size, at), node(at + size, at + size), node(at, at + size), start)
            .also { w -> tags.forEach { (k, v) -> w.put(k, v) } }
    }
    private fun merge(vararg selected: OsmPrimitive) =
        MergeAreas.merge(ds, assertNotNull(MergeAreas.pieces(selected.toList())))
    private fun done(vararg selected: OsmPrimitive): Relation =
        assertIs<MergeAreas.Done>(merge(*selected)).also { it.command.executeCommand() }.relation
    private fun roles(r: Relation) = r.members.associate { it.member to it.role }

    @Test
    fun `inner area becomes a hole and the tags move to the relation`() {
        val outer = square(0, 10, "building" to "yes", "area" to "yes", "name" to "Block")
        val inner = square(3, 2)
        val result = assertIs<MergeAreas.Done>(merge(inner, outer))
        result.command.executeCommand()
        assertEquals(mapOf<OsmPrimitive, String>(outer to "outer", inner to "inner"), roles(result.relation))
        assertEquals(mapOf("type" to "multipolygon", "building" to "yes", "name" to "Block"), result.relation.keys.toMap())
        assertFalse(outer.hasKeys())
        result.command.undoCommand()
        assertEquals("Block", outer["name"])
        assertTrue(ds.relations.none { !it.isDeleted })
    }

    @Test
    fun `lake in a wood keeps its tags and the island is outer again`() {
        val (wood, lake, island) = listOf(square(0, 20, "natural" to "wood"), square(3, 10, "natural" to "water"), square(5, 2))
        val relation = done(wood, lake, island)
        assertEquals(listOf("outer", "inner", "outer"), listOf(wood, lake, island).map { roles(relation)[it] })
        assertEquals("water", lake["natural"])
        assertEquals("wood", relation["natural"])
    }

    @Test
    fun `another hole joins the existing multipolygon`() {
        val outer = square(0, 20, "building" to "yes")
        val first = square(2, 2)
        val relation = done(outer, first)
        assertNull(MergeAreas.pieces(listOf(outer, first)))
        assertNull(MergeAreas.pieces(listOf(relation, first)))
        val second = square(10, 3)
        assertSame(relation, done(outer, second)) // the outline stands for the relation
        assertEquals(setOf<OsmPrimitive>(outer, first, second), relation.memberPrimitives.toSet())
        assertEquals("inner", roles(relation)[second])
    }

    @Test
    fun `two multipolygons become one`() {
        val a = done(square(0, 10, "building" to "yes"), square(3, 2))
        val b = done(square(30, 10, "building" to "yes"), square(33, 2))
        val kept = done(a, b)
        assertEquals(4, kept.membersCount)
        assertEquals(1, ds.relations.count { !it.isDeleted })
    }

    @Test
    fun `refuses what would be invalid`() {
        val base = square(0, 10, "building" to "yes")
        assertIs<MergeAreas.Refused>(merge(base, square(5, 10)))
        val (a, b) = base.getNode(1) to base.getNode(2)
        assertIs<MergeAreas.Refused>(merge(base, way(a, node(20, 0), node(20, 10), b, a)))
        assertIs<MergeAreas.Refused>(merge(base, square(50, 5, "building" to "house")))
    }

    @Test
    fun `open lines, roundabouts and tagged points are not accepted`() {
        val base = square(0, 10)
        assertNull(MergeAreas.pieces(listOf(base)))
        assertNull(MergeAreas.pieces(listOf(base, way(node(1, 1), node(2, 2)))))
        assertNull(MergeAreas.pieces(listOf(base, square(2, 2, "highway" to "residential"))))
        assertNull(MergeAreas.pieces(listOf(base, square(2, 2), node(3, 3).apply { put("shop", "yes") })))
        assertNotNull(MergeAreas.pieces(listOf(base, square(2, 2)) + base.nodes))
    }
}
