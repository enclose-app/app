package io.app.enclose.data

import io.app.enclose.export.Json
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            Json.parse("""{"type":"Polygon","coordinates":[[[23.0,37.0],[23.1,37.0],[23.1,37.1],[23.0,37.0]]]}""") as Map<String, Any?>,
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
            ) as Map<String, Any?>,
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
        assertNull(CityBoundary.fromReverse("{\"error\":\"Unable to geocode\"}"))
    }

    @Test
    fun `an outline survives the cache round trip`() {
        val outline = listOf(listOf(listOf(LatLng(37.0, 23.0), LatLng(37.0, 23.1), LatLng(37.1, 23.1))))

        val text = Json.write(CityBoundary.toGeoJson(outline))
        @Suppress("UNCHECKED_CAST")
        val back = CityBoundary.parseGeometry(Json.parse(text) as Map<String, Any?>)

        assertEquals(outline, back)
    }
}
