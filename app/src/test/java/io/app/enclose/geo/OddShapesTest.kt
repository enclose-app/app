package io.app.enclose.geo

import io.app.enclose.data.Footprint
import io.app.enclose.data.SyncStatus
import io.app.enclose.data.Territory
import io.app.enclose.data.TerritoryHit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rings as GPS and hand-edited files make them: tangled, flat, doubled up, or barely there. */
class OddShapesTest {

    private fun ring(random: Random): List<LatLng> {
        val lat = 35.0 + random.nextDouble(-0.01, 0.01)
        val lng = 33.0 + random.nextDouble(-0.01, 0.01)
        fun near(d: Double) = LatLng(lat + random.nextDouble(-d, d), lng + random.nextDouble(-d, d))
        return when (random.nextInt(7)) {
            0 -> List(random.nextInt(0, 4)) { near(0.005) }                       // too few points, or just enough
            1 -> List(30) { near(0.005) }                                         // a hopeless tangle
            2 -> List(20) { LatLng(lat, lng + it * 1e-4) }                        // a straight line
            3 -> List(10) { LatLng(lat, lng) }                                    // one spot
            4 -> List(8) { near(0.004) }.flatMap { listOf(it, it) }               // every point twice
            5 -> listOf(near(0.004), near(0.004), near(0.004), near(0.004)).let { it + it.first() } // closed twice
            else -> Geo.circlePolygon(LatLng(lat, lng), random.nextDouble(1.0, 900.0), segments = 24)
        }
    }

    private fun claim(id: Int, ring: List<LatLng>) = Territory(
        id = "$id", name = "$id", ring = ring, polygons = Territory.polygonsFromRing(ring),
        areaSqMeters = Geo.polygonAreaSqMeters(ring), perimeterMeters = 0.0, claimedAtEpochMs = id.toLong(),
        colorHex = "#112233", syncStatus = SyncStatus.PENDING,
    )

    @Test
    fun `shared ground is counted once, never negative, and in any order`() {
        for (seed in 1..600) {
            val random = Random(seed)
            val claims = List(random.nextInt(1, 7)) { claim(it, ring(random)) }
            val total = Footprint.areaSqMeters(claims)
            val sum = claims.sumOf { it.areaSqMeters }
            assertTrue("seed $seed: $total", total.isFinite())
            assertTrue("seed $seed: $total is under the biggest claim", total >= claims.maxOf { it.areaSqMeters } - 1e-6)
            assertTrue("seed $seed: $total is over the sum $sum", total <= sum + 1e-6)
            assertEquals("seed $seed: order", total, Footprint.areaSqMeters(claims.shuffled(random)), sum * 1e-6 + 1e-6)
        }
    }

    @Test
    fun `measuring, thinning, encoding and hit-testing cope with any ring`() {
        for (seed in 1..3_000) {
            val random = Random(seed)
            val ring = ring(random)
            val what = "seed $seed"
            assertTrue(what, Geo.polygonAreaSqMeters(ring).let { it.isFinite() && it >= 0.0 })
            assertTrue(what, PathSpikes.remove(ring).let { ring.containsAll(it) && (ring.isEmpty() || it.isNotEmpty()) })
            val thinned = RouteSimplify.simplify(ring, 5.0)
            assertTrue(what, ring.containsAll(thinned))
            if (ring.isNotEmpty()) {
                assertEquals(what, ring.first(), thinned.first())
                assertEquals(what, ring.last(), thinned.last())
            }
            val back = Polyline.decode(Polyline.encode(ring, 1e6), 1e6)
            assertEquals(what, ring.size, back.size)
            ring.zip(back).forEach { (a, b) -> assertTrue(what, Geo.distanceMeters(a, b) < 0.2) }
            TerritoryHit.at(LatLng(35.0, 33.0), listOf(claim(1, ring)))
            GeoClip.isSimpleRing(ring)
        }
    }

    @Test
    fun `any text decodes to a line without crashing`() {
        val random = Random(5)
        repeat(50_000) {
            Polyline.decode(String(CharArray(random.nextInt(30)) { random.nextInt(0, 200).toChar() }), 1e5)
        }
    }

    @Test
    fun `claims at the poles and across the date line are still measured`() {
        for (center in listOf(LatLng(89.99, 0.0), LatLng(-89.99, 10.0), LatLng(0.0, 179.999), LatLng(0.0, 0.0))) {
            val ring = Geo.circlePolygon(center, 200.0)
            val area = Footprint.areaSqMeters(listOf(claim(1, ring), claim(2, ring)))
            assertTrue("$center: $area", area.isFinite() && area >= 0.0)
        }
    }
}
