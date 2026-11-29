package io.app.enclose.data

import io.app.enclose.geo.LatLng
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * The outline of each city the walker has claimed in, so coverage can be a
 * share of the real city rather than of the walker's own claims.
 *
 * This decides *when* to look an outline up and what to answer meanwhile; where
 * it comes from is a [BoundaryProvider] and where it is kept a [BoundaryStore],
 * both passed in. No Android types, so every rule here is unit tested with
 * fakes (`CityBoundariesTest`).
 *
 * - **Only with the walker's say-so** ([networkAllowed], the "City outlines"
 *   setting, off by default). What the provider sends is its business — see
 *   [NominatimBoundaryProvider]. Outlines already stored are used regardless.
 * - **Not while offline** ([isOnline]): the answer is what's stored, at once,
 *   rather than after two network timeouts.
 * - **How long an answer lasts** is [BoundaryPolicy]; **how long a failure is
 *   left alone** is [RetryBackoff]. A failure is never stored as "no outline".
 * - **One lookup per city at a time.** The profile and the city map ask for the
 *   same city at once; the second waits for the first's answer rather than
 *   sending its own. The lookup runs in [scope], so a screen closing mid-way
 *   doesn't throw away an answer the other is waiting for.
 *
 * Everything fails quietly, like the geocoder: [onFailure] hears about it, and
 * the city keeps its old figure.
 */
class CityBoundaries(
    private val provider: BoundaryProvider,
    private val store: BoundaryStore,
    private val networkAllowed: () -> Boolean,
    private val scope: CoroutineScope,
    private val isOnline: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val backoff: RetryBackoff = RetryBackoff(),
    private val onFailure: (String, Throwable) -> Unit = { _, _ -> },
) {

    private val memory = mutableMapOf<String, StoredOutline>()
    private val inFlight = mutableMapOf<String, Deferred<CityOutline?>>()

    /** The stored outline for [city], never fetched; null when there is none. */
    suspend fun cached(city: String, country: String): CityOutline? {
        if (city.isBlank()) return null
        return withContext(io) { read(city, country)?.outline }
    }

    /**
     * The outline for [city] in [country]: stored, or else looked up when the
     * rules allow. [claimPoints] tell same-named places apart. [force] looks up
     * afresh past a stored answer and past this city's backoff — the walker
     * asked — but never past the setting, offline, or a rate limit.
     */
    suspend fun boundary(
        city: String,
        country: String,
        claimPoints: List<LatLng>,
        force: Boolean = false,
    ): CityOutline? {
        if (city.isBlank()) return null
        val key = FileBoundaryStore.key(city, country)
        val stored = withContext(io) { read(city, country) }
        val time = now()
        val cached = when {
            stored == null -> BoundaryPolicy.Cached.Nothing
            stored.outline != null -> BoundaryPolicy.Cached.Outline((time - stored.fetchedAt).coerceAtLeast(0))
            else -> BoundaryPolicy.Cached.Missing((time - stored.fetchedAt).coerceAtLeast(0))
        }
        val waiting = if (force) backoff.isRateLimited(time) else backoff.isWaiting(key, time)
        val canAsk = networkAllowed() && isOnline() && !waiting
        if (BoundaryPolicy.decide(cached, canAsk, force) == BoundaryPolicy.Action.USE_CACHED) {
            return stored?.outline
        }
        return shared(key) { lookUp(city, country, claimPoints, key, stored) }.await()
    }

    /** The device came back online: let failed cities be asked again. */
    fun networkRestored() = backoff.networkRestored()

    /**
     * The lookup already running for [key], or a new one. Started only once it
     * is in the map: a lookup that finished at once would otherwise take itself
     * out before going in, and stay there finished — that city never asked
     * about again. And it takes out only itself, never a newer lookup.
     */
    private fun shared(key: String, lookup: suspend () -> CityOutline?): Deferred<CityOutline?> {
        val job = synchronized(inFlight) {
            inFlight[key]?.let { return it }
            lateinit var self: Deferred<CityOutline?>
            self = scope.async(io, start = CoroutineStart.LAZY) {
                try {
                    lookup()
                } finally {
                    synchronized(inFlight) { if (inFlight[key] === self) inFlight.remove(key) }
                }
            }
            inFlight[key] = self
            self
        }
        job.start()
        return job
    }

    private suspend fun lookUp(
        city: String,
        country: String,
        claimPoints: List<LatLng>,
        key: String,
        stored: StoredOutline?,
    ): CityOutline? {
        val found = try {
            provider.lookup(city, country, claimPoints)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoundaryLookupFailed) {
            backoff.failed(key, now(), e.retryAfterMs, e.rateLimited)
            onFailure("Boundary lookup failed", e)
            return stored?.outline
        } catch (e: Exception) {
            backoff.failed(key, now())
            onFailure("Boundary lookup failed", e)
            return stored?.outline
        }
        backoff.succeeded(key)
        val entry = StoredOutline(found, now())
        synchronized(memory) { memory[key] = entry }
        runCatching { store.write(city, country, entry) }.onFailure { onFailure("Couldn't cache boundary", it) }
        return found
    }

    private fun read(city: String, country: String): StoredOutline? {
        val key = FileBoundaryStore.key(city, country)
        synchronized(memory) { memory[key]?.let { return it } }
        val entry = runCatching { store.read(city, country) }.getOrNull() ?: return null
        synchronized(memory) { memory[key] = entry }
        return entry
    }
}
