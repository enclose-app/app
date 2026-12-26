package io.app.enclose.data

import android.content.Context
import io.app.enclose.export.Backup
import io.app.enclose.export.BackupData
import io.app.enclose.geo.Geo
import io.app.enclose.geo.LatLng
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The real database, asked to cope with what real phones and files do to it. */
@RunWith(RobolectricTestRunner::class)
class StorageRobustnessTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var db: EncloseDatabase

    @Before
    fun open() {
        db = EncloseDatabase.open(context, "robust.db")
    }

    @After
    fun close() {
        db.close()
        context.deleteDatabase("robust.db")
    }

    private fun loop(points: Int, seed: Double = 0.0): List<LatLng> = List(points) { i ->
        val a = 2 * Math.PI * i / points
        LatLng(35.1450123456 + seed + 0.2 * cos(a), 33.3400987654 + 0.2 * sin(a))
    }

    private fun claim(id: String, ring: List<LatLng> = loop(20)) = Territory(
        id = id, name = "Claim $id", ring = ring, polygons = Territory.polygonsFromRing(ring),
        areaSqMeters = Geo.polygonAreaSqMeters(ring), perimeterMeters = Geo.pathLengthMeters(ring),
        claimedAtEpochMs = 1_000L, colorHex = "#112233", syncStatus = SyncStatus.PENDING,
    )

    @Test
    fun `a very long imported route doesn't take the other claims down with it`() = runBlocking {
        val repository = TerritoryRepository(db.territoryDao())
        repository.claim(claim("small"))
        repository.claim(claim("huge", loop(60_000)))
        val shown = repository.territories.first()
        assertEquals(setOf("small", "huge"), shown.map { it.id }.toSet())
        assertEquals(60_000, shown.single { it.id == "huge" }.ring.size)
    }

    @Test
    fun `a very long walk can still be read back and backed up`() = runBlocking {
        val ring = loop(40_000)
        val walks = WalkRepository(db.walkDao())
        walks.saveClosed(
            Walk(
                id = "w", ring = ring, areaSqMeters = 1.0, perimeterMeters = 1.0, distanceToStartMeters = 1.0,
                closedAtEpochMs = 5L, startedAtEpochMs = 1L, elevationGainMeters = 0.0, movingMs = 1L,
                claimed = false, syncStatus = SyncStatus.PENDING, track = ring,
            ),
        )
        assertEquals(40_000, walks.walks.first().single().ring.size)
        val data = BackupRepository(db, UserSettings(context)).collect("test", 1L)
        assertEquals(1, data.walks.size)
    }

    @Test
    fun `a sync status from a newer version hides nothing`() = runBlocking {
        val repository = TerritoryRepository(db.territoryDao())
        repository.claim(claim("a"))
        db.openHelper.writableDatabase.execSQL("UPDATE territories SET syncStatus = 'UPLOADING'")
        assertEquals(SyncStatus.PENDING, repository.territories.first().single().syncStatus)
    }

    @Test
    fun `every claim in a file is restored, even ones that lost their id`() = runBlocking {
        val json = """{"formatVersion":1,"schemaVersion":15,"territories":[
            ${(1..3).joinToString { """{"name":"n$it","claimedAtEpochMs":$it,"ringJson":"${TerritoryEntity.ringToJson(loop(5, it / 10.0)).replace("\"", "\\\"")}"}""" }}
        ]}"""
        val data = (Backup.decode(json, 15) as Backup.Decoded.Ok).data
        val report = BackupRepository(db, UserSettings(context)).restore(data)
        assertEquals(3, report.territoriesAdded)
        assertEquals(3, db.territoryDao().all().size)
        // Restoring the same file again replaces them rather than adding copies.
        BackupRepository(db, UserSettings(context)).restore((Backup.decode(json, 15) as Backup.Decoded.Ok).data)
        assertEquals(3, db.territoryDao().all().size)
    }

    @Test
    fun `the profile and the unfinished walk are restored whatever id the file gives them`() = runBlocking {
        val data = (Backup.decode(
            """{"formatVersion":1,"schemaVersion":15,
               "profile":{"id":"someone","firstName":"Brave","lastName":"Otter"},
               "walkInProgress":{"id":"other","startedAtEpochMs":5,"activityType":"WALK","points":[[35.1,33.3],[35.2,33.3]]}}""",
            15,
        ) as Backup.Decoded.Ok).data
        BackupRepository(db, UserSettings(context)).restore(data)
        assertEquals("Brave", db.profileDao().get()?.firstName)
        assertNotNull(WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao())).load())
    }

    @Test
    fun `numbers no walk could have are left out of a restore`() {
        val data = (Backup.decode(
            """{"formatVersion":1,"schemaVersion":15,
               "territories":[{"id":"a","ringJson":"[]","areaSqMeters":1e999,"perimeterMeters":-1e999}],
               "walkInProgress":{"startedAtEpochMs":5,"points":[[35.1,33.3],[1e999,33.3],[935.0,33.3],[35.2,33.3]]}}""",
            15,
        ) as Backup.Decoded.Ok).data
        assertTrue(data.territories.single().areaSqMeters.isFinite())
        assertTrue(data.territories.single().perimeterMeters.isFinite())
        assertEquals(listOf(35.1, 35.2), data.walkProgressPoints.map { it.position.lat })
    }

    @Test
    fun `starting a new walk keeps one that was interrupted and never resumed`() = runBlocking {
        val path = loop(50)
        val progress = WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao()))
        progress.begin(100L, "WALK")
        progress.append(path.map { ProgressPoint(it, atEpochMs = 100L) })
        // The phone restarts; nothing resumes the walk; Start is pressed.
        progress.begin(9_000L, "WALK")
        val kept = VoidedWalkRepository(db.voidedWalkDao()).voidedWalks.first()
        assertEquals("the interrupted walk", listOf(path), kept.map { it.path })
        assertEquals(100L, kept.single().startedAtEpochMs)
    }

    @Test
    fun `everything survives a backup, a wiped phone and a restore`() = runBlocking {
        val settings = UserSettings(context).apply { home = LatLng(35.123456789012, 33.0); snapToPaths = true }
        TerritoryRepository(db.territoryDao()).claim(claim("a").copy(notes = "n \"q\" \n 🌳", city = "Λευκωσία"))
        WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao())).apply {
            begin(7L, "WALK")
            append(listOf(ProgressPoint(LatLng(35.1, 33.1), 7L), ProgressPoint(LatLng(35.2, 33.1), 9L, true, "VEHICLE")))
            appendSteps(listOf(ProgressSteps("PHONE", 7L, 9L, 12)))
            setTotals(3.5, 2L)
        }
        ProfileRepository(db.profileDao()).profile.first()
        val before = BackupRepository(db, settings).collect("test", 1L)
        val file = Backup.encode(before)

        withContext(Dispatchers.IO) { db.clearAllTables() }
        settings.restore(SettingsSnapshot())
        BackupRepository(db, settings).restore((Backup.decode(file, 15) as Backup.Decoded.Ok).data)

        assertEquals(before, BackupRepository(db, settings).collect("test", 1L))
    }

    @Test
    fun `a restore never replaces the walk being recorded, nor deletes a claim`() = runBlocking {
        TerritoryRepository(db.territoryDao()).claim(claim("mine"))
        val progress = WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao()))
        progress.begin(1L, "WALK")
        progress.append(listOf(ProgressPoint(LatLng(1.0, 1.0))))
        val report = BackupRepository(db, UserSettings(context)).restore(
            BackupData(
                createdAtEpochMs = 1L, appVersionName = "x", schemaVersion = 15,
                territories = listOf(TerritoryEntity.fromDomain(claim("theirs"))),
                walkProgress = WalkProgressEntity(startedAtEpochMs = 99L, activityType = "WALK"),
                walkProgressPoints = listOf(ProgressPoint(LatLng(2.0, 2.0))),
            ),
        )
        assertTrue(report.walkInProgressSkipped)
        assertEquals(1L, progress.load()?.startedAtEpochMs)
        assertEquals(setOf("mine", "theirs"), db.territoryDao().allIds().toSet())
    }
}
