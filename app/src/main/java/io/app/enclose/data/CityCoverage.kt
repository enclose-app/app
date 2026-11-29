package io.app.enclose.data

import io.app.enclose.geo.Geo
import io.app.enclose.geo.GeoClip
import io.app.enclose.geo.GeoPolygon
import io.app.enclose.geo.LatLng

/** What a [CityCoverage.percent] is a share of. */
enum class CoverageBasis {
    /** The city's real outline, from OpenStreetMap. */
    CITY_OUTLINE,

    /**
     * The box around the walker's own claims there — the stand-in until the
     * outline has been fetched, or when there is none to be had.
     */
    CLAIMS_BOX,
}

/**
 * How much of one city the walker has taken. One of these per city they have
 * ever claimed in.
 */
data class CityCoverage(
    /** Resolved city name, or blank when reverse geocoding hasn't answered yet. */
    val city: String,
    val territoryCount: Int,
    /** Ground the city's claims cover, shared ground counted once — see [Footprint]. */
    val claimedAreaSqMeters: Double,
    /**
     * The denominator: the city's own area when [basis] is
     * [CoverageBasis.CITY_OUTLINE], else the box containing its claims.
     */
    val boundingAreaSqMeters: Double,
    /** The claimed share of [boundingAreaSqMeters], 0..100. */
    val percent: Double,
    val basis: CoverageBasis = CoverageBasis.CLAIMS_BOX,
    /** The city's outline when [basis] is [CoverageBasis.CITY_OUTLINE]. */
    val outline: List<GeoPolygon>? = null,
    /** Claimed ground inside [outline]; equal to [claimedAreaSqMeters] without one. */
    val claimedInsideSqMeters: Double = claimedAreaSqMeters,
    /**
     * The name of the country most of these claims were placed in, blank if none
     * resolved — with [city], what the outline is looked up by.
     */
    val country: String = "",
    /**
     * Every name these claims are filed under — more than [city] when the
     * geocoder named one place two ways (see [Coverage.byCity]). The city map
     * gathers its claims by these.
     */
    val names: List<String> = listOf(city),
) {
    /** Ground inside the city still unclaimed; zero without an outline. */
    val remainingSqMeters: Double
        get() = if (basis == CoverageBasis.CITY_OUTLINE) {
            (boundingAreaSqMeters - claimedInsideSqMeters).coerceAtLeast(0.0)
        } else {
            0.0
        }

    /**
     * The share of the city to put in a headline, or null when there is no
     * honest one yet.
     *
     * Only a share of the real city qualifies. The box estimate reads 100% for
     * a single claim — the very figure that made the old number meaningless —
     * so it is never shown as if it were measured. The breakdown still shows
     * it, labelled as an estimate.
     */
    val headlinePercent: Double?
        get() = if (basis == CoverageBasis.CITY_OUTLINE) percent else null

    /**
     * True while the city name is still unknown (offline, or no geocoder). The
     * UI shows these under one translated label; this class carries no text.
     */
    val isUnknown: Boolean get() = city.isBlank()
}

/**
 * Turns claims into per-city coverage.
 *
 * Coverage is the ground claimed inside a city — shared ground counted once,
 * since claims are layers and can overlap — as a share of **that city's area**,
 * taken from its real outline when one is known (see [CityBoundaries]). Until
 * then it falls back to the bounding box of the claims in that city, which is
 * only a measure of how solidly the walker has filled the ground they roam —
 * one lone claim reads as 100% — and [CityCoverage.basis] says which it is.
 *
 * Per city either way. Measuring per city rather than across every
 * claim is what makes the number mean anything once someone has walked in more
 * than one place: a single box spanning two cities is mostly the countryside
 * between them, so the old whole-collection figure collapsed towards zero the
 * moment you travelled.
 *
 * Pure and free of Android/DB types so it can be unit tested.
 */
object Coverage {

