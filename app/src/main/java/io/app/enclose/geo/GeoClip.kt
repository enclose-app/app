package io.app.enclose.geo

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.util.GeometryFixer
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.overlayng.OverlayNGRobust
import org.locationtech.jts.operation.union.UnaryUnionOp
import kotlin.math.cos

/**
 * Polygon geometry over claims, backed by JTS: how much ground they share, and
 * whether a ring is simple.
 *
 * WGS84 coordinates are projected to a local planar frame (equirectangular
 * around a reference latitude) so JTS — which is planar — can operate.
 * Accurate at city-walk scale, matching [Geo]'s area math.
 */
/** How much of an area is covered, both figures in square metres. */
data class AreaCoverage(val coveredSqMeters: Double, val areaSqMeters: Double) {
    /** [coveredSqMeters] as a share of [areaSqMeters], 0..100. */
    val percent: Double get() = (coveredSqMeters / areaSqMeters * 100.0).coerceIn(0.0, 100.0)
}

/** Claims made ready by [GeoClip.claims] to be measured against any number of cities. */
class ClaimShapes internal constructor(internal val geometries: List<Geometry?>)

/** What a set of claims takes of one area, from [GeoClip.within]. */
class GroundWithin internal constructor(
    /** The claims that cover ground inside the area, as indices into the shapes measured. */
    val reaching: List<Int>,
    val coverage: AreaCoverage,
    private val left: () -> List<GeoPolygon>,
) {
    /**
     * The part of the area no claim covers — the ground still to walk. Empty
     * when it can't be computed, so a failure never paints a city as unclaimed
     * that isn't. Worked out when asked: only the map needs it.
     */
    fun missing(): List<GeoPolygon> = left()
}

object GeoClip {

    private const val EARTH_RADIUS_M = 6_371_000.0
    private val factory = GeometryFactory()

    /**
     * How much ground [shapes] share, in square metres: the sum of their areas
     * less the area of their union, both measured in one projection around the
     * shapes' mean latitude. Zero when none of them overlap.
     *
     * Zero as well on any failure. The caller takes this off a sum of areas, so
     * a failure reads as the old figure — every claim counted whole — rather
     * than as ground lost.
     */
    fun sharedSqMeters(shapes: List<List<GeoPolygon>>): Double {
        val points = shapes.flatten().flatten().flatten()
        if (shapes.size < 2 || points.isEmpty()) return 0.0
        val lat0 = points.map { it.lat }.average()
        val geometries = shapes.mapNotNull { toJts(it, lat0) }
        if (geometries.size < 2) return 0.0
        return runCatching {
            val union = UnaryUnionOp.union(geometries) ?: return 0.0
            (geometries.sumOf { it.area } - union.area).coerceAtLeast(0.0)
        }.getOrDefault(0.0)
    }

    /**
     * True when [ring] encloses an area without crossing itself.
     *
     * For checking geometry that came from somewhere else — a map matcher hands
     * back a *path*, and a path fed a closed loop fails at the seam where the end
     * meets the start more than anywhere else: it doubles back, or crosses. A
     * figure-of-eight has an area and a perimeter that both look reasonable, so
     * nothing but a topology check catches it, and JTS will happily compute a
     * nonsense difference against one later.
     *
     * Answers false rather than throwing on anything it can't build, matching the
     * rest of this object: unusable input is not valid input.
     */
    fun isSimpleRing(ring: GeoRing): Boolean {
        if (ring.size < 3) return false
        val lat0 = ring.map { it.lat }.average()
        val polygon = polygonToJts(listOf(ring), lat0) ?: return false
        return runCatching { polygon.isValid && !polygon.isEmpty }.getOrDefault(false)
    }

    /**
     * [shapes] made ready for [within]. Repairing a long GPS ring is the slow
     * part of measuring it, so it is done once here however many cities the
     * claims are then measured against.
     */
    fun claims(shapes: List<List<GeoPolygon>>): ClaimShapes = ClaimShapes(shapes.map(::enclosed))

    /**
     * What [claims] take of [area]: which of them reach inside it, how much of
     * it they cover between them, shared ground counted once, and what is left.
     *
     * By geometry alone, so it holds whatever a claim is called: a loop round
     * three towns is filed under one of them (see
     * [io.app.enclose.data.CityTagger]) and covers all three. Ground a claim
     * covers outside [area] doesn't count: a loop that strays over a city line
     * takes only its in-city part from that city.
     *
     * Null when [area] can't be built or measures nothing — and when the overlap
     * can't be measured. Unlike [sharedSqMeters], no figure here is a safe
     * stand-in: zero would show real claims as 0% of the city with all of it
     * "left to claim". Null sends the caller back to its estimate, which says it
     * is one.
     */
    fun within(area: List<GeoPolygon>, claims: ClaimShapes): GroundWithin? =
        within(area, claims) { claim, boundary -> overlay(claim, boundary, OverlayNG.INTERSECTION) }

