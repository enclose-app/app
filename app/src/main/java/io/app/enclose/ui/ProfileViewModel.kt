package io.app.enclose.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.app.enclose.EncloseApp
import io.app.enclose.data.CityCoverage
import io.app.enclose.data.CityOutline
import io.app.enclose.data.CountryStamp
import io.app.enclose.data.Coverage
import io.app.enclose.data.Profile
import io.app.enclose.data.Territory
import io.app.enclose.data.VoidedWalk
import io.app.enclose.data.Walk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Drives the offline profile / stats screen. Kept separate from
 * [EncloseViewModel] so the two can be edited independently. All figures are
 * derived locally from SQLite (territories + walks + profile).
 */
class ProfileViewModel(app: Application) : AndroidViewModel(app) {

    private val profileRepository = (app as EncloseApp).profileRepository
    private val repository = (app as EncloseApp).repository
    private val walkRepository = (app as EncloseApp).walkRepository
    private val voidedWalkRepository = (app as EncloseApp).voidedWalkRepository
    private val cityTagger = (app as EncloseApp).cityTagger
    private val cityBoundaries = (app as EncloseApp).cityBoundaries

    /** City outlines found so far, keyed by the city name claims are grouped under. */
    private val outlines = MutableStateFlow<Map<String, CityOutline>>(emptyMap())
    private val networkStatus = (app as EncloseApp).networkStatus

    /** Bumped to look for missing outlines again — see [fetchOutlines]. */
    private val outlineRequests = MutableStateFlow(0)

    /**
     * Look again for every city still without an outline. For the moment the
     * City outlines setting is turned on: until then only cached outlines were
     * used, and the walker should see the effect without leaving the screen.
     */
    fun fetchOutlines() {
        outlineRequests.update { it + 1 }
    }

    init {
        // Catch up on claims with no city yet — ones walked offline, or made
        // before claims were placed at all. Cities are shown on this screen, so
        // opening it is exactly when it's worth spending the lookups.
        viewModelScope.launch { cityTagger.backfill() }
        // Fetch each claimed city's outline once its name is known, so its
        // percentage can be a share of the real city. Re-run whenever the set of
        // cities changes — a backfill naming a claim adds one.
        viewModelScope.launch {
            combine(
                repository.territories
                    .map { list -> list.filter { it.city.isNotBlank() }.groupBy { it.city.trim() } }
                    .distinctUntilChanged { a, b -> a.keys == b.keys },
                outlineRequests,
                // Coming back online is a reason to look again: a city whose
                // lookup failed offline would otherwise wait for the next visit.
                // Not filtered to "online": offline, the loop still has stored
                // outlines to load, and CityBoundaries won't try the network.
                networkStatus.online,
            ) { byCity, _, _ -> byCity }
                .collectLatest { byCity ->
                    for ((city, claims) in byCity) {
                        if (city in outlines.value) continue
                        val outline = cityBoundaries.boundary(
                            city = city,
                            country = Coverage.countryOf(claims),
                            claimPoints = Coverage.samplePoints(claims),
                        ) ?: continue
                        outlines.update { it + (city to outline) }
                    }
                }
        }
    }

    val state: StateFlow<ProfileUiState> =
        combine(
            profileRepository.profile,
            repository.territories,
            walkRepository.walks,
            voidedWalkRepository.voidedWalks,
            outlines,
        ) { profile, territories, walks, voided, outlines ->
            ProfileUiState(
                profile = profile,
                stats = computeStats(territories, walks, outlines),
                voided = voided,
                loading = false,
            )
        }
            // The totals measure shared ground with JTS (Footprint), which is far
            // too slow for the main thread once there are a few dozen claims.
            .flowOn(Dispatchers.Default)
            .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ProfileUiState(),
        )

    /** Only from the list that shows it, behind a confirmation. */
    fun deleteVoided(id: String) {
        viewModelScope.launch { voidedWalkRepository.delete(id) }
    }

    fun updateName(first: String, last: String) {
        if (first.isBlank() && last.isBlank()) return
        viewModelScope.launch { profileRepository.updateName(first, last) }
    }

    fun regenerateName() {
        viewModelScope.launch { profileRepository.regenerate() }
    }

    /** The heavy half of the stats, kept until the claims or outlines change. */
    private val statsMemo = ProfileStatsMemo()

    private fun computeStats(
        territories: List<Territory>,
        walks: List<Walk>,
        outlines: Map<String, CityOutline>,
    ): ProfileStats = statsMemo.stats(territories, walks, outlines)
}

data class ProfileUiState(
    val profile: Profile? = null,
    val stats: ProfileStats = ProfileStats(),
    /** Walks the anti-cheat ended, most recent first. */
    val voided: List<VoidedWalk> = emptyList(),
    val loading: Boolean = true,
)

data class ProfileStats(
    val territoryCount: Int = 0,
    val walkCount: Int = 0,
    /** Ground covered by every claim, shared ground counted once — see [Footprint]. */
    val totalAreaSqMeters: Double = 0.0,
    val totalDistanceMeters: Double = 0.0,
    /**
     * Climb summed across every recorded walk. Walks made before altitude was
     * kept contribute zero, so this can only understate — never invent — height.
     */
    val totalElevationGainMeters: Double = 0.0,
    val biggestTerritoryName: String? = null,
    val biggestTerritoryAreaSqMeters: Double = 0.0,
    val longestWalkMeters: Double = 0.0,
    /** Most climbed on a single walk; zero when nothing has any altitude yet. */
    val biggestClimbMeters: Double = 0.0,
    val firstClaimEpochMs: Long? = null,
    /** Per-city coverage, biggest first. See [Coverage] for what the % means. */
    val cities: List<CityCoverage> = emptyList(),
    /** Countries walked, oldest stamp first. See [Passport]. */
    val stamps: List<CountryStamp> = emptyList(),
) {
    /**
     * The city the walker has taken the most ground in — their home turf.
     * Prefers a named city over the unplaced group even when the unplaced
     * claims are larger: a headline that reads "Unplaced claims" tells the user
     * nothing while a real city name is sitting right underneath it.
     */
    val topCity: CityCoverage?
        get() = cities.firstOrNull { !it.isUnknown } ?: cities.firstOrNull()
}
