package io.app.enclose.export

import android.content.Context
import io.app.enclose.data.BackupRepository
import io.app.enclose.data.EncloseDatabase
import io.app.enclose.data.OfflineRegionEntity
import io.app.enclose.data.ProfileEntity
import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.ProgressSteps
import io.app.enclose.data.SettingsSnapshot
import io.app.enclose.data.SyncStatus
import io.app.enclose.data.TerritoryEntity
import io.app.enclose.data.UserSettings
import io.app.enclose.data.VoidedWalkEntity
import io.app.enclose.data.VoidedWalkRepository
import io.app.enclose.data.WalkEntity
import io.app.enclose.data.WalkProgressEntity
import io.app.enclose.data.WalkProgressRepository
import io.app.enclose.geo.LatLng
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Files come from outside: cut short by a full disk, edited by hand, or not what
 * they say they are. Whatever is in one, it may be refused or read in part, but
 * it must never crash the app, then or on the next launch.
 */
@RunWith(RobolectricTestRunner::class)
class DamagedFilesTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val ring = List(12) { LatLng(35.1 + it / 700.0, 33.3 + (it * it) / 900.0) }
    private val ringJson = TerritoryEntity.ringToJson(ring)

    private val backup = Backup.encode(
        BackupData(
            createdAtEpochMs = 1_700_000_000_000L, appVersionName = "1.0", schemaVersion = 15,
            territories = List(3) {
                TerritoryEntity(
                    id = "t$it", name = "Claim \"$it\" 🌳", ringJson = ringJson, geometryJson = "[[$ringJson]]",
                    areaSqMeters = 12.5, perimeterMeters = 99.0, claimedAtEpochMs = 5L + it, colorHex = "#112233",
                    notes = "a\nb", snappedJson = ringJson, snappedAtEpochMs = 9L, syncStatus = SyncStatus.PENDING,
                )
            },
            walks = List(3) {
                WalkEntity(
                    id = "t$it", ringJson = ringJson, areaSqMeters = 12.5, perimeterMeters = 99.0,
                    distanceToStartMeters = 3.0, closedAtEpochMs = 5L, startedAtEpochMs = 1L, movingMs = 4L,
                    claimed = true, syncStatus = SyncStatus.SYNCED, trackJson = ringJson, phoneSteps = 12,
                )
            },
            profile = ProfileEntity(firstName = "Brave", lastName = "Otter", createdAtEpochMs = 1L),
            walkProgress = WalkProgressEntity(startedAtEpochMs = 3L, activityType = "WALK"),
            walkProgressPoints = ring.map { ProgressPoint(it, 7L, true, "VEHICLE") },
            walkProgressSteps = listOf(ProgressSteps("PHONE", 1L, 2L, 3)),
            offlineRegions = listOf(OfflineRegionEntity(city = "X", regionId = 1L, sizeBytes = 2L)),
            voidedWalks = listOf(
                VoidedWalkEntity(
                    id = "v", pathJson = ringJson, startedAtEpochMs = 1L, voidedAtEpochMs = 2L,
                    distanceMeters = 5.0, reason = "VEHICLE",
                ),
            ),
            settings = SettingsSnapshot(home = LatLng(35.0, 33.0), activityTypeName = "WALK"),
        ),
    )

    /** One of the ways a file goes wrong: cut, spliced, or a value swapped for another kind. */
    private fun damage(text: String, random: Random): String {
        var out = text
        repeat(1 + random.nextInt(3)) {
            if (out.length < 10) return out
            val at = random.nextInt(out.length)
            val end = (at + random.nextInt(1, 60)).coerceAtMost(out.length)
            out = when (random.nextInt(6)) {
                0 -> out.substring(0, at)
                1 -> out.removeRange(at, end)
                2 -> out.replaceRange(at, at + 1, "\"{}[]:,\\0-eE.n\u0000é".random(random).toString())
                3 -> out.substring(0, at) + out.substring(at, end) + out.substring(at)
                // Still valid JSON, holding something nobody would have written.
                4 -> replaceValue(out, random, listOf("null", "true", "[]", "{}", "\"\"", "\"x\""))
                else -> replaceValue(out, random, listOf("1e999", "-1e999", "9223372036854775807", "-1", "1e-320", "0.1"))
            }
        }
        return out
    }

    private fun replaceValue(text: String, random: Random, values: List<String>): String {
        val matches = Regex("""(?<=":)(-?[0-9.]+|true|false|null|"(?:[^"\\]|\\.)*")""").findAll(text).toList()
        if (matches.isEmpty()) return text
        return text.replaceRange(matches.random(random).range, values.random(random))
    }

    @Test
    fun `no damage to a backup can crash a restore, or the screens after it`() = runBlocking {
        val random = Random(20261226)
        var read = 0
        repeat(400) { round ->
            val text = damage(backup, random)
            val decoded = try {
                Backup.decode(text, 15)
            } catch (e: Throwable) {
                throw AssertionError("round $round: decode threw for\n$text", e)
            }
            if (decoded !is Backup.Decoded.Ok) return@repeat
            read++
            val name = "damaged-$round.db"
            val db = EncloseDatabase.open(context, name)
            try {
                BackupRepository(db, UserSettings(context)).restore(decoded.data)
                // What every screen does next. Read without the net that skips bad rows.
                db.territoryDao().all().forEach { row ->
                    val t = row.toDomain()
                    assertTrue(t.areaSqMeters.isFinite() && t.perimeterMeters.isFinite())
                    GeoExporter.toGeoJson(t)
                }
                db.walkDao().all().forEach { row ->
                    val w = row.toDomain()
                    assertTrue(w.areaSqMeters.isFinite() && w.elevationGainMeters.isFinite())
                }
                db.voidedWalkDao().all().forEach { it.toDomain() }
                db.profileDao().get()?.toDomain()?.initials
                WalkProgressRepository(db.walkProgressDao(), VoidedWalkRepository(db.voidedWalkDao())).load()
                UserSettings(context).snapshot()
                // And it can be backed up again.
                val again = BackupRepository(db, UserSettings(context)).collect("x", 1L)
                assertTrue(Backup.decode(Backup.encode(again), 15) is Backup.Decoded.Ok)
            } catch (e: Throwable) {
                throw AssertionError("round $round: restoring threw for\n$text", e)
            } finally {
                db.close()
                context.deleteDatabase(name)
            }
        }
        assertTrue("only $read of the damaged files were readable: too few to test with", read > 100)
    }

    @Test
    fun `any text at all is either JSON or refused`() {
        val random = Random(7)
        val alphabet = "{}[]\":,\\/0123456789eE+-. \n\ttruefalsn\u0000ué\uD83C".toList()
        repeat(200_000) {
            val text = String(CharArray(random.nextInt(24)) { alphabet.random(random) })
            val value = try {
                Json.parse(text)
            } catch (_: Json.JsonException) {
                return@repeat
            }
            // Whatever it read, it can write, and read back the same.
            if (!text.contains("e", ignoreCase = true)) assertEquals(text, value, Json.parse(Json.write(value)))
        }
    }

    @Test
    fun `every value survives being written and read`() {
        val random = Random(11)
        fun value(depth: Int): Any? = when (random.nextInt(if (depth > 4) 6 else 8)) {
            0 -> null
            1 -> random.nextBoolean()
            2 -> random.nextLong()
            3 -> Double.fromBits(random.nextLong()).takeIf { it.isFinite() } ?: 0.5
            4, 5 -> String(CharArray(random.nextInt(12)) { random.nextInt(0, 0xD7FF).toChar() })
            6 -> List(random.nextInt(5)) { value(depth + 1) }
            else -> (0 until random.nextInt(5)).associate { "k$it\n\"" to value(depth + 1) }
        }
        repeat(20_000) {
            val v = value(0)
            assertEquals(v, Json.parse(Json.write(v)))
        }
    }

    @Test
    fun `no damage to a GPX file can crash an import or put a point off the map`() {
        val random = Random(3)
        val gpx = buildString {
            append("<?xml version='1.0'?><gpx><trk><trkseg>")
            ring.forEach { append("<trkpt lat=\"${it.lat}\" lon='${it.lng}'><ele>12.5</ele></trkpt>\n") }
            append("</trkseg></trk><wpt lat=\"1\" lon=\"2\"/></gpx>")
        }
        assertEquals(ring, GpxImporter.parse(gpx).map { it.position })
        repeat(30_000) {
            var text = gpx
            repeat(1 + random.nextInt(4)) {
                if (text.isEmpty()) return@repeat
                val at = random.nextInt(text.length)
                text = when (random.nextInt(4)) {
                    0 -> text.substring(0, at)
                    1 -> text.removeRange(at, (at + random.nextInt(1, 40)).coerceAtMost(text.length))
                    2 -> text.replaceRange(at, at + 1, "<>\"'= /lateNIY9-".random(random).toString())
                    else -> text.substring(0, at) + listOf("NaN", "Infinity", "1e999", "<trkpt", "lat=").random(random) + text.substring(at)
                }
            }
            for (point in GpxImporter.parse(text)) {
                assertTrue(point.position.lat in -90.0..90.0 && point.position.lng in -180.0..180.0)
                assertTrue(point.elevationMeters?.isFinite() ?: true)
            }
        }
    }

    @Test(timeout = 5_000)
    fun `a large file of points with no coordinates is given up on quickly`() {
        assertTrue(GpxImporter.parse("<gpx>" + "<wpt a=\"1\"/>".repeat(150_000) + "</gpx>").isEmpty())
    }
}
