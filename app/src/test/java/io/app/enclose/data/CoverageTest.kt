package io.app.enclose.data

import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-city coverage is the headline number on the profile screen, so what it
 * groups and what it divides by are pinned here — above all that a second city
 * can't drag the first one's percentage down.
 */
class CoverageTest {

    @Test
    fun `claims are grouped by city, biggest first`() {
        val coverage = Coverage.byCity(
            listOf(
                square(city = "Athens", at = ATHENS, sizeDeg = 0.004),
                square(city = "Athens", at = ATHENS.offset(0.02, 0.02), sizeDeg = 0.004),
                square(city = "Berlin", at = BERLIN, sizeDeg = 0.002),
            ),
        )

        assertEquals(listOf("Athens", "Berlin"), coverage.map { it.city })
        assertEquals(2, coverage[0].territoryCount)
        assertEquals(1, coverage[1].territoryCount)
    }

    @Test
    fun `a claim filling its own box reads as fully covered`() {
        // One square claim: its bounding box is the claim, so it's 100%.
        val coverage = Coverage.byCity(listOf(square("Athens", ATHENS, sizeDeg = 0.004)))

        assertEquals(1, coverage.size)
        assertEquals(100.0, coverage[0].percent, 0.5)
    }

    @Test
    fun `walking a second city does not dilute the first`() {
        val athensOnly = Coverage.byCity(listOf(square("Athens", ATHENS, 0.004)))
        val bothCities = Coverage.byCity(
            listOf(
                square("Athens", ATHENS, 0.004),
                square("Berlin", BERLIN, 0.004),
            ),
        )

        val athensAfter = bothCities.first { it.city == "Athens" }
        assertEquals(athensOnly[0].percent, athensAfter.percent, 0.001)
        assertTrue("A city measured on its own box stays meaningful", athensAfter.percent > 50.0)
    }

    @Test
    fun `sparse claims across a city cover little of it`() {
        // Two small claims at opposite corners of a wide box.
        val coverage = Coverage.byCity(
            listOf(
                square("Athens", ATHENS, sizeDeg = 0.001),
                square("Athens", ATHENS.offset(0.05, 0.05), sizeDeg = 0.001),
            ),
        )

        assertTrue("Expected sparse coverage, got ${coverage[0].percent}%", coverage[0].percent < 5.0)
    }

    @Test
    fun `unresolved claims group together and are reported as unknown`() {
        val coverage = Coverage.byCity(
            listOf(
                square(city = "", at = ATHENS, sizeDeg = 0.004),
                square(city = "  ", at = ATHENS.offset(0.01, 0.01), sizeDeg = 0.004),
            ),
        )

        assertEquals(1, coverage.size)
        assertTrue(coverage[0].isUnknown)
        assertEquals(2, coverage[0].territoryCount)
    }

    /**
     * Claims are layers. Two that share ground cover it once, so the figure is
     * their union — and a city can never read as more than fully covered.
     */
    @Test
    fun `overlapping claims count shared ground once`() {
        val a = square("Athens", ATHENS, sizeDeg = 0.004)
        val b = square("Athens", ATHENS.offset(0.0, 0.002), sizeDeg = 0.004)

        val coverage = Coverage.byCity(listOf(a, b)).single()

        // Half of b lies over a: the pair covers one and a half squares.
        assertEquals(a.areaSqMeters * 1.5, coverage.claimedAreaSqMeters, a.areaSqMeters * 0.01)
        assertEquals(100.0, coverage.percent, 0.5)
    }

    @Test
    fun `a claim walked twice covers no more than once`() {
        val first = square("Athens", ATHENS, sizeDeg = 0.004)
        val again = first.copy(id = "again")

        val coverage = Coverage.byCity(listOf(first, again)).single()

        assertEquals(first.areaSqMeters, coverage.claimedAreaSqMeters, first.areaSqMeters * 0.01)
        assertTrue("Never past full", coverage.percent <= 100.0)
    }

    @Test
    fun `no claims yields no cities`() {
        assertTrue(Coverage.byCity(emptyList()).isEmpty())
    }

    @Test
    fun `a degenerate claim reports zero rather than dividing by zero`() {
        val straightLine = territory(
            city = "Athens",
            ring = listOf(ATHENS, ATHENS.offset(0.0, 0.001), ATHENS.offset(0.0, 0.002)),
            areaSqMeters = 0.0,
        )

        assertEquals(0.0, Coverage.byCity(listOf(straightLine))[0].percent, 0.0)
    }

    // --- against the city's real outline -------------------------------------

