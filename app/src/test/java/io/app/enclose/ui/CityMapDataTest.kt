package io.app.enclose.ui

import io.app.enclose.data.CoverageBasis
import io.app.enclose.data.Territory
import io.app.enclose.geo.Geo
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun `without an outline the claims are drawn and nothing is marked missing`() {
        val data = CityMapData.of("Strovolos", listOf(square("Strovolos", 35.12, 33.32, 0.004)), outline = null)

        assertEquals(CoverageBasis.CLAIMS_BOX, data.coverage!!.basis)
        assertTrue(data.missing.isEmpty())
        assertEquals(1, data.claims.size)
    }

    @Test
    fun `with an outline the rest of the city is marked missing`() {
        val data = CityMapData.of("Strovolos", listOf(square("Strovolos", 35.12, 33.32, 0.004)), outline)

        assertEquals(CoverageBasis.CITY_OUTLINE, data.coverage!!.basis)
        val city = Geo.areaOfPolygons(outline)
        assertEquals(city * 0.99, Geo.areaOfPolygons(data.missing), city * 0.01)
    }

    @Test
    fun `still looking up shows only while there's no outline to show`() {
        val claims = listOf(square("Strovolos", 35.12, 33.32, 0.004))

        assertTrue(CityMapData.of("Strovolos", claims, null, lookingUp = true).lookingUp)
        assertFalse(CityMapData.of("Strovolos", claims, outline, lookingUp = true).lookingUp)
    }

    @Test
    fun `claims filed under another name for the city count as this city`() {
        val claims = listOf(square("Strovolos", 35.12, 33.32, 0.004), square("Στρόβολος", 35.11, 33.31, 0.004))

        val data = CityMapData.of("Strovolos", claims, outline)

        assertEquals(2, data.coverage!!.territoryCount)
        assertEquals("Strovolos", data.coverage!!.city)
    }
}
