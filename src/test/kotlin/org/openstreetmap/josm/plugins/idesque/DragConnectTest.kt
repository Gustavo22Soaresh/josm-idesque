package org.openstreetmap.josm.plugins.idesque

import java.awt.geom.Point2D
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.projection.ProjectionRegistry
import org.openstreetmap.josm.data.projection.Projections
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class DragConnectTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"))
        ds = DataSet()
    }

    private fun node(x: Int, y: Int) = Node(LatLon(y * 0.001, x * 0.001)).also(ds::addPrimitive)
    private fun way(vararg nodes: Node) = Way().also {
        it.nodes = nodes.toList()
        ds.addPrimitive(it)
    }

    @Test
    fun `within its own line only accepts a neighbour or a distant node`() {
        val n = List(6) { node(it, 0) }
        way(*n.toTypedArray())
        assertEquals(listOf(false, true, false, true, true, true), n.map { DragConnect.canJoin(n[0], it) && it !== n[0] })
        assertFalse(DragConnect.canJoin(n[0], n[1], n[2]))
        assertTrue(DragConnect.canJoin(n[0], n[2], n[3]))
    }

    @Test
    fun `does not fold an area or collapse a way`() {
        val (a, b, c, d) = List(4) { node(it, it * it) }
        way(a, b, c, d, a)
        assertTrue(DragConnect.canJoin(a, b) && DragConnect.canJoin(a, d))
        assertFalse(DragConnect.canJoin(a, c))
        assertFalse(DragConnect.canJoin(a, b, c))
        val (e, f) = listOf(node(8, 8), node(9, 9))
        way(e, f)
        assertFalse(DragConnect.canJoin(e, f))
    }

    @Test
    fun `vertex does not join a shop but joins traffic signals`() {
        val end = node(0, 0)
        way(end, node(1, 0))
        val shop = node(5, 5).apply { put("shop", "bakery") }
        val signal = node(6, 5).apply { put("highway", "traffic_signals") }
        assertFalse(DragConnect.canJoin(end, shop))
        assertTrue(DragConnect.canJoin(end, signal))
        assertTrue(DragConnect.canJoin(shop, end))
    }

    @Test
    fun `joins the line and undoes everything at once`() {
        val (a, b, end) = listOf(node(0, 0), node(4, 0), node(2, 1))
        val street = way(a, b)
        val shared = way(b, a, node(0, 5))
        way(end, node(2, 5))
        val command = DragConnect.joinLine(ds, end, a, b, LatLon(0.0, 0.002))
        command.executeCommand()
        assertEquals(listOf(a, end, b), street.nodes)
        assertEquals(listOf(b, end, a), shared.nodes.take(3))
        assertEquals(0.0, end.lat(), 1e-9)
        command.undoCommand()
        assertEquals(listOf(a, b), street.nodes)
        assertEquals(0.001, end.lat(), 1e-9)
    }

    @Test
    fun `the ends of the segment do not count as line`() {
        val (p, q) = Point2D.Double(0.0, 0.0) to Point2D.Double(100.0, 0.0)
        assertEquals(0.25, DragConnect.along(p, q, Point2D.Double(25.0, 4.0)))
        assertNull(DragConnect.along(p, q, Point2D.Double(-3.0, 0.0)))
    }
}
