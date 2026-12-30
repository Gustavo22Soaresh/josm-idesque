package org.openstreetmap.josm.plugins.idesque

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.openstreetmap.josm.data.coor.LatLon
import org.openstreetmap.josm.data.osm.DataSet
import org.openstreetmap.josm.data.osm.Node
import org.openstreetmap.josm.data.osm.Way
import org.openstreetmap.josm.data.projection.ProjectionRegistry
import org.openstreetmap.josm.data.projection.Projections
import org.openstreetmap.josm.spi.preferences.Config
import org.openstreetmap.josm.spi.preferences.MemoryPreferences

class DirectionsTest {
    private lateinit var ds: DataSet

    @BeforeTest
    fun setUp() {
        Config.setPreferencesInstance(MemoryPreferences())
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"))
        ds = DataSet()
    }

    private fun node(x: Int, y: Int, vararg tags: Pair<String, String>) = Node(LatLon(y * 0.001, x * 0.001)).also {
        tags.forEach { (k, v) -> it.put(k, v) }
        ds.addPrimitive(it)
    }
    private fun way(key: String, vararg nodes: Node) = Way().also {
        it.nodes = nodes.toList()
        it.put(key, "yes")
        ds.addPrimitive(it)
    }
    private fun angles(node: Node) = Directions.of(node).map { Math.round(it.angle).toInt() }

    @Test
    fun `numbers and cardinal points`() {
        assertEquals(listOf(90), angles(node(0, 0, "direction" to "90")))
        assertEquals(listOf(315), angles(node(0, 0, "direction" to "NW")))
        assertEquals(listOf(270, 0), angles(node(0, 0, "direction" to "270; N")))
        assertEquals(listOf(350), angles(node(0, 0, "direction" to "-10")))
        for (value in listOf("", "forward", "90-180", "NaN", "clockwise")) {
            assertTrue(angles(node(0, 0, "highway" to "stop", "direction" to value)).isEmpty(), value)
        }
    }

    @Test
    fun `specific tag wins over the plain one`() {
        assertEquals(listOf(180), angles(node(0, 0, "camera:direction" to "180", "direction" to "10")))
    }

    @Test
    fun `sign facing forward traffic looks back along the road`() {
        val sign = node(1, 0, "highway" to "stop", "direction" to "forward")
        way("highway", node(0, 0), sign, node(2, 0))
        way("barrier", node(1, 5), sign, node(1, -5))
        assertEquals(listOf(270), angles(sign))
        sign.put("direction", "backward")
        assertEquals(listOf(90), angles(sign))
        sign.put("direction", "both")
        assertEquals(setOf(90, 270), angles(sign).toSet())
    }

    @Test
    fun `all way stop looks at every road`() {
        val center = node(1, 1, "highway" to "stop", "stop" to "all")
        way("highway", node(0, 1), center, node(2, 1))
        assertTrue(angles(center).isEmpty())
        way("highway", center, node(1, 0))
        assertEquals(setOf(90, 180, 270), angles(center).toSet())
    }

    @Test
    fun `side is relative to the way`() {
        val stop = node(1, 0, "highway" to "bus_stop", "side" to "right")
        way("highway", node(0, 0), stop, node(2, 0))
        assertEquals(listOf(Directions.Direction(180.0, true)), Directions.of(stop).toList())
        stop.put("side", "left")
        assertEquals(listOf(Directions.Direction(0.0, true)), Directions.of(stop).toList())
    }

    @Test
    fun `railway switch shows the side of the turnout`() {
        val switch = node(0, 0, "railway" to "switch", "railway:turnout_side" to "right")
        way("railway", node(-5, 0), switch, node(5, 0))
        way("railway", switch, node(5, -1))
        assertEquals(listOf(Directions.Direction(180.0, true)), Directions.of(switch).toList())
    }

    @Test
    fun `cone points to where the object faces`() {
        val east = ViewCone.shape(100.0, 100.0, Directions.Direction(90.0)).bounds2D
        assertTrue(east.minX > 101 && east.maxX < 125, "$east")
        assertEquals(100.0, east.centerY, 0.1)
        val north = ViewCone.shape(100.0, 100.0, Directions.Direction(0.0)).bounds2D
        assertTrue(north.maxY < 99, "$north")
    }
}
