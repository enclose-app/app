package io.app.enclose.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.app.enclose.BuildConfig
import io.app.enclose.export.Json
import io.app.enclose.export.asObject
import io.app.enclose.geo.Geo
import io.app.enclose.geo.GeoPolygon
import io.app.enclose.geo.LatLng
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The outline of each city the walker has claimed in, so coverage can be a
 * share of the real city rather than of the walker's own claims.
 *
 * Outlines come from OpenStreetMap's public Nominatim service, fetched once per
 * city and kept in a file under the app's private storage — they are reference
 * data, re-fetchable at any time, so they stay out of Room and out of backups.
 * What is sent is the city and country name (and, only when a search by name
 * finds nothing that contains the claims, one coordinate at the claims' centre);
 * never a walk or a claim's shape.
 *
 * Nominatim's usage policy asks for at most one request a second, a User-Agent
 * naming the app, and caching of results; all three are honoured here. Like the
 * geocoder, everything fails quietly: no network leaves the city on its old
 * figure, and a city Nominatim has no outline for is not asked about again for
 * a week.
 */
class CityBoundaries(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "city_boundaries")
    private val memory = mutableMapOf<String, List<GeoPolygon>?>()
    private val requestLock = Mutex()
    private var lastRequestAt = 0L

    /** The cached outline for [city], or null when there is none on the device. */
    suspend fun cached(city: String, country: String): List<GeoPolygon>? =
        withContext(Dispatchers.IO) { readCache(key(city, country))?.polygons }

    /**
     * The outline for [city] in [country], from the cache or else fetched.
     * [claimPoints] tells same-named places apart. Null when there is no
     * outline to be had right now.
     */
    suspend fun boundary(city: String, country: String, claimPoints: List<LatLng>): List<GeoPolygon>? {
        if (city.isBlank()) return null
        val key = key(city, country)
        return withContext(Dispatchers.IO) {
            val entry = readCache(key)
            if (entry != null && (entry.polygons != null || !entry.isStale())) return@withContext entry.polygons
            val fetched = runCatching { fetch(city, country, claimPoints) }
                .onFailure { Log.w(TAG, "Boundary lookup failed", it) }
                // A failure (offline, server busy) is not "no outline": don't
                // cache it, so the next visit tries again.
                .getOrElse { return@withContext entry?.polygons }
            writeCache(key, fetched)
            fetched
        }
    }

    private suspend fun fetch(city: String, country: String, claimPoints: List<LatLng>): List<GeoPolygon>? {
        val search = buildString {
            append("$BASE_URL/search?format=jsonv2&polygon_geojson=1&limit=5")
            append("&polygon_threshold=$POLYGON_THRESHOLD_DEG")
            append("&city=").append(encode(city))
            if (country.isNotBlank()) append("&country=").append(encode(country))
        }
        CityBoundary.pickFromSearch(get(search), claimPoints)?.let { return it }

        // The name the claims are filed under can be a region or a country (see
        // Place.groupingName), which a city search won't find. Ask instead what
        // town-sized area sits under the claims.
        if (claimPoints.isEmpty()) return null
        val centre = Geo.centroid(claimPoints)
        val reverse = "$BASE_URL/reverse?format=jsonv2&polygon_geojson=1&zoom=10" +
            "&polygon_threshold=$POLYGON_THRESHOLD_DEG&lat=${centre.lat}&lon=${centre.lng}"
        return CityBoundary.fromReverse(get(reverse))
    }

    /** One request at a time, at least [MIN_REQUEST_GAP_MS] apart. */
    private suspend fun get(url: String): String = requestLock.withLock {
        val wait = lastRequestAt + MIN_REQUEST_GAP_MS - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "Enclose-Android/${BuildConfig.VERSION_NAME}")
            connection.setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag())
            try {
                val code = connection.responseCode
                check(code == HttpURLConnection.HTTP_OK) { "HTTP $code" }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        } finally {
            lastRequestAt = SystemClock.elapsedRealtime()
        }
    }

    private class Entry(val polygons: List<GeoPolygon>?, val fetchedAt: Long) {
        fun isStale(): Boolean = System.currentTimeMillis() - fetchedAt > RETRY_MISSING_MS
    }

    private fun readCache(key: String): Entry? {
        synchronized(memory) { if (key in memory) return Entry(memory[key], System.currentTimeMillis()) }
        val file = File(dir, "$key.json")
        if (!file.exists()) return null
        val obj = runCatching { Json.parse(file.readText()).asObject() }.getOrNull() ?: return null
        val polygons = CityBoundary.parseGeometry(obj["geometry"].asObject())
        val fetchedAt = (obj["fetchedAt"] as? Number)?.toLong() ?: 0L
        val entry = Entry(polygons, fetchedAt)
        // A remembered miss is only trusted until it goes stale.
        if (polygons != null) synchronized(memory) { memory[key] = polygons }
        return entry
    }

    private fun writeCache(key: String, polygons: List<GeoPolygon>?) {
        if (polygons != null) synchronized(memory) { memory[key] = polygons }
        runCatching {
            dir.mkdirs()
            val body = mapOf(
                "fetchedAt" to System.currentTimeMillis(),
                "geometry" to polygons?.let(CityBoundary::toGeoJson),
            )
            File(dir, "$key.json").writeText(Json.write(body))
        }.onFailure { Log.w(TAG, "Couldn't cache boundary", it) }
    }

    private fun key(city: String, country: String): String {
        val text = "${city.trim().lowercase()}|${country.trim().lowercase()}"
        return MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun encode(value: String): String = URLEncoder.encode(value.trim(), "UTF-8")

    private companion object {
        const val TAG = "CityBoundaries"
        const val BASE_URL = "https://nominatim.openstreetmap.org"
        /** Simplify outlines to ~10 m: plenty for a city, and far fewer vertices. */
        const val POLYGON_THRESHOLD_DEG = 0.0001
        const val MIN_REQUEST_GAP_MS = 1_100L
        const val TIMEOUT_MS = 15_000
        const val RETRY_MISSING_MS = 7L * 24 * 60 * 60 * 1000
    }
}
