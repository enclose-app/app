package io.app.enclose.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory

/**
 * What claims take of a city ([GeoClip.within]). When the overlap can't be
 * measured (ENC-REL-001) it must say so with null rather than report 0 m²
 * covered, which the profile would show as real claims making up 0% of the city.
 */
class GeoClipCoverageTest {

    private fun square(lat: Double, lng: Double, size: Double): GeoPolygon = listOf(
        listOf(
            LatLng(lat, lng),
            LatLng(lat, lng + size),
            LatLng(lat + size, lng + size),
            LatLng(lat + size, lng),
        ),
    )

    private val city = listOf(square(35.15, 33.33, 0.04))

    private fun coverageOf(area: List<GeoPolygon>, shapes: List<List<GeoPolygon>>): AreaCoverage? =
        GeoClip.within(area, GeoClip.claims(shapes))?.coverage

    private fun reaching(area: List<GeoPolygon>, shapes: List<List<GeoPolygon>>): List<Int>? =
        GeoClip.within(area, GeoClip.claims(shapes))?.reaching

    /** A shape whose area is NaN. */
    private val notANumber = GeometryFactory().createPolygon(
        arrayOf(Coordinate(0.0, 0.0), Coordinate(1.0, Double.NaN), Coordinate(1.0, 1.0), Coordinate(0.0, 0.0)),
    )

    @Test
    fun `a claim inside the city is measured`() {
        val coverage = coverageOf(city, listOf(listOf(square(35.16, 33.34, 0.004))))

        assertNotNull(coverage)
        assertEquals(1.0, coverage!!.percent, 0.05)
    }

    private val claim = listOf(listOf(square(35.16, 33.34, 0.004)))

    @Test
    fun `an overlap that throws gives no figure, not zero`() {
        val within = GeoClip.within(city, GeoClip.claims(claim)) { _, _ -> throw IllegalStateException("topology") }

        assertNull(within)
    }

    @Test
    fun `an overlap that isn't a number gives no figure`() {
        assertNull(GeoClip.within(city, GeoClip.claims(claim)) { _, _ -> notANumber })
    }

    @Test
    fun `no claims at all is a true zero`() {
        assertEquals(0.0, coverageOf(city, emptyList())!!.coveredSqMeters, 0.0)
    }

    /** Two equal lobes, wound opposite ways: `buffer(0)` alone keeps only one. */
    private val figureOfEight = listOf(listOf(listOf(
        LatLng(35.16, 33.34), LatLng(35.18, 33.36), LatLng(35.18, 33.34), LatLng(35.16, 33.36),
    )))

    @Test
    fun `both lobes of a loop that crosses itself are covered`() {
        // Each lobe is a triangle of 1/16 of the city.
        assertEquals(12.5, coverageOf(city, listOf(figureOfEight))!!.percent, 0.01)

        val left = GeoClip.within(city, GeoClip.claims(listOf(figureOfEight)))!!.missing()
        assertEquals(Geo.areaOfPolygons(city) * 0.875, Geo.areaOfPolygons(left), Geo.areaOfPolygons(city) * 0.001)
    }

    @Test
    fun `a claim reaches a city when it covers ground there, not when it touches it`() {
        val inside = listOf(square(35.16, 33.34, 0.004))
        val across = listOf(square(35.13, 33.31, 0.03))
        val sharingAnEdge = listOf(square(35.15, 33.29, 0.04))
        val elsewhere = listOf(square(34.68, 33.04, 0.02))

        assertEquals(listOf(0, 1), reaching(city, listOf(inside, across, sharingAnEdge, elsewhere)))
    }

    @Test
    fun `a claim with nothing to measure reaches nowhere`() {
        assertEquals(emptyList<Int>(), reaching(city, listOf(emptyList(), listOf(listOf(emptyList())))))
        assertNull(reaching(emptyList(), claim))
    }
}