    @Test
    fun `with an outline, a lone claim is a share of the city, not of itself`() {
        // A city ten times the claim's width: the claim is 1% of it.
        val city = squareOutline(ATHENS.offset(-0.018, -0.018), sizeDeg = 0.04)
        val claim = square("Athens", ATHENS, sizeDeg = 0.004)

        val coverage = Coverage.byCity(listOf(claim), mapOf("Athens" to city)).single()

        assertEquals(CoverageBasis.CITY_OUTLINE, coverage.basis)
        assertEquals(1.0, coverage.percent, 0.05)
        assertEquals(coverage.boundingAreaSqMeters * 0.99, coverage.remainingSqMeters, coverage.boundingAreaSqMeters * 0.001)
    }

    @Test
    fun `only the part of a claim inside the city counts towards it`() {
        // Half the claim hangs over the city's eastern edge.
        val city = squareOutline(ATHENS, sizeDeg = 0.004)
        val claim = square("Athens", ATHENS.offset(0.0, 0.002), sizeDeg = 0.004)

        val coverage = Coverage.byCity(listOf(claim), mapOf("Athens" to city)).single()

        assertEquals(50.0, coverage.percent, 0.5)
        assertEquals(claim.areaSqMeters, coverage.claimedAreaSqMeters, claim.areaSqMeters * 0.01)
        assertEquals(claim.areaSqMeters * 0.5, coverage.claimedInsideSqMeters, claim.areaSqMeters * 0.01)
    }

    @Test
    fun `a claim filed under the next town counts for the ground it covers here`() {
        // The city's western half is claimed under its own name, the eastern half
        // by a bigger loop whose centre, and so whose name, is Piraeus.
        val city = squareOutline(ATHENS, sizeDeg = 0.004)
        val own = square("Athens", ATHENS.offset(-0.001, -0.004), sizeDeg = 0.006)
        val neighbour = square("Piraeus", ATHENS.offset(-0.01, 0.002), sizeDeg = 0.02)

        val coverage = Coverage.byCity(listOf(own, neighbour), mapOf("Athens" to city))

        val athens = coverage.first { it.city == "Athens" }
        assertEquals(100.0, athens.percent, 0.01)
        assertEquals(2, athens.territoryCount)
        // Still filed where it was: Piraeus keeps its row and its claim.
        assertEquals(1, coverage.first { it.city == "Piraeus" }.territoryCount)
    }

    @Test
    fun `a claim not placed yet counts for the city it is in`() {
        val city = squareOutline(ATHENS, sizeDeg = 0.004)
        val placed = square("Athens", ATHENS, sizeDeg = 0.002)
        val unplaced = square("", ATHENS.offset(0.002, 0.002), sizeDeg = 0.002)

        val coverage = Coverage.byCity(listOf(placed, unplaced), mapOf("Athens" to city))

        assertEquals(50.0, coverage.first { it.city == "Athens" }.percent, 0.01)
        assertEquals(1, coverage.first { it.isUnknown }.territoryCount)
    }

    @Test
    fun `a claim filed under a city stays in it even outside the outline`() {
        val city = squareOutline(ATHENS, sizeDeg = 0.004)
        val outside = square("Athens", ATHENS.offset(0.02, 0.02), sizeDeg = 0.004)

        val athens = Coverage.byCity(listOf(outside), mapOf("Athens" to city)).single()

        assertEquals(1, athens.territoryCount)
        assertEquals(0.0, athens.percent, 0.0)
    }

    @Test
    fun `a city without an outline keeps the box estimate and says so`() {
        val coverage = Coverage.byCity(
            listOf(square("Athens", ATHENS, 0.004), square("Berlin", BERLIN, 0.004)),
            mapOf("Berlin" to squareOutline(BERLIN, sizeDeg = 0.04)),
        )

        assertEquals(CoverageBasis.CLAIMS_BOX, coverage.first { it.city == "Athens" }.basis)
        assertEquals(100.0, coverage.first { it.city == "Athens" }.percent, 0.5)
        assertEquals(CoverageBasis.CITY_OUTLINE, coverage.first { it.city == "Berlin" }.basis)
    }

    @Test
    fun `an outline that can't be measured falls back to the estimate, not zero`() {
        // A flat outline has no area to divide by, so GeoClip gives no figure.
        val flat = listOf(listOf(listOf(ATHENS, ATHENS.offset(0.0, 0.01), ATHENS.offset(0.0, 0.02))))

        val coverage = Coverage.byCity(listOf(square("Athens", ATHENS, 0.004)), mapOf("Athens" to flat)).single()

        assertEquals(CoverageBasis.CLAIMS_BOX, coverage.basis)
        assertEquals(100.0, coverage.percent, 0.5)
    }

