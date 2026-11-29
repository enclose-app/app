package io.app.enclose.ui

import io.app.enclose.data.CityCoverage
import io.app.enclose.data.CityOutline
import io.app.enclose.data.Territory
import io.app.enclose.data.Walk
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

/** ENC-PERF-001: the geometry is measured only when it can have changed. */
class ProfileStatsMemoTest {

    private var areaRuns = 0
    private var cityRuns = 0
    private val memo = ProfileStatsMemo(
        area = { areaRuns++; 1.0 },
        cities = { _, _ -> cityRuns++; emptyList<CityCoverage>() },
    )

    private fun claim(id: String, city: String = "Strovolos") = Territory(
        id = id,
        name = "Claim",
        ring = listOf(LatLng(35.12, 33.32), LatLng(35.12, 33.33), LatLng(35.13, 33.33)),
        polygons = Territory.polygonsFromRing(listOf(LatLng(35.12, 33.32), LatLng(35.12, 33.33), LatLng(35.13, 33.33))),
        areaSqMeters = 100.0,
        perimeterMeters = 0.0,
        claimedAtEpochMs = 0L,
        city = city,
    )

    private fun walk(id: String, meters: Double) = Walk(
        id = id,
        ring = emptyList(),
        areaSqMeters = 0.0,
        perimeterMeters = meters,
        distanceToStartMeters = 0.0,
        closedAtEpochMs = 0L,
        claimed = false,
    )

    private val outline = CityOutline(emptyList(), "relation/1")

    @Test
    fun `a new walk or profile change doesn't re-measure the claims`() {
        val claims = listOf(claim("a"))
        memo.stats(claims, listOf(walk("w1", 100.0)), emptyMap())

        val after = memo.stats(claims, listOf(walk("w1", 100.0), walk("w2", 50.0)), emptyMap())

        assertEquals(1, areaRuns)
        assertEquals(1, cityRuns)
        assertEquals(150.0, after.totalDistanceMeters, 0.0)
    }

    @Test
    fun `an equal list from a new query is not a change`() {
        memo.stats(listOf(claim("a")), emptyList(), emptyMap())
        memo.stats(listOf(claim("a")), emptyList(), emptyMap())

        assertEquals(1, areaRuns)
        assertEquals(1, cityRuns)
    }

    @Test
    fun `a new claim re-measures both`() {
        memo.stats(listOf(claim("a")), emptyList(), emptyMap())
        memo.stats(listOf(claim("a"), claim("b")), emptyList(), emptyMap())

        assertEquals(2, areaRuns)
        assertEquals(2, cityRuns)
    }

    @Test
    fun `a new outline re-measures the cities only`() {
        val claims = listOf(claim("a"))
        memo.stats(claims, emptyList(), emptyMap())
        memo.stats(claims, emptyList(), mapOf("Strovolos" to outline))

        assertEquals(1, areaRuns)
        assertEquals(2, cityRuns)
    }
}
