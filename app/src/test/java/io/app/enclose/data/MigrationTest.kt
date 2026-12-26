package io.app.enclose.data

import android.content.Context
import io.app.enclose.geo.Geo
import io.app.enclose.geo.LatLng
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * An update must never cost anyone a walk. Every version with an exported schema
 * is built, filled with rows as that version wrote them, and opened by the real
 * migrations — which also makes Room check the result against today's schema.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    private val ring = listOf(
        LatLng(35.1450123456789, 33.3400987654321),
        LatLng(35.1450123456789, 33.3450987654321),
        LatLng(35.1490123456789, 33.3450987654321),
        LatLng(35.1490123456789, 33.3400987654321),
    )
    private val ringJson = TerritoryEntity.ringToJson(ring)
    private val wholeShape = "[[$ringJson]]"
    private val cutShape = "[[${TerritoryEntity.ringToJson(ring.take(3))}]]"
    private val area = Geo.polygonAreaSqMeters(ring)

    private fun claim(id: String, vararg over: Pair<String, Any?>) = mapOf(
        "id" to id,
        "name" to "Ντόπιο \"πάρκο\" 🌳",
        "ringJson" to ringJson,
        "geometryJson" to wholeShape,
        "areaSqMeters" to area,
        "perimeterMeters" to 1800.5,
        "claimedAtEpochMs" to 1_700_000_000_123L,
        "colorHex" to "#112233",
        "notes" to "line one\nline two",
        "city" to "Strovolos",
        "country" to "Cyprus",
        "snappedJson" to "",
        "syncStatus" to "SYNCED",
    ) + over

    private fun walk(id: String) = mapOf(
        "id" to id,
        "ringJson" to ringJson,
        "areaSqMeters" to area,
        "perimeterMeters" to 1800.5,
        "distanceToStartMeters" to 4.25,
        "closedAtEpochMs" to 1_700_000_000_123L,
        "startedAtEpochMs" to 1_699_999_000_000L,
        "elevationGainMeters" to 31.5,
        "movingMs" to 900_000L,
        "claimed" to true,
        "syncStatus" to "PENDING",
    )

    private fun fill(version: Int, db: android.database.sqlite.SQLiteDatabase) {
        fun put(table: String, values: Map<String, Any?>) = OldDatabase.insert(db, version, table, values)
        put("territories", claim("whole"))
        put("territories", claim("cut", "geometryJson" to cutShape, "areaSqMeters" to area / 2))
        put(
            "territories",
            claim(
                "conquered", "geometryJson" to "[]", "areaSqMeters" to 0.0,
                "conqueredAtEpochMs" to 5L, "conqueredById" to "whole",
            ),
        )
        put("territories", claim("damaged", "ringJson" to "not json", "geometryJson" to "{"))
        put("walks", walk("whole"))
        put("walks", walk("unclaimed") + ("claimed" to false))
        put(
            "profile",
            mapOf(
                "id" to "me", "firstName" to "Brave", "lastName" to "Otter",
                "createdAtEpochMs" to 42L, "isGuest" to true,
            ),
        )
        put(
            "walk_progress",
            mapOf(
                "id" to "current", "startedAtEpochMs" to 77L, "activityType" to "WALK",
                "elevationGainMeters" to 2.5, "movingMs" to 1234L,
            ),
        )
        ring.forEach {
            put("walk_progress_points", mapOf("lat" to it.lat, "lng" to it.lng, "afterGap" to false))
        }
        put(
            "offline_regions",
            mapOf(
                "city" to "Strovolos", "regionId" to 9L, "sizeBytes" to 100L, "visitCount" to 3,
                "lastVisitedAtEpochMs" to 8L, "completedAtEpochMs" to null,
            ),
        )
        put(
            "voided_walks",
            mapOf(
                "id" to "kept", "pathJson" to ringJson, "startedAtEpochMs" to 1L,
                "voidedAtEpochMs" to 2L, "distanceMeters" to 900.0, "reason" to "VEHICLE",
            ),
        )
    }

    /** Opens a database from [version] with [fill]ed rows, and closes it after [check]. */
    private fun migrated(
        version: Int,
        fill: (android.database.sqlite.SQLiteDatabase) -> Unit = { fill(version, it) },
        check: suspend (EncloseDatabase) -> Unit,
    ) {
        val name = "from-$version.db"
        OldDatabase.create(context, name, version, fill)
        val db = EncloseDatabase.open(context, name)
        try {
            runBlocking { check(db) }
        } finally {
            db.close()
        }
    }

    @Test
    fun `there is a schema for every version, up to today's`() {
        assertEquals((6..15).toList(), OldDatabase.versions)
        migrated(15) { assertEquals(15, it.openHelper.readableDatabase.version) }
    }

    @Test
    fun `every claim and walk survives an update from every version`() {
        for (version in OldDatabase.versions) migrated(version) { db ->
            val claims = db.territoryDao().all().associateBy { it.id }
            assertEquals("v$version", setOf("whole", "cut", "conquered", "damaged"), claims.keys)
            for (id in listOf("whole", "cut", "conquered")) {
                val claim = claims.getValue(id)
                assertEquals("v$version $id", ringJson, claim.ringJson)
                assertEquals("v$version $id", "Ντόπιο \"πάρκο\" 🌳", claim.name)
                assertEquals("v$version $id", "line one\nline two", claim.notes)
                assertEquals("v$version $id", 1_700_000_000_123L, claim.claimedAtEpochMs)
                assertEquals("v$version $id", "Strovolos", claim.city)
                assertEquals("v$version $id", ring, claim.toDomain().ring)
            }

            val walks = db.walkDao().all().associateBy { it.id }
            assertEquals("v$version", setOf("whole", "unclaimed"), walks.keys)
            assertTrue(walks.getValue("whole").claimed)
            assertTrue(!walks.getValue("unclaimed").claimed)
            assertEquals("v$version", ring, walks.getValue("whole").toDomain().ring)
            assertEquals("v$version", 4.25, walks.getValue("whole").distanceToStartMeters, 0.0)

            val profile = db.profileDao().get()
            assertEquals("v$version", "Brave Otter", profile?.toDomain()?.displayName)
            assertEquals("v$version", 42L, profile?.createdAtEpochMs)
        }
    }

    @Test
    fun `claims cut by older versions get their walked shape back, others aren't touched`() {
        for (version in OldDatabase.versions.filter { it < 14 }) migrated(version) { db ->
            val claims = db.territoryDao().all().associateBy { it.id }
            for (id in listOf("cut", "conquered")) {
                val claim = claims.getValue(id)
                assertEquals("v$version $id", listOf(listOf(ring)), claim.toDomain().polygons)
                assertEquals("v$version $id", area, claim.areaSqMeters, 1e-6)
                assertEquals("v$version $id", SyncStatus.PENDING, claim.syncStatus)
                assertNull(claim.conqueredAtEpochMs)
                assertNull(claim.conqueredById)
                assertNull(claim.carvedAtEpochMs)
            }
            assertEquals("v$version", SyncStatus.SYNCED, claims.getValue("whole").syncStatus)
        }
    }

    @Test
    fun `a claim that can't be read is kept as it was, and hides nothing else`() {
        for (version in OldDatabase.versions) migrated(version) { db ->
            assertEquals("not json", db.territoryDao().all().single { it.id == "damaged" }.ringJson)
            val shown = TerritoryRepository(db.territoryDao()).territories.first().map { it.id }
            assertEquals("v$version", setOf("whole", "cut", "conquered"), shown.toSet())
        }
    }

    @Test
    fun `a walk in progress is still there after an update`() {
        for (version in OldDatabase.versions.filter { it >= 8 }) migrated(version) { db ->
            val walk = WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao())).load()
            assertNotNull("v$version", walk)
            assertEquals("v$version", ring, walk!!.path)
            assertEquals("v$version", 77L, walk.startedAtEpochMs)
            assertEquals("v$version", if (version >= 9) 2.5 else 0.0, walk.elevationGainMeters, 0.0)
            assertEquals("v$version", if (version >= 10) 1234L else 0L, walk.movingMs)
            assertTrue(walk.points.all { it.atEpochMs == null && !it.afterGap && it.motion == null })
            assertTrue(walk.steps.isEmpty())
        }
    }

    @Test
    fun `what older versions never measured reads as unknown, not as zero`() {
        migrated(8) { db ->
            val walk = db.walkDao().all().first { it.id == "whole" }.toDomain()
            assertNull(walk.startedAtEpochMs)
            assertNull(walk.movingMs)
            assertNull(walk.onFootMeters)
            assertNull(walk.phoneSteps)
            assertNull(walk.track)
            assertEquals(0.0, walk.elevationGainMeters, 0.0)
        }
        migrated(13) { db ->
            val kept = VoidedWalkRepository(db.voidedWalkDao()).voidedWalks.first().single()
            assertEquals(ring, kept.path)
            assertEquals(VoidedWalk.Reason.VEHICLE, kept.reason)
            assertNull(kept.onFootMeters)
            assertEquals(3, db.offlineRegionDao().all().single().visitCount)
        }
    }

    @Test
    fun `an empty database updates from every version`() {
        for (version in OldDatabase.versions) migrated(version, fill = {}) { db ->
            assertTrue(db.territoryDao().all().isEmpty())
            assertNull(WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao())).load())
        }
    }

    @Test
    fun `a cut claim with a very long route is put back whole`() {
        val long = List(60_000) { LatLng(35.0 + it * 1.23456789e-6, 33.0 + (it % 1000) * 1.23456789e-6) }
        val json = TerritoryEntity.ringToJson(long)
        migrated(
            13,
            fill = { db ->
                OldDatabase.insert(
                    db, 13, "territories",
                    claim("long", "ringJson" to json, "geometryJson" to cutShape, "conqueredAtEpochMs" to 5L),
                )
            },
        ) { db ->
            val claim = db.territoryDao().all().single().toDomain()
            assertEquals(long, claim.ring)
            assertEquals(listOf(listOf(long)), claim.polygons)
        }
    }
}
