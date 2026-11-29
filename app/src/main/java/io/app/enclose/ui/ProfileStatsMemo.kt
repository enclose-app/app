package io.app.enclose.ui

import io.app.enclose.data.CityCoverage
import io.app.enclose.data.CityOutline
import io.app.enclose.data.Coverage
import io.app.enclose.data.Footprint
import io.app.enclose.data.Passport
import io.app.enclose.data.Territory
import io.app.enclose.data.Walk

/**
 * The profile's stats, with the geometry worked out only when it can have
 * changed (ENC-PERF-001).
 *
 * The screen's state combines five flows — profile, claims, walks, kept walks,
 * outlines — and any one of them re-ran everything: the shared-ground union
 * over every claim ([Footprint]) and, per city, a union and an intersection
 * with its outline ([Coverage.byCity]). Renaming yourself re-measured every
 * city. The two JTS-backed figures depend on the claims and the outlines
 * alone, so they are kept until one of those is different — compared by value,
 * since Room hands over a new list even when nothing in it changed. Walk
 * totals are cheap sums and are simply recomputed.
 *
 * Pure: [area] and [cities] default to the real measures and are swapped for
 * counters in `ProfileStatsMemoTest`. Not thread-safe; one collector uses it.
 */
internal class ProfileStatsMemo(
    private val area: (List<Territory>) -> Double = Footprint::areaSqMeters,
    private val cities: (List<Territory>, Map<String, CityOutline>) -> List<CityCoverage> = ::coverageByCity,
) {
    private var areaFor: List<Territory>? = null
    private var areaValue = 0.0
    private var citiesFor: Pair<List<Territory>, Map<String, CityOutline>>? = null
    private var citiesValue: List<CityCoverage> = emptyList()

    fun stats(territories: List<Territory>, walks: List<Walk>, outlines: Map<String, CityOutline>): ProfileStats {
        if (areaFor != territories) {
            areaValue = area(territories)
            areaFor = territories
        }
        val citiesKey = territories to outlines
        if (citiesFor != citiesKey) {
            citiesValue = cities(territories, outlines)
            citiesFor = citiesKey
        }
        val biggest = territories.maxByOrNull { it.areaSqMeters }
        val longestWalk = walks.maxByOrNull { it.perimeterMeters }
        return ProfileStats(
            territoryCount = territories.size,
            walkCount = walks.size,
            // Claims are layers and can overlap, so ground walked over twice is
            // counted once rather than added up.
            totalAreaSqMeters = areaValue,
            totalDistanceMeters = walks.sumOf { it.perimeterMeters },
            totalElevationGainMeters = walks.sumOf { it.elevationGainMeters },
            biggestClimbMeters = walks.maxOfOrNull { it.elevationGainMeters } ?: 0.0,
            biggestTerritoryName = biggest?.name,
            biggestTerritoryAreaSqMeters = biggest?.areaSqMeters ?: 0.0,
            longestWalkMeters = longestWalk?.perimeterMeters ?: 0.0,
            firstClaimEpochMs = territories.minOfOrNull { it.claimedAtEpochMs },
            cities = citiesValue,
            stamps = Passport.stamps(territories),
        )
    }
}

/** [Coverage.byCity] fed from outlines with their place ids. */
internal fun coverageByCity(territories: List<Territory>, outlines: Map<String, CityOutline>): List<CityCoverage> =
    Coverage.byCity(
        territories,
        outlines.mapValues { it.value.polygons },
        outlines.mapNotNull { (city, o) -> o.placeId?.let { city to it } }.toMap(),
    )
