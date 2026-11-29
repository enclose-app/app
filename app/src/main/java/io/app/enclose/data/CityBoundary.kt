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
/** A city's outline, and the OpenStreetMap place it is the outline of (when known). */
data class CityOutline(val polygons: List<GeoPolygon>, val placeId: String? = null)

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
    fun pickFromSearch(responseText: String, claimPoints: List<LatLng>): List<GeoPolygon>? =
        placeFromSearch(responseText, claimPoints)?.polygons

    /** [pickFromSearch], with the OpenStreetMap place it came from. */
    fun placeFromSearch(responseText: String, claimPoints: List<LatLng>): CityOutline? {
        val results = runCatching { Json.parse(responseText) }.getOrNull().asArray()
        val areas = results.mapNotNull { result ->
            val obj = result.asObject() ?: return@mapNotNull null
            parseGeometry(obj["geojson"].asObject())?.let { CityOutline(it, placeIdOf(obj)) }
        }
        if (claimPoints.isEmpty()) return areas.firstOrNull()
        return areas.firstOrNull { area -> claimPoints.any { Geo.polygonsContain(area.polygons, it) } }
    }

    /**
     * Which OpenStreetMap object an answer describes, as `"relation/2307"`;
     * null when the answer doesn't say. Two names for one place (see
     * [Coverage.byCity]) are told apart by this, not by text.
     */
    fun placeIdOf(result: Map<String, Any?>): String? {
        val type = (result["osm_type"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val id = when (val v = result["osm_id"]) {
            is Long -> v
            is Double -> v.toLong()
            is String -> v.toLongOrNull()
            else -> null
        } ?: return null
        return "$type/$id"
    }

    /**
     * The outline in a Nominatim reverse answer, but only when the place it
     * names is [expectedName].
     *
     * A reverse lookup answers with whatever town-sized area lies under the
     * point, and the claims' label can disagree with it: the geocoder files
     * claims in Strovolos under "Nicosia", or under a district or a country.
     * Taking the answer anyway draws a neighbouring town's outline under the
     * label's name and measures the claims against it, so an answer for a
     * differently named place is no outline at all.
     */
    fun fromReverse(responseText: String, expectedName: String): List<GeoPolygon>? =
        placeFromReverse(responseText, expectedName)?.polygons

    /** [fromReverse], with the OpenStreetMap place it came from. */
    fun placeFromReverse(responseText: String, expectedName: String): CityOutline? {
        val result = runCatching { Json.parse(responseText) }.getOrNull().asObject() ?: return null
        val names = listOfNotNull(result["name"] as? String, (result["display_name"] as? String)?.substringBefore(','))
        if (names.none { sameName(it, expectedName) }) return null
        return parseGeometry(result["geojson"].asObject())?.let { CityOutline(it, placeIdOf(result)) }
    }

    /**
     * True when two place names are the same place's, as far as text can say:
     * equal once case, accents and punctuation are set aside, or one is the
     * other plus words like "Municipality" ("Strovolos" and "Strovolos
     * Municipality").
     */
    fun sameName(a: String, b: String): Boolean {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x.containsAll(y) || y.containsAll(x)
    }

    private fun words(name: String): Set<String> =
        java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .toSet()

    /**
     * The one coordinate a reverse lookup sends: the claims' centre, rounded to
     * 0.01° (about a kilometre). Enough to land inside the right town; not
     * enough to point at a front door, which the exact centre of someone's
     * claims, most of them walked from home, nearly does.
     */
    fun lookupPoint(claimPoints: List<LatLng>): LatLng? {
        if (claimPoints.isEmpty()) return null
        val centre = Geo.centroid(claimPoints)
        return LatLng(roundTo(centre.lat), roundTo(centre.lng))
    }

    private fun roundTo(value: Double): Double = Math.round(value * LOOKUP_GRID) / LOOKUP_GRID

    private const val LOOKUP_GRID = 100.0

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
