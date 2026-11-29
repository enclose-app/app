package io.app.enclose.data

/**
 * When a city's outline may be fetched, and when the cached answer is used —
 * the decisions [CityBoundaries] acts on, pure so they are unit tested.
 *
 * Two rules sit above the rest:
 *
 * - **Nothing is fetched unless the walker turned city outlines on.** A lookup
 *   sends the city's name and, sometimes, a point near the claims to
 *   OpenStreetMap; like snapping to paths, that is asked for, never assumed.
 *   What is already on the device is still used.
 * - **Nothing is trusted forever.** An outline is refreshed after
 *   [OUTLINE_MAX_AGE_MS], so one taken for the wrong place, or redrawn in
 *   OpenStreetMap since, doesn't stay; a remembered "no outline" is asked about
 *   again after [MISSING_MAX_AGE_MS].
 */
object BoundaryPolicy {

    const val OUTLINE_MAX_AGE_MS = 90L * DAY_MS
    const val MISSING_MAX_AGE_MS = 7L * DAY_MS

    /** What the cache holds for one city. */
    sealed interface Cached {
        data object Nothing : Cached
        data class Outline(val ageMs: Long) : Cached
        data class Missing(val ageMs: Long) : Cached
    }

    enum class Action {
        /** Answer with what the cache holds (an outline, or none). */
        USE_CACHED,

        /** Ask OpenStreetMap; on failure, fall back to what the cache holds. */
        FETCH,
    }

    /**
     * What to do for one city. [force] is the walker asking for a fresh
     * outline (the city map's Refresh); it still needs [networkAllowed].
     */
    fun decide(cached: Cached, networkAllowed: Boolean, force: Boolean = false): Action {
        if (!networkAllowed) return Action.USE_CACHED
        if (force) return Action.FETCH
        return when (cached) {
            Cached.Nothing -> Action.FETCH
            is Cached.Outline -> if (cached.ageMs > OUTLINE_MAX_AGE_MS) Action.FETCH else Action.USE_CACHED
            is Cached.Missing -> if (cached.ageMs > MISSING_MAX_AGE_MS) Action.FETCH else Action.USE_CACHED
        }
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000
