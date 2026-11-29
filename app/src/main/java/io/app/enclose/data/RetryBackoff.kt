package io.app.enclose.data

/**
 * How long to leave a city alone after its lookup failed.
 *
 * Without it every visit to the profile retried every failed city, so a server
 * refusing the app was asked again on each screen open. Each failure in a row
 * doubles the wait, from [baseMs] up to [maxMs], and a provider's own
 * `Retry-After` is honoured when longer. A rate limit (HTTP 429) is about the
 * app, not the city, so it pauses every lookup.
 *
 * Kept in memory only: a restart is a fair moment to try again, and a stored
 * backoff that outlived a fixed server would be its own bug. Thread-safe.
 */
class RetryBackoff(
    private val baseMs: Long = 60_000L,
    private val maxMs: Long = 24L * 60 * 60 * 1000,
) {
    private class Failures(val count: Int, val until: Long)

    private val failures = mutableMapOf<String, Failures>()
    private var everyoneUntil = 0L

    /** True while [key] — or every lookup, after a rate limit — should wait. */
    @Synchronized
    fun isWaiting(key: String, now: Long): Boolean =
        now < everyoneUntil || (failures[key]?.until ?: 0L) > now

    /** True while every lookup waits on a rate limit; a refresh doesn't jump this. */
    @Synchronized
    fun isRateLimited(now: Long): Boolean = now < everyoneUntil

    @Synchronized
    fun failed(key: String, now: Long, retryAfterMs: Long? = null, rateLimited: Boolean = false) {
        val count = (failures[key]?.count ?: 0) + 1
        val doubling = baseMs shl (count - 1).coerceAtMost(MAX_SHIFT)
        val wait = maxOf(doubling.coerceAtMost(maxMs), retryAfterMs ?: 0L)
        failures[key] = Failures(count, now + wait)
        if (rateLimited) everyoneUntil = maxOf(everyoneUntil, now + maxOf(retryAfterMs ?: baseMs, baseMs))
    }

    @Synchronized
    fun succeeded(key: String) {
        failures.remove(key)
    }

    /**
     * The device just came back online: the failures counted while it was
     * dropping were the connection's, not the server's. A rate limit stands.
     */
    @Synchronized
    fun networkRestored() {
        failures.clear()
    }

    private companion object {
        /** 2^20 × a minute is years; past that the shift would overflow. */
        const val MAX_SHIFT = 20
    }
}
