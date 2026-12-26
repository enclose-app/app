package io.app.enclose.data

import io.app.enclose.export.Json
import io.app.enclose.export.asObject
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The outline coverage is measured against comes from a Nominatim answer, so
 * how it is read — and which of several same-named places is taken — is
 * pinned here.
 */
class CityBoundaryTest {

    @Test
    fun `a polygon is read as lat-lng with the closing point dropped`() {
        val outline = CityBoundary.parseGeometry(
            Json.parse("""{"type":"Polygon","coordinates":[[[23.0,37.0],[23.1,37.0],[23.1,37.1],[23.0,37.0]]]}""").asObject(),
        )

        assertNotNull(outline)
        assertEquals(listOf(LatLng(37.0, 23.0), LatLng(37.0, 23.1), LatLng(37.1, 23.1)), outline!![0][0])
    }

    @Test
    fun `a multipolygon keeps every part and its holes`() {
        val outline = CityBoundary.parseGeometry(
            Json.parse(
                """{"type":"MultiPolygon","coordinates":[
                  [[[0,0],[10,0],[10,10],[0,10],[0,0]],[[2,2],[3,2],[3,3],[2,2]]],
                  [[[20,20],[21,20],[21,21],[20,20]]]
                ]}""",
            ).asObject(),
        )!!

        assertEquals(2, outline.size)
        assertEquals(2, outline[0].size)
    }

    @Test
    fun `a point has no outline`() {
        assertNull(CityBoundary.parseGeometry(mapOf("type" to "Point", "coordinates" to listOf(23.0, 37.0))))
    }

    @Test
    fun `search takes the same-named place that holds the claims`() {
        val response = """[
          {"name":"Springfield","geojson":{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,1],[0,0]]]}},
          {"name":"Springfield","geojson":{"type":"Polygon","coordinates":[[[10,10],[11,10],[11,11],[10,11],[10,10]]]}}
        ]"""

        val picked = CityBoundary.pickFromSearch(response, listOf(LatLng(10.5, 10.5)))

        assertEquals(10.0, picked!![0][0][0].lat, 0.0)
    }

    @Test
    fun `search that holds none of the claims gives nothing`() {
        val response = """[{"geojson":{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,0]]]}}]"""

        assertNull(CityBoundary.pickFromSearch(response, listOf(LatLng(50.0, 50.0))))
    }

    @Test
    fun `garbage is no outline, not a crash`() {
        assertNull(CityBoundary.pickFromSearch("<html>busy</html>", emptyList()))
        assertNull(CityBoundary.fromReverse("{\"error\":\"Unable to geocode\"}", expectedName = "Strovolos"))
    }

    @Test
    fun `an outline survives the cache round trip`() {
        val outline = listOf(listOf(listOf(LatLng(37.0, 23.0), LatLng(37.0, 23.1), LatLng(37.1, 23.1))))

        val text = Json.write(CityBoundary.toGeoJson(outline))
        @Suppress("UNCHECKED_CAST")
        val back = CityBoundary.parseGeometry(Json.parse(text) as Map<String, Any?>)

        assertEquals(outline, back)
    }

    // --- reverse answers must name the city (ENC-COR-001) ----------------------

    private fun reverse(name: String, display: String = "$name, Nicosia District, Cyprus") =
        """{"name":"$name","display_name":"$display","geojson":{"type":"Polygon",""" +
            """"coordinates":[[[33.30,35.10],[33.36,35.10],[33.36,35.15],[33.30,35.10]]]}}"""

    @Test
    fun `a reverse answer for the labelled city is taken`() {
        assertNotNull(CityBoundary.fromReverse(reverse("Strovolos Municipality"), expectedName = "Strovolos"))
    }

    @Test
    fun `a reverse answer for a neighbouring town is refused`() {
        // Claims labelled "Nicosia" that lie in Strovolos: the old code drew
        // Strovolos under Nicosia's name and measured against it.
        assertNull(CityBoundary.fromReverse(reverse("Strovolos Municipality"), expectedName = "Nicosia"))
    }

    @Test
    fun `the display name's first part counts when name is missing`() {
        val text = reverse("", display = "Λευκωσία, Cyprus")

        assertNotNull(CityBoundary.fromReverse(text, expectedName = "Λευκωσία"))
    }

    @Test
    fun `names match across case, accents and extra words`() {
        assertTrue(CityBoundary.sameName("Strovolos", "STROVOLOS municipality"))
        assertTrue(CityBoundary.sameName("Στρόβολος", "στροβολος"))
        assertTrue(CityBoundary.sameName("Saint-Étienne", "Saint Etienne"))
        assertFalse(CityBoundary.sameName("Nicosia", "Strovolos"))
        assertFalse(CityBoundary.sameName("Nicosia District", "Strovolos"))
        assertFalse(CityBoundary.sameName("", "Strovolos"))
    }

    // --- what a reverse lookup sends (ENC-PRIV-001) ---------------------------

    @Test
    fun `the lookup point is the claims' centre rounded to a kilometre`() {
        val point = CityBoundary.lookupPoint(listOf(LatLng(35.14567, 33.34891), LatLng(35.14789, 33.35123)))!!

        assertEquals(35.15, point.lat, 1e-9)
        assertEquals(33.35, point.lng, 1e-9)
    }

    @Test
    fun `no claim points, no lookup point`() {
        assertNull(CityBoundary.lookupPoint(emptyList()))
    }

    // --- which OpenStreetMap place (ENC-COR-002) ------------------------------

    @Test
    fun `the place id comes with the outline`() {
        val text = """[{"osm_type":"relation","osm_id":2307,"geojson":{"type":"Polygon",""" +
            """"coordinates":[[[33.30,35.10],[33.36,35.10],[33.36,35.15],[33.30,35.10]]]}}]"""

        assertEquals("relation/2307", CityBoundary.placeFromSearch(text, emptyList())!!.placeId)
    }

    @Test
    fun `no type or id, no place id`() {
        assertNull(CityBoundary.placeIdOf(mapOf("osm_id" to 2307L)))
        assertNull(CityBoundary.placeIdOf(mapOf("osm_type" to "relation")))
        assertEquals("way/9", CityBoundary.placeIdOf(mapOf("osm_type" to "way", "osm_id" to "9")))
    }

    @Test
    fun `Retry-After in seconds is read, a date is not`() {
        assertEquals(120_000L, NominatimBoundaryProvider.retryAfterMs("120"))
        assertNull(NominatimBoundaryProvider.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(NominatimBoundaryProvider.retryAfterMs(null))
        assertNull(NominatimBoundaryProvider.retryAfterMs("-5"))
    }
}
