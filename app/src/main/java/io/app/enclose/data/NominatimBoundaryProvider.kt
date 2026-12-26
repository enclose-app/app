package io.app.enclose.data

import io.app.enclose.geo.LatLng
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Outlines from OpenStreetMap's public Nominatim server.
 *
 * Its usage policy (operations.osmfoundation.org/policies/nominatim) asks for
 * at most one request a second, a User-Agent naming the app, and caching; the
 * first two are here, the caching is [CityBoundaries]. Whether the public
 * server suits the app at its install count is a hosting decision, which is why
 * this sits behind [BoundaryProvider].
 *
 * What is sent: the city and country name, and only when a search by name finds
 * nothing containing the claims, one point rounded to about a kilometre
 * ([CityBoundary.lookupPoint]). Blocking network calls: run on an IO dispatcher.
 */
class NominatimBoundaryProvider(
    private val userAgent: String,
    private val baseUrl: String = "https://nominatim.openstreetmap.org",
) : BoundaryProvider {

    private val requestLock = Mutex()
    private var lastRequestAt = 0L

    override suspend fun lookup(city: String, country: String, claimPoints: List<LatLng>): CityOutline? {
        val search = buildString {
            append("$baseUrl/search?format=jsonv2&polygon_geojson=1&limit=5")
            append("&polygon_threshold=$POLYGON_THRESHOLD_DEG")
            append("&city=").append(encode(city))
            if (country.isNotBlank()) append("&country=").append(encode(country))
        }
        CityBoundary.placeFromSearch(get(search), claimPoints)?.let { return it }

        // The name the claims are filed under can be a region or a country (see
        // Place.groupingName), which a city search won't find. Ask instead what
        // town-sized area sits under the claims — kept only if it is the same
        // place by name (see CityBoundary.placeFromReverse).
        val point = CityBoundary.lookupPoint(claimPoints) ?: return null
        val reverse = "$baseUrl/reverse?format=jsonv2&polygon_geojson=1&zoom=10" +
            "&polygon_threshold=$POLYGON_THRESHOLD_DEG&lat=${point.lat}&lon=${point.lng}"
        return CityBoundary.placeFromReverse(get(reverse), expectedName = city)
    }

    /** One request at a time, at least [MIN_REQUEST_GAP_MS] apart. */
    private suspend fun get(url: String): String = requestLock.withLock {
        val wait = lastRequestAt + MIN_REQUEST_GAP_MS - nowMs()
        if (wait > 0) delay(wait)
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            try {
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    throw BoundaryLookupFailed(
                        "HTTP $code",
                        retryAfterMs = retryAfterMs(connection.getHeaderField("Retry-After")),
                        rateLimited = code == HTTP_TOO_MANY_REQUESTS,
                    )
                }
                connection.inputStream.use { readCapped(it.readNBytes(MAX_RESPONSE_BYTES + 1)) }
            } catch (e: IOException) {
                throw BoundaryLookupFailed("Network error", cause = e)
            } finally {
                connection.disconnect()
            }
        } finally {
            lastRequestAt = nowMs()
        }
    }

    private fun readCapped(bytes: ByteArray): String {
        // A city outline simplified to ~10 m is tens of kilobytes. Anything this
        // size is a country or a broken answer, and reading it whole is how a
        // phone runs out of memory.
        if (bytes.size > MAX_RESPONSE_BYTES) throw BoundaryLookupFailed("Response too large")
        return bytes.toString(Charsets.UTF_8)
    }

    private fun encode(value: String): String = URLEncoder.encode(value.trim(), "UTF-8")

    private fun nowMs(): Long = System.nanoTime() / 1_000_000

    companion object {
        /** Simplify outlines to ~10 m: plenty for a city, and far fewer vertices. */
        private const val POLYGON_THRESHOLD_DEG = 0.0001
        private const val MIN_REQUEST_GAP_MS = 1_100L
        private const val TIMEOUT_MS = 15_000
        private const val HTTP_TOO_MANY_REQUESTS = 429
        const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024

        /** A `Retry-After` header in seconds, as milliseconds; null if absent or a date. */
        fun retryAfterMs(header: String?): Long? =
            // Capped at a day, which also keeps an absurd one from overflowing.
            header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.coerceAtMost(86_400)?.times(1_000)
    }
}