    @Test
    fun `the box estimate never headlines`() {
        // ENC-COR-003: a lone claim's box estimate is 100%, the figure that made
        // the old headline meaningless.
        val estimate = Coverage.byCity(listOf(square("Athens", ATHENS, 0.004))).single()

        assertEquals(100.0, estimate.percent, 0.5)
        assertNull(estimate.headlinePercent)
    }

    @Test
    fun `a share of the real city headlines`() {
        val city = squareOutline(ATHENS.offset(-0.018, -0.018), sizeDeg = 0.04)

        val measured = Coverage.byCity(listOf(square("Athens", ATHENS, 0.004)), mapOf("Athens" to city)).single()

        assertEquals(1.0, measured.headlinePercent!!, 0.05)
    }

    @Test
    fun `one place under two names is one city`() {
        // ENC-COR-002: claims tagged while the phone was in Greek, then in English.
        val city = squareOutline(ATHENS.offset(-0.018, -0.018), sizeDeg = 0.04)
        val english = listOf(square("Athens", ATHENS, 0.004), square("Athens", ATHENS.offset(0.01, 0.0), 0.004))
        val greek = square("Αθήνα", ATHENS.offset(0.0, 0.01), 0.004)

        val coverage = Coverage.byCity(
            english + greek,
            outlines = mapOf("Athens" to city, "Αθήνα" to city),
            placeIds = mapOf("Athens" to "relation/1", "Αθήνα" to "relation/1"),
        )

        val athens = coverage.single()
        assertEquals("Athens", athens.city)
        assertEquals(listOf("Athens", "Αθήνα"), athens.names)
        assertEquals(3, athens.territoryCount)
        assertEquals(3.0, athens.percent, 0.1)
    }

    @Test
    fun `different places stay apart, and names without a place aren't merged`() {
        val coverage = Coverage.byCity(
            listOf(square("Athens", ATHENS, 0.004), square("Αθήνα", ATHENS, 0.004), square("Berlin", BERLIN, 0.004)),
            placeIds = mapOf("Athens" to "relation/1", "Berlin" to "relation/2"),
        )

        assertEquals(3, coverage.size)
        assertTrue(coverage.all { it.names == listOf(it.city) })
    }

    @Test
    fun `what is left of a city is its outline less the claims`() {
        val city = squareOutline(ATHENS, sizeDeg = 0.004)
        val claim = square("Athens", ATHENS, sizeDeg = 0.002)

        val shapes = io.app.enclose.geo.GeoClip.claims(Coverage.shapesOf(listOf(claim)))
        val left = io.app.enclose.geo.GeoClip.within(city, shapes)!!.missing()

        val cityArea = io.app.enclose.geo.Geo.areaOfPolygons(city)
        assertEquals(cityArea * 0.75, io.app.enclose.geo.Geo.areaOfPolygons(left), cityArea * 0.01)
    }

    @Test
    fun `the country is the one most claims were placed in`() {
        val claims = listOf(
            square("Athens", ATHENS, 0.001).copy(country = "Greece"),
            square("Athens", ATHENS.offset(0.01, 0.0), 0.001).copy(country = "Greece"),
            square("Athens", ATHENS.offset(0.02, 0.0), 0.001).copy(country = ""),
        )

        assertEquals("Greece", Coverage.countryOf(claims))
    }

    // --- helpers -------------------------------------------------------------

    private fun squareOutline(at: LatLng, sizeDeg: Double) = listOf(
        listOf(
            listOf(
                at,
                LatLng(at.lat, at.lng + sizeDeg),
                LatLng(at.lat + sizeDeg, at.lng + sizeDeg),
                LatLng(at.lat + sizeDeg, at.lng),
            ),
        ),
    )

    private fun LatLng.offset(dLat: Double, dLng: Double) = LatLng(lat + dLat, lng + dLng)

    /** A square claim whose stored area matches its ring, as a real claim's does. */
    private fun square(city: String, at: LatLng, sizeDeg: Double): Territory {
        val ring = listOf(
            at,
            LatLng(at.lat, at.lng + sizeDeg),
            LatLng(at.lat + sizeDeg, at.lng + sizeDeg),
            LatLng(at.lat + sizeDeg, at.lng),
        )
        return territory(city, ring, io.app.enclose.geo.Geo.polygonAreaSqMeters(ring))
    }

    private fun territory(city: String, ring: List<LatLng>, areaSqMeters: Double) = Territory(
        id = "$city-${ring.first().lat}-${ring.first().lng}",
        name = "Claim",
        ring = ring,
        polygons = Territory.polygonsFromRing(ring),
        areaSqMeters = areaSqMeters,
        perimeterMeters = 0.0,
        claimedAtEpochMs = 0L,
        city = city,
    )

    private companion object {
        val ATHENS = LatLng(37.9838, 23.7275)
        val BERLIN = LatLng(52.5200, 13.4050)
    }
}
