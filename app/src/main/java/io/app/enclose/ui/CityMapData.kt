package io.app.enclose.ui

import io.app.enclose.data.CityCoverage
import io.app.enclose.data.Coverage
import io.app.enclose.data.Territory
import io.app.enclose.geo.GeoClip
import io.app.enclose.geo.GeoPolygon

/**
 * What the city map draws. Pure, so what the map shows for an outline, for
 * none, and while one is still being looked up is unit tested
 * (`CityMapDataTest`); the screen only works it out off the main thread.
 */
internal class CityMapData(
    val coverage: CityCoverage?,
    val claims: List<Territory>,
    /** The city less every claim in it: the ground still to walk. */
    val missing: List<GeoPolygon>,
    /**
     * True while an outline is being looked up and none is on the phone yet:
     * the claims are drawn, and the card says it's working rather than that
     * there is no outline.
     */
    val lookingUp: Boolean = false,
) {
    companion object {
        /** The map of [claims] filed as [city], against [outline] when there is one. */
        fun of(city: String, claims: List<Territory>, outline: List<GeoPolygon>?, lookingUp: Boolean = false): CityMapData {
            // Grouped as one city whatever names the claims carry: the screen
            // has already chosen them as this city's (see Coverage.byCity).
            val asOne = claims.map { it.copy(city = city) }
            val coverage = Coverage.byCity(asOne, outline?.let { mapOf(city to it) } ?: emptyMap()).firstOrNull()
            val missing = outline?.let { GeoClip.uncovered(it, Coverage.shapesOf(claims)) } ?: emptyList()
            return CityMapData(coverage, claims, missing, lookingUp = lookingUp && outline == null)
        }
    }
}
