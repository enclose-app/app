package io.app.enclose.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ENC-REL-003: how long a failed city is left alone. */
class RetryBackoffTest {

    private val minute = 60_000L
    private val day = 24 * 60 * minute

    @Test
    fun `each failure in a row doubles the wait`() {
        val backoff = RetryBackoff(baseMs = minute, maxMs = day)

        backoff.failed("a", now = 0)
        assertTrue(backoff.isWaiting("a", now = minute - 1))
        assertFalse(backoff.isWaiting("a", now = minute))

        backoff.failed("a", now = minute)
        assertTrue(backoff.isWaiting("a", now = 3 * minute - 1))
        assertFalse(backoff.isWaiting("a", now = 3 * minute))
    }

    @Test
    fun `the wait is capped at a day`() {
        val backoff = RetryBackoff(baseMs = minute, maxMs = day)

        repeat(40) { backoff.failed("a", now = 0) }

        assertFalse(backoff.isWaiting("a", now = day))
    }

    @Test
    fun `a longer Retry-After is honoured`() {
        val backoff = RetryBackoff(baseMs = minute)

        backoff.failed("a", now = 0, retryAfterMs = 30 * minute)

        assertTrue(backoff.isWaiting("a", now = 29 * minute))
    }

    @Test
    fun `one city's failure doesn't hold up another`() {
        val backoff = RetryBackoff()

        backoff.failed("a", now = 0)

        assertFalse(backoff.isWaiting("b", now = 1))
    }

    @Test
    fun `a rate limit holds up every city`() {
        val backoff = RetryBackoff(baseMs = minute)

        backoff.failed("a", now = 0, retryAfterMs = 10 * minute, rateLimited = true)

        assertTrue(backoff.isWaiting("b", now = 9 * minute))
        assertTrue(backoff.isRateLimited(now = 9 * minute))
        assertFalse(backoff.isRateLimited(now = 10 * minute))
    }

    @Test
    fun `success forgives a city`() {
        val backoff = RetryBackoff(baseMs = minute)
        backoff.failed("a", now = 0)

        backoff.succeeded("a")

        assertFalse(backoff.isWaiting("a", now = 1))
    }

    @Test
    fun `coming back online forgives every city, but a rate limit stands`() {
        val backoff = RetryBackoff(baseMs = minute)
        backoff.failed("a", now = 0, retryAfterMs = 60 * minute)
        backoff.failed("b", now = 0, retryAfterMs = 10 * minute, rateLimited = true)

        backoff.networkRestored()

        // The rate limit still holds everyone for its ten minutes...
        assertTrue(backoff.isRateLimited(now = 1))
        assertTrue(backoff.isWaiting("a", now = 1))
        // ...but after it, "a" is free well before its own hour was up.
        assertFalse(backoff.isWaiting("a", now = 10 * minute))
    }
}
