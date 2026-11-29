package io.app.enclose.data

import io.app.enclose.geo.LatLng

/**
 * Where city outlines come from. The seam [CityBoundaries] sits on, the way
 * [io.app.enclose.geo.RouteMatcher] is for snapping: the public Nominatim
 * server today ([NominatimBoundaryProvider]), a self-hosted or commercial one
 * tomorrow, a fake in tests — without touching the caching, the retry rules
 * or the opt-in, which live in [CityBoundaries] and [BoundaryPolicy].
 */
interface BoundaryProvider {

    /**
     * The outline of [city] in [country]; [claimPoints] tell same-named places
     * apart. Null when the provider has no outline for it — a real answer,
     * remembered for a while. A failure to get any answer at all (offline, the
     * server refusing) is thrown as [BoundaryLookupFailed], and not remembered.
     */
    suspend fun lookup(city: String, country: String, claimPoints: List<LatLng>): CityOutline?
}

/**
 * No answer could be had. [retryAfterMs] is how long the provider asked to be
 * left alone, when it said; [rateLimited] means it refused *every* lookup, not
 * just this one, so none should be tried until that time is up.
 */
class BoundaryLookupFailed(
    message: String,
    val retryAfterMs: Long? = null,
    val rateLimited: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)

/** For builds or tests with no outline service: every city has none. */
class NoBoundaryProvider : BoundaryProvider {
    override suspend fun lookup(city: String, country: String, claimPoints: List<LatLng>): CityOutline? = null
}
