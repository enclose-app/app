package io.app.enclose.data

import io.app.enclose.export.Json
import io.app.enclose.export.asArray
import io.app.enclose.export.asObject
import io.app.enclose.geo.Geo
import io.app.enclose.geo.GeoPolygon
import io.app.enclose.geo.GeoRing
import io.app.enclose.geo.LatLng

/**
 * Reading city outlines out of OpenStreetMap Nominatim answers, and writing
 * them to and from the on-device cache.
 *
 * Pure, and built on the hand-rolled [Json] rather than `org.json`, so it can
 * be unit tested — the network and the files live in
 * [CityBoundaries].
 */
object CityBoundary {

    /**
     * A GeoJSON `Polygon` or `MultiPolygon` as a multipolygon, rings implicitly
     * closed. Null for anything else — Nominatim answers a place it has only as
     * a node with a `Point`, which has no area to fill in.
     */
    fun parseGeometry(geometry: Map<String, Any?>?): List<GeoPolygon>? {
        geometry ?: return null
        val coordinates = geometry["coordinates"].asArray()
        val polygons = when (geometry["type"]) {
            "Polygon" -> listOfNotNull(polygon(coordinates))
            "MultiPolygon" -> coordinates.mapNotNull { polygon(it.asArray()) }
            else -> return null
        }
        return polygons.ifEmpty { null }
    }

    /**
     * The outline to use from a Nominatim search answer: the first result with
     * an area that contains one of [claimPoints]. Containment is what keeps a
     * same-named town elsewhere — there are a dozen Springfields — from being
     * taken for the one that was walked. With no claim points, the first area.
     */
    fun pickFromSearch(responseText: String, claimPoints: List<LatLng>): List<GeoPolygon>? {
        val results = runCatching { Json.parse(responseText) }.getOrNull().asArray()
        val areas = results.mapNotNull { parseGeometry(it.asObject()?.get("geojson").asObject()) }
        if (claimPoints.isEmpty()) return areas.firstOrNull()
        return areas.firstOrNull { area -> claimPoints.any { Geo.polygonsContain(area, it) } }
    }

    /** The outline in a Nominatim reverse answer, if it carries one. */
    fun fromReverse(responseText: String): List<GeoPolygon>? {
        val result = runCatching { Json.parse(responseText) }.getOrNull().asObject() ?: return null
        return parseGeometry(result["geojson"].asObject())
    }

    /** A multipolygon as a GeoJSON `MultiPolygon`, rings closed per spec. */
    fun toGeoJson(polygons: List<GeoPolygon>): Map<String, Any?> = mapOf(
        "type" to "MultiPolygon",
        "coordinates" to polygons.map { poly ->
            poly.map { ring ->
                val closed = if (ring.isNotEmpty() && ring.first() != ring.last()) ring + ring.first() else ring
                closed.map { listOf(it.lng, it.lat) }
            }
        },
    )

    private fun polygon(rings: List<Any?>): GeoPolygon? {
        val parsed = rings.mapNotNull { ring(it.asArray()) }
        // Without its exterior a polygon's holes describe nothing.
        if (parsed.isEmpty() || rings.firstOrNull()?.asArray()?.let(::ring) == null) return null
        return parsed
    }

    /** GeoJSON positions are `[lng, lat]`, and the ring repeats its first point. */
    private fun ring(positions: List<Any?>): GeoRing? {
        val points = positions.mapNotNull { position ->
            val pair = position.asArray()
            val lng = (pair.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
            val lat = (pair.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
            LatLng(lat, lng)
        }
        val open = if (points.size > 1 && points.first() == points.last()) points.dropLast(1) else points
        return open.takeIf { it.size >= 3 }
    }
}
