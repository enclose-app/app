package io.app.enclose.data

import io.app.enclose.data.BoundaryPolicy.Action.FETCH
import io.app.enclose.data.BoundaryPolicy.Action.USE_CACHED
import io.app.enclose.data.BoundaryPolicy.Cached
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * When a city outline is fetched (ENC-PRIV-001: never without the setting) and
 * how long a cached answer is trusted (ENC-COR-001: not forever).
 */
class BoundaryPolicyTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun `with outlines off nothing is ever fetched`() {
        listOf(
            Cached.Nothing,
            Cached.Outline(ageMs = 365 * day),
            Cached.Missing(ageMs = 365 * day),
        ).forEach { cached ->
            assertEquals(USE_CACHED, BoundaryPolicy.decide(cached, networkAllowed = false))
            assertEquals(USE_CACHED, BoundaryPolicy.decide(cached, networkAllowed = false, force = true))
        }
    }

    @Test
    fun `a city never looked up is fetched`() {
        assertEquals(FETCH, BoundaryPolicy.decide(Cached.Nothing, networkAllowed = true))
    }

    @Test
    fun `an outline is trusted for 90 days, then refreshed`() {
        assertEquals(USE_CACHED, BoundaryPolicy.decide(Cached.Outline(89 * day), networkAllowed = true))
        assertEquals(FETCH, BoundaryPolicy.decide(Cached.Outline(91 * day), networkAllowed = true))
    }

    @Test
    fun `a remembered miss is trusted for a week`() {
        assertEquals(USE_CACHED, BoundaryPolicy.decide(Cached.Missing(6 * day), networkAllowed = true))
        assertEquals(FETCH, BoundaryPolicy.decide(Cached.Missing(8 * day), networkAllowed = true))
    }

    @Test
    fun `refresh fetches past a fresh cache`() {
        assertEquals(FETCH, BoundaryPolicy.decide(Cached.Outline(1 * day), networkAllowed = true, force = true))
        assertEquals(FETCH, BoundaryPolicy.decide(Cached.Missing(1 * day), networkAllowed = true, force = true))
    }
}
