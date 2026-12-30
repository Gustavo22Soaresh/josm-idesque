package org.openstreetmap.josm.plugins.idesque

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class AddPointTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ds = DataSet()
    }

    private fun node(x: Int, y: Int) = Node(LatLon(y * 0.001, x * 0.001)).also(ds::addPrimitive)
    private fun way(vararg nodes: Node) = Way().also {
        it.nodes = nodes.toList()
        ds.addPrimitive(it)
    }

    @Test
    fun `goes into the clicked segment and can be undone`() {
        val (a, b, c) = listOf(node(0, 0), node(2, 0), node(4, 0))
        val street = way(a, b, c)
        val command = AddPointOnDoubleClick.insertPoint(ds, b, c, LatLon(0.0, 0.003))
        command.executeCommand()
        assertEquals(4, street.nodesCount)
        assertEquals(listOf(a, b, c), street.nodes - street.getNode(2))
        assertEquals(0.003, street.getNode(2).lon())
        command.undoCommand()
        assertEquals(listOf(a, b, c), street.nodes)
        assertEquals(3, ds.nodes.size)
    }

    @Test
    fun `shared wall gets the same point in both areas`() {
        val (a, b) = listOf(node(1, 0), node(1, 1))
        val left = way(a, b, node(0, 1), node(0, 0), a)
        val right = way(b, a, node(2, 0), node(2, 1), b)
        val corner = way(a, node(1, -5))
        AddPointOnDoubleClick.insertPoint(ds, a, b, LatLon(0.0005, 0.001)).executeCommand()
        assertEquals(left.getNode(1), right.getNode(1))
        assertEquals(listOf(6, 6, 2), listOf(left, right, corner).map { it.nodesCount })
    }

    @Test
    fun `works on the segment that closes the area`() {
        val (a, b, c) = listOf(node(0, 0), node(0, 1), node(1, 1))
        val area = way(a, b, c, a)
        AddPointOnDoubleClick.insertPoint(ds, c, a, LatLon(0.0005, 0.0005)).executeCommand()
        assertEquals(listOf(a, b, c), area.nodes.take(3))
        assertEquals(a, area.lastNode())
        assertEquals(5, area.nodesCount)
    }
}
