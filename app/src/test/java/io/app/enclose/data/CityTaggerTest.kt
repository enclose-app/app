package io.app.enclose.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import io.app.enclose.geo.CityResolver
import io.app.enclose.geo.LatLng
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Names every place north of the equator, and knows nothing about the sea south of it. */
@Implements(Geocoder::class)
class SeaBlindGeocoder {
    @Implementation
    fun getFromLocation(lat: Double, lng: Double, max: Int, listener: Geocoder.GeocodeListener) {
        val found = if (lat < 0) {
            mutableListOf()
        } else {
            mutableListOf(Address(Locale.US).apply { locality = "Town"; countryName = "Cyprus" })
        }
        listener.onGeocode(found)
    }

    companion object {
        @JvmStatic
        @Implementation
        fun isPresent(): Boolean = true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [SeaBlindGeocoder::class])
class CityTaggerTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var db: EncloseDatabase
    private lateinit var repository: TerritoryRepository

    @Before
    fun open() {
        db = EncloseDatabase.open(context, "tagger.db")
        repository = TerritoryRepository(db.territoryDao())
    }

    @After
    fun close() {
        db.close()
        context.deleteDatabase("tagger.db")
    }

    private suspend fun claimAt(id: String, lat: Double, at: Long) {
        val ring = listOf(LatLng(lat, 33.0), LatLng(lat, 33.01), LatLng(lat + 0.01, 33.01))
        repository.claim(
            Territory(
                id = id, name = id, ring = ring, polygons = Territory.polygonsFromRing(ring),
                areaSqMeters = 1.0, perimeterMeters = 1.0, claimedAtEpochMs = at,
                colorHex = "#112233", syncStatus = SyncStatus.SYNCED,
            ),
        )
    }

    @Test
    fun `claims with no name to find don't stop the rest from being named`() = runBlocking {
        repeat(3) { claimAt("sea$it", -10.0 - it, at = it.toLong()) }
        claimAt("town", 35.0, at = 100L)
        val tagger = CityTagger(repository, CityResolver(context))
        repeat(25) { tagger.backfill() }
        val rows = db.territoryDao().all().associateBy { it.id }
        assertEquals("Town", rows.getValue("town").city)
        assertEquals("Cyprus", rows.getValue("town").country)
        // Named locally: nothing for a backend to hear about.
        assertEquals(SyncStatus.SYNCED, rows.getValue("town").syncStatus)
        assertEquals("", rows.getValue("sea0").city)
    }
}
