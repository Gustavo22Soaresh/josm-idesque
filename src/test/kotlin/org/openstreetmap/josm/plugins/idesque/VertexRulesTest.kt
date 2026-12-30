package org.openstreetmap.josm.plugins.idesque

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Relation
import org.openstreetmap.josm.data.osm.RelationMember
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class VertexRulesTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ds = DataSet()
    }

    private fun node(x: Int, y: Int) = Node(LatLon(y * 0.001, x * 0.001)).also(ds::addPrimitive)

    private fun way(vararg nodes: Node, tag: Pair<String, String>? = null) = Way().also {
        it.nodes = nodes.toList()
        tag?.let { (k, v) -> it.put(k, v) }
        ds.addPrimitive(it)
    }

    private fun square(x: Int, tag: Pair<String, String> = "building" to "yes"): Way {
        val n = listOf(node(x, 0), node(x, 1), node(x + 1, 1), node(x + 1, 0))
        return way(*n.toTypedArray(), n[0], tag = tag)
    }

    @Test
    fun `nothing active shows nothing`() {
        square(0)
        assertTrue(VertexRules.of(emptyList()).isEmpty())
    }

    @Test
    fun `active building shows only its own vertices`() {
        val a = square(0)
        square(5)
        assertEquals(a.nodes.toSet(), VertexRules.of(listOf(a)))
    }

    @Test
    fun `active node shows its neighbours on the same way`() {
        val a = square(0)
        assertEquals(a.nodes.toSet(), VertexRules.of(listOf(a.firstNode())))
    }

    @Test
    fun `tagged or selected node is left to the style`() {
        val a = square(0)
        a.getNode(1).put("entrance", "yes")
        ds.setSelected(a.getNode(2))
        assertEquals(setOf(a.getNode(0), a.getNode(3)), VertexRules.of(listOf(a)))
    }

    @Test
    fun `on a street only ends and connections are permanent`() {
        val n = (0..4).map { node(it, 0) }
        val street = way(*n.toTypedArray(), tag = "highway" to "residential")
        way(n[2], node(2, 5), tag = "highway" to "service")
        assertEquals(listOf(true, false, true, false, true), n.map(VertexRules::isShownByStyle))
        assertEquals(setOf(n[1], n[3]), VertexRules.of(listOf(street)))
    }

    @Test
    fun `shared wall between buildings is not a connection`() {
        val a = square(0)
        way(a.getNode(2), a.getNode(3), node(7, 7), a.getNode(2), tag = "building" to "yes")
        assertTrue(a.nodes.none(VertexRules::isShownByStyle))
        assertTrue(VertexRules.isShared(a.getNode(2)))
        assertFalse(VertexRules.isShared(a.getNode(0)))
    }

    @Test
    fun `roundabout shows only where another street joins`() {
        val r = square(0, "highway" to "residential")
        way(r.getNode(1), node(9, 9), tag = "highway" to "residential")
        assertEquals(setOf(r.getNode(1)), r.nodes.filter(VertexRules::isShownByStyle).toSet())
    }

    @Test
    fun `multipolygon shows the vertices of its open outlines`() {
        val n = listOf(node(0, 0), node(0, 1), node(1, 1), node(1, 0))
        val w1 = way(n[0], n[1], n[2])
        val w2 = way(n[2], n[3], n[0])
        val relation = Relation().apply {
            put("type", "multipolygon")
            put("building", "yes")
            addMember(RelationMember("outer", w1))
            addMember(RelationMember("outer", w2))
        }
        ds.addPrimitive(relation)
        assertEquals(n.toSet(), VertexRules.of(listOf(relation)))
        assertEquals(setOf(n[0], n[1], n[2]), VertexRules.of(listOf(w1)))
    }
}
