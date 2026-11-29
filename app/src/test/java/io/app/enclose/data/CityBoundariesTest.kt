package io.app.enclose.data

import io.app.enclose.geo.LatLng
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The rules around fetching city outlines, against a fake provider: the
 * opt-in (ENC-PRIV-001), offline (ENC-UX-001), one lookup per city at a time
 * (ENC-REL-002) and backing off after failures (ENC-REL-003).
 */
class CityBoundariesTest {

    private val day = 24L * 60 * 60 * 1000
    private val strovolos = CityOutline(
        listOf(listOf(listOf(LatLng(35.10, 33.30), LatLng(35.10, 33.36), LatLng(35.15, 33.36)))),
        placeId = "relation/2307",
    )
    private val points = listOf(LatLng(35.12, 33.33))

    private class FakeProvider : BoundaryProvider {
        var calls = 0
        var answer: suspend () -> CityOutline? = { null }
        override suspend fun lookup(city: String, country: String, claimPoints: List<LatLng>): CityOutline? {
            calls++
            return answer()
        }
    }

    private class MemoryStore : BoundaryStore {
        val saved = mutableMapOf<String, StoredOutline>()
        override fun read(city: String, country: String) = saved[FileBoundaryStore.key(city, country)]
        override fun write(city: String, country: String, stored: StoredOutline) {
            saved[FileBoundaryStore.key(city, country)] = stored
        }
    }

    private var clock = 1_000_000_000L
    private val provider = FakeProvider()
    private val store = MemoryStore()
    private var allowed = true
    private var online = true

    private fun kotlinx.coroutines.CoroutineScope.service() = CityBoundaries(
        provider = provider,
        store = store,
        networkAllowed = { allowed },
        scope = this,
        isOnline = { online },
        now = { clock },
        io = Dispatchers.Unconfined,
    )

    // --- the opt-in and offline ---------------------------------------------

    @Test
    fun `with city outlines off nothing is looked up, but the stored outline is used`() = runBlocking {
        allowed = false
        store.write("Strovolos", "Cyprus", StoredOutline(strovolos, fetchedAt = clock - 365 * day))

        val outline = service().boundary("Strovolos", "Cyprus", points)

        assertEquals(0, provider.calls)
        assertEquals(strovolos, outline)
    }

    @Test
    fun `offline, nothing is looked up`() = runBlocking {
        online = false

        assertNull(service().boundary("Strovolos", "Cyprus", points))
        assertEquals(0, provider.calls)
    }

    @Test
    fun `a refresh doesn't get past the setting`() = runBlocking {
        allowed = false

        service().boundary("Strovolos", "Cyprus", points, force = true)

        assertEquals(0, provider.calls)
    }

    // --- caching --------------------------------------------------------------

    @Test
    fun `an answer is stored and not asked for again`() = runBlocking {
        provider.answer = { strovolos }
        val service = service()

        assertEquals(strovolos, service.boundary("Strovolos", "Cyprus", points))
        assertEquals(strovolos, service.boundary("strovolos ", "CYPRUS", points))

        assertEquals(1, provider.calls)
        assertEquals(strovolos, store.read("Strovolos", "Cyprus")!!.outline)
    }

    @Test
    fun `no outline is remembered for a week`() = runBlocking {
        val service = service()

        service.boundary("Nowhere", "", points)
        clock += 6 * day
        service.boundary("Nowhere", "", points)
        assertEquals(1, provider.calls)

        clock += 2 * day
        service.boundary("Nowhere", "", points)
        assertEquals(2, provider.calls)
    }

    @Test
    fun `cached never looks anything up`() = runBlocking {
        assertNull(service().cached("Strovolos", "Cyprus"))
        assertEquals(0, provider.calls)
    }

    // --- one lookup per city (ENC-REL-002) -------------------------------------

    @Test
    fun `the profile and the city map asking at once share one lookup`() = runBlocking {
        val gate = CompletableDeferred<CityOutline?>()
        provider.answer = { gate.await() }
        val service = service()

        val profile = async { service.boundary("Strovolos", "Cyprus", points) }
        val cityMap = async { service.boundary("Strovolos", "Cyprus", points) }
        yield()
        gate.complete(strovolos)

        assertSame(profile.await(), cityMap.await())
        assertEquals(1, provider.calls)
    }

    @Test
    fun `a screen closing mid-lookup doesn't lose the answer`() = runBlocking {
        val gate = CompletableDeferred<CityOutline?>()
        provider.answer = { gate.await() }
        val service = service()

        val screen = launch { service.boundary("Strovolos", "Cyprus", points) }
        yield()
        screen.cancel()
        gate.complete(strovolos)
        yield()

        assertEquals(strovolos, store.read("Strovolos", "Cyprus")?.outline)
    }

    // --- failures (ENC-REL-003) ------------------------------------------------

    @Test
    fun `a failure keeps the old answer and is not stored as no outline`() = runBlocking {
        store.write("Strovolos", "Cyprus", StoredOutline(strovolos, fetchedAt = clock - 100 * day))
        provider.answer = { throw BoundaryLookupFailed("HTTP 503") }

        val outline = service().boundary("Strovolos", "Cyprus", points)

        assertEquals(strovolos, outline)
        assertEquals(clock - 100 * day, store.read("Strovolos", "Cyprus")!!.fetchedAt)
    }

    @Test
    fun `after a failure the city is left alone for a while`() = runBlocking {
        provider.answer = { throw BoundaryLookupFailed("HTTP 503") }
        val service = service()

        service.boundary("Strovolos", "Cyprus", points)
        service.boundary("Strovolos", "Cyprus", points)
        assertEquals(1, provider.calls)

        clock += 61_000
        service.boundary("Strovolos", "Cyprus", points)
        assertEquals(2, provider.calls)
    }

    @Test
    fun `a rate limit pauses every city, and a refresh too`() = runBlocking {
        provider.answer = { throw BoundaryLookupFailed("HTTP 429", retryAfterMs = 600_000, rateLimited = true) }
        val service = service()

        service.boundary("Strovolos", "Cyprus", points)
        service.boundary("Latsia", "Cyprus", points)
        service.boundary("Strovolos", "Cyprus", points, force = true)

        assertEquals(1, provider.calls)
    }

    @Test
    fun `a refresh gets past one city's backoff`() = runBlocking {
        provider.answer = { throw BoundaryLookupFailed("HTTP 503") }
        val service = service()

        service.boundary("Strovolos", "Cyprus", points)
        service.boundary("Strovolos", "Cyprus", points, force = true)

        assertEquals(2, provider.calls)
    }

    @Test
    fun `coming back online lets a failed city be asked again`() = runBlocking {
        provider.answer = { throw BoundaryLookupFailed("Network error") }
        val service = service()

        service.boundary("Strovolos", "Cyprus", points)
        service.networkRestored()
        service.boundary("Strovolos", "Cyprus", points)

        assertEquals(2, provider.calls)
    }

    @Test
    fun `any other exception counts as a failure, not a crash`() = runBlocking {
        provider.answer = { error("parser bug") }

        assertNull(service().boundary("Strovolos", "Cyprus", points))
        assertNull(store.read("Strovolos", "Cyprus"))
    }
}