    /**
     * Per-city coverage, largest claimed area first. [outlines] maps a city
     * name, as claims are grouped under it, to that city's outline; a city with
     * none is measured against the box around its claims.
     *
     * [placeIds] maps a name to the OpenStreetMap place its outline is, and
     * names with the same place are **one city**. The geocoder names places in
     * the phone's language at the time, so claims in one town can be filed as
     * "Strovolos" and "Στρόβολος"; by name alone that is two rows, each with
     * part of the claims and a fraction of the percentage. The merged row goes
     * by the name most of its claims carry, and lists them all in
     * [CityCoverage.names].
     */
    fun byCity(
        territories: List<Territory>,
        outlines: Map<String, List<GeoPolygon>> = emptyMap(),
        placeIds: Map<String, String> = emptyMap(),
    ): List<CityCoverage> =
        territories
            .groupBy { it.city.trim() }
            .entries
            // Unnamed claims and names without a known place stay on their own.
            .groupBy { (city, _) -> placeIds[city]?.takeIf { city.isNotEmpty() }?.let { "place:$it" } ?: "name:$city" }
            .values
            .map { sameCity ->
                val main = sameCity.maxWith(compareBy<Map.Entry<String, List<Territory>>> { it.value.size }
                    .thenByDescending { it.key }).key
                val names = sameCity.map { it.key }
                val outline = outlines[main] ?: names.firstNotNullOfOrNull { outlines[it] }
                coverageFor(main, sameCity.flatMap { it.value }, outline).copy(names = names.sorted())
            }
            .sortedByDescending { it.claimedAreaSqMeters }

    /** The country most of [claims] were placed in; blank when none resolved. */
    fun countryOf(claims: List<Territory>): String =
        claims.map { it.country.trim() }.filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()

    /** A few points per claim, enough to tell which of several outlines holds them. */
    fun samplePoints(claims: List<Territory>): List<LatLng> =
        // The centroid of a crescent-shaped loop can lie outside it, so a point
        // actually walked goes alongside.
        claims.flatMap { t -> if (t.ring.isEmpty()) emptyList() else listOf(Geo.centroid(t.ring), t.ring.first()) }

    /** Each claim's geometry as [Footprint] measures it. */
    fun shapesOf(claims: List<Territory>): List<List<GeoPolygon>> =
        claims.map { t -> t.polygons.ifEmpty { Territory.polygonsFromRing(t.ring) } }

    private fun coverageFor(city: String, claims: List<Territory>, outline: List<GeoPolygon>?): CityCoverage {
        val claimedArea = Footprint.areaSqMeters(claims)
        val country = countryOf(claims)
        if (city.isNotEmpty() && outline != null) {
            GeoClip.coverageOf(outline, shapesOf(claims))?.let { measured ->
                return CityCoverage(
                    city = city,
                    territoryCount = claims.size,
                    claimedAreaSqMeters = claimedArea,
                    boundingAreaSqMeters = measured.areaSqMeters,
                    percent = measured.percent,
                    basis = CoverageBasis.CITY_OUTLINE,
                    outline = outline,
                    claimedInsideSqMeters = measured.coveredSqMeters,
                    country = country,
                )
            }
        }
        val boxArea = boundingBoxAreaSqMeters(claims.flatMap { it.ring })
        val percent = if (boxArea > 0.0 && claimedArea > 0.0) {
            (claimedArea / boxArea * 100.0).coerceIn(0.0, 100.0)
        } else {
            0.0
        }
        return CityCoverage(
            city = city,
            territoryCount = claims.size,
            claimedAreaSqMeters = claimedArea,
            boundingAreaSqMeters = boxArea,
            percent = percent,
            country = country,
        )
    }

    /**
     * Area of the lat/lng bounding box of [points], using the same projection
     * as claim areas so the ratio between them is meaningful. Zero for fewer
     * than three points or a degenerate (single point / colinear) box.
     */
    private fun boundingBoxAreaSqMeters(points: List<LatLng>): Double {
        if (points.size < 3) return 0.0
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLng = points.minOf { it.lng }
        val maxLng = points.maxOf { it.lng }
        return Geo.polygonAreaSqMeters(
            listOf(
                LatLng(minLat, minLng),
                LatLng(minLat, maxLng),
                LatLng(maxLat, maxLng),
                LatLng(maxLat, minLng),
            ),
        )
    }
}
