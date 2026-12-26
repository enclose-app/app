package io.app.enclose.ui

import io.app.enclose.data.CoverageBasis
import io.app.enclose.data.Territory
import io.app.enclose.geo.Geo
import io.app.enclose.geo.GeoPolygon
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** What the city map draws (ENC-UX-001, ENC-COR-002). */
class CityMapDataTest {

    private fun square(city: String, lat: Double, lng: Double, size: Double): Territory {
        val ring = listOf(LatLng(lat, lng), LatLng(lat, lng + size), LatLng(lat + size, lng + size), LatLng(lat + size, lng))
        return Territory(
            id = "$city-$lat-$lng",
            name = "Claim",
            ring = ring,
            polygons = Territory.polygonsFromRing(ring),
            areaSqMeters = Geo.polygonAreaSqMeters(ring),
            perimeterMeters = 0.0,
            claimedAtEpochMs = 0L,
            city = city,
        )
    }

    private val outline = listOf(listOf(listOf(
        LatLng(35.10, 33.30), LatLng(35.10, 33.34), LatLng(35.14, 33.34), LatLng(35.14, 33.30),
    )))

    /** Strovolos's map when every claim there is is filed under it. */
    private fun of(claims: List<Territory>, outline: List<GeoPolygon>?, lookingUp: Boolean = false) =
        CityMapData.of("Strovolos", filed = claims, all = claims, outline = outline, lookingUp = lookingUp)

    @Test
    fun `without an outline the claims are drawn and nothing is marked missing`() {
        val data = of(listOf(square("Strovolos", 35.12, 33.32, 0.004)), outline = null)

        assertEquals(CoverageBasis.CLAIMS_BOX, data.coverage!!.basis)
        assertTrue(data.missing.isEmpty())
        assertEquals(1, data.claims.size)
    }

    @Test
    fun `with an outline the rest of the city is marked missing`() {
        val data = of(listOf(square("Strovolos", 35.12, 33.32, 0.004)), outline)

        assertEquals(CoverageBasis.CITY_OUTLINE, data.coverage!!.basis)
        val city = Geo.areaOfPolygons(outline)
        assertEquals(city * 0.99, Geo.areaOfPolygons(data.missing), city * 0.01)
    }

    @Test
    fun `still looking up shows only while there's no outline to show`() {
        val claims = listOf(square("Strovolos", 35.12, 33.32, 0.004))

        assertTrue(of(claims, null, lookingUp = true).lookingUp)
        assertFalse(of(claims, outline, lookingUp = true).lookingUp)
    }

    @Test
    fun `claims filed under another name for the city count as this city`() {
        val claims = listOf(square("Strovolos", 35.12, 33.32, 0.004), square("Στρόβολος", 35.11, 33.31, 0.004))

        val data = of(claims, outline)

        assertEquals(2, data.coverage!!.territoryCount)
        assertEquals("Strovolos", data.coverage!!.city)
    }

    @Test
    fun `ground under a claim filed in the next town is drawn, not marked missing`() {
        // The whole city lies inside one big loop whose centre is in Lakatameia.
        val own = square("Strovolos", 35.12, 33.32, 0.004)
        val neighbour = square("Lakatameia", 35.06, 33.26, 0.10)
        val elsewhere = square("Lemesos", 34.68, 33.04, 0.02)

        val data = CityMapData.of("Strovolos", listOf(own), listOf(own, neighbour, elsewhere), outline)

        assertTrue(data.missing.isEmpty())
        assertEquals(100.0, data.coverage!!.percent, 0.001)
        assertEquals(setOf(own.id, neighbour.id), data.claims.map { it.id }.toSet())
    }

    /**
     * The one promise the map makes. Loops are wobbly, cross themselves, overlap
     * and are filed under any town or none, and still no point inside one may be
     * shown as unclaimed — nor a point outside them all as taken.
     */
    @Test
    fun `no point under a claim is ever marked missing`() {
        val random = Random(7)
        val towns = listOf("Strovolos", "Lakatameia", "Nicosia", "")
        repeat(20) { round ->
            val all = List(12) { i ->
                val lat = 35.08 + random.nextDouble() * 0.08
                val lng = 33.28 + random.nextDouble() * 0.08
                val ring = wobblyLoop(random, lat, lng, turns = if (i % 3 == 0) 2 else 1)
                square(towns[random.nextInt(towns.size)], lat, lng, 0.001)
                    .copy(id = "$round-$i", ring = ring, polygons = Territory.polygonsFromRing(ring))
            }
            val data = CityMapData.of("Strovolos", all.filter { it.city == "Strovolos" }, all, outline)

            repeat(400) {
                val p = LatLng(35.10 + random.nextDouble() * 0.04, 33.30 + random.nextDouble() * 0.04)
                val claimed = all.any { Geo.polygonsContain(it.polygons, p) }
                val missing = Geo.polygonsContain(data.missing, p)
                if (claimed) assertFalse("round $round: $p is inside a claim and marked missing", missing)
                if (!missing) assertTrue("round $round: $p is outside every claim's reach", all.any { near(it, p) })
            }
        }
    }

    /** A loop round a point with a radius that jumps about, so it often crosses itself. */
    private fun wobblyLoop(random: Random, lat: Double, lng: Double, turns: Int): List<LatLng> =
        List(60) { i ->
            val angle = 2 * PI * turns * i / 60 + (random.nextDouble() - 0.5) * 0.4
            val radius = 0.006 + random.nextDouble() * 0.008
            LatLng(lat + sin(angle) * radius, lng + cos(angle) * radius)
        }

    private fun near(claim: Territory, p: LatLng): Boolean =
        p.lat in claim.ring.minOf { it.lat }..claim.ring.maxOf { it.lat } &&
            p.lng in claim.ring.minOf { it.lng }..claim.ring.maxOf { it.lng }
}
