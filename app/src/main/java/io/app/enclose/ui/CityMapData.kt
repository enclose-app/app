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
    /** The claims drawn: every one that counts towards the city (see [Coverage.claimsIn]). */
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
        /**
         * The map of [city], against [outline] when there is one. [filed] are the
         * claims under the city's name; [all] is every claim there is, since one
         * filed under the next town can cover ground in this one.
         */
        fun of(
            city: String,
            filed: List<Territory>,
            all: List<Territory>,
            outline: List<GeoPolygon>?,
            lookingUp: Boolean = false,
        ): CityMapData {
            val within = outline?.let { GeoClip.within(it, GeoClip.claims(Coverage.shapesOf(all))) }
            val claims = Coverage.claimsIn(filed, all, within)
            // Grouped as one city whatever names the claims carry: they have
            // already been chosen as this city's.
            val asOne = claims.map { it.copy(city = city) }
            val coverage = Coverage.byCity(asOne, outline?.let { mapOf(city to it) } ?: emptyMap()).firstOrNull()
            return CityMapData(coverage, claims, within?.missing().orEmpty(), lookingUp = lookingUp && outline == null)
        }
    }
}