    /**
     * [within] with the overlap step passed in. Only tests use this, to make the
     * step fail: JTS rarely fails on real input, and a fallback that never runs
     * in a test can quietly stop working.
     */
    internal fun within(
        area: List<GeoPolygon>,
        claims: ClaimShapes,
        clip: (claim: Geometry, boundary: Geometry) -> Geometry,
    ): GroundWithin? {
        val lat0 = meanLat(area) ?: return null
        val boundary = enclosed(area) ?: return null
        // The shared frame is stretched east-west; see [enclosed].
        val scale = cos(Math.toRadians(lat0))
        val total = boundary.area * scale
        if (!total.isFinite() || total <= 0.0) return null
        return runCatching {
            // Most claims are nowhere near most cities: the boxes say so first.
            val inside = claims.geometries.withIndex()
                .filter { (_, claim) -> claim != null && claim.envelopeInternal.intersects(boundary.envelopeInternal) }
                .map { (i, claim) -> IndexedValue(i, clip(claim!!, boundary)) }
                // Less than this is an edge shared with the city, not ground in it.
                // Worded so an area that isn't a number stays, and is caught below.
                .filterNot { it.value.area * scale < MIN_REACH_SQ_M }
            val covered = if (inside.isEmpty()) 0.0 else OverlayNGRobust.union(inside.map { it.value }).area * scale
            if (!covered.isFinite()) return null
            val reaching = inside.map { it.index }
            GroundWithin(reaching, AreaCoverage(covered.coerceIn(0.0, total), total)) {
                missing(boundary, reaching.mapNotNull { claims.geometries[it] })
            }
        }.getOrNull()
    }

    private fun missing(boundary: Geometry, claims: List<Geometry>): List<GeoPolygon> = runCatching {
        val left = if (claims.isEmpty()) {
            boundary
        } else {
            overlay(boundary, OverlayNGRobust.union(claims), OverlayNG.DIFFERENCE)
        }
        fromJts(left, SHARED_FRAME_LAT)
    }.getOrDefault(emptyList())

    /** JTS's overlay that retries with snapping instead of throwing on awkward input. */
    private fun overlay(a: Geometry, b: Geometry, op: Int): Geometry = OverlayNGRobust.overlay(a, b, op)

    private const val MIN_REACH_SQ_M = 1.0

    private fun meanLat(polygons: List<GeoPolygon>): Double? {
        val points = polygons.flatten().flatten()
        return if (points.isEmpty()) null else points.map { it.lat }.average()
    }

    // --- projection ----------------------------------------------------------

    private fun project(p: LatLng, lat0: Double): Coordinate = Coordinate(
        EARTH_RADIUS_M * Math.toRadians(p.lng) * cos(Math.toRadians(lat0)),
        EARTH_RADIUS_M * Math.toRadians(p.lat),
    )

    private fun unproject(c: Coordinate, lat0: Double): LatLng = LatLng(
        lat = Math.toDegrees(c.y / EARTH_RADIUS_M),
        lng = Math.toDegrees(c.x / (EARTH_RADIUS_M * cos(Math.toRadians(lat0)))),
    )

    /** Back to WGS84 rings, implicitly closed (the repeated last point dropped). */
    private fun fromJts(geometry: Geometry, lat0: Double): List<GeoPolygon> =
        (0 until geometry.numGeometries).mapNotNull { i ->
            val polygon = geometry.getGeometryN(i) as? Polygon ?: return@mapNotNull null
            if (polygon.isEmpty) return@mapNotNull null
            fun ring(r: LinearRing): GeoRing = r.coordinates.dropLast(1).map { unproject(it, lat0) }
            listOf(ring(polygon.exteriorRing)) +
                (0 until polygon.numInteriorRing).map { ring(polygon.getInteriorRingN(it)) }
        }

    // --- conversion ----------------------------------------------------------

    private fun ringToJts(ring: GeoRing, lat0: Double): LinearRing? {
        if (ring.size < 3) return null
        val coords = ring.map { project(it, lat0) }.toMutableList()
        if (coords.first() != coords.last()) coords.add(coords.first())
        return runCatching { factory.createLinearRing(coords.toTypedArray()) }.getOrNull()
    }

    private fun polygonToJts(poly: GeoPolygon, lat0: Double): Polygon? {
        val shell = ringToJts(poly.firstOrNull() ?: return null, lat0) ?: return null
        val holes = poly.drop(1).mapNotNull { ringToJts(it, lat0) }.toTypedArray()
        return runCatching { factory.createPolygon(shell, holes) }.getOrNull()
    }

    private fun toJts(polygons: List<GeoPolygon>, lat0: Double): Geometry? {
        val geom = assemble(polygons, lat0) ?: return null
        // buffer(0) repairs orientation / minor self-intersections from GPS noise.
        return runCatching { geom.buffer(0.0) }.getOrDefault(geom)
    }

    /**
     * All the ground [polygons] enclose — what coverage is measured with.
     *
     * Not [toJts]: where a loop crosses itself, `buffer(0)` keeps only the side
     * wound the main way round and drops the rest, so half of a figure-of-eight
     * was painted as unclaimed under the claim that encloses it.
     * [sharedSqMeters] keeps [toJts]: it is taken off the claims' stored areas,
     * which don't count such lobes in full either.
     *
     * Projected around the equator rather than the shape's own latitude, so one
     * repaired claim can be set against any city. What lies inside what is the
     * same in either frame; only areas differ, by the cosine of the latitude.
     */
    private fun enclosed(polygons: List<GeoPolygon>): Geometry? {
        val geometry = assemble(polygons, SHARED_FRAME_LAT) ?: return null
        return runCatching { GeometryFixer.fix(geometry) }.getOrElse {
            runCatching { geometry.buffer(0.0) }.getOrDefault(geometry)
        }
    }

    private const val SHARED_FRAME_LAT = 0.0

    /** [polygons] as JTS geometry, projected but not repaired. */
    private fun assemble(polygons: List<GeoPolygon>, lat0: Double): Geometry? {
        val jts = polygons.mapNotNull { polygonToJts(it, lat0) }
        if (jts.isEmpty()) return null
        return if (jts.size == 1) jts[0] else factory.createMultiPolygon(jts.toTypedArray())
    }
}
