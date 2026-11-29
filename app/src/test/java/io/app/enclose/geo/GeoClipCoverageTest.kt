package io.app.enclose.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [GeoClip.coverageOf] when the overlap can't be measured (ENC-REL-001): it must
 * say so with null rather than report 0 m² covered, which the profile would
 * show as real claims making up 0% of the city.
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

    @Test
    fun `a claim inside the city is measured`() {
        val coverage = GeoClip.coverageOf(city, listOf(listOf(square(35.16, 33.34, 0.004))))

        assertNotNull(coverage)
        assertEquals(1.0, coverage!!.percent, 0.05)
    }

    private val claim = listOf(listOf(square(35.16, 33.34, 0.004)))

    @Test
    fun `an overlap that throws gives no figure, not zero`() {
        val coverage = GeoClip.coverageOf(city, claim) { _, _ -> throw IllegalStateException("topology") }

        assertNull(coverage)
    }

    @Test
    fun `an overlap that isn't a number gives no figure`() {
        assertNull(GeoClip.coverageOf(city, claim) { _, _ -> Double.NaN })
    }

    @Test
    fun `no claims at all is a true zero`() {
        assertEquals(0.0, GeoClip.coverageOf(city, emptyList())!!.coveredSqMeters, 0.0)
    }
}
