package io.app.enclose.export

import io.app.enclose.data.MapCamera
import io.app.enclose.data.OfflineRegionEntity
import io.app.enclose.data.ProfileEntity
import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.ProgressSteps
import io.app.enclose.data.SettingsSnapshot
import io.app.enclose.data.SyncStatus
import io.app.enclose.data.TerritoryEntity
import io.app.enclose.data.VoidedWalkEntity
import io.app.enclose.data.WalkEntity
import io.app.enclose.data.WalkProgressEntity
import io.app.enclose.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The backup file. What matters is not that it round-trips a fixture — it is
 * that a file written today opens on a phone running a build nobody has written
 * yet, and that a file which isn't one of ours is refused instead of half
 * restored. Both are tested here; the database half is in `BackupRepository`,
 * which needs a device.
 */
class BackupTest {

    private val schema = 13

    private fun territory(id: String) = TerritoryEntity(
        id = id,
        name = "Πλατεία \"Ομονοίας\"", // quotes and non-ascii: both go through the codec
        ringJson = """[{"lat":37.9838,"lng":23.7275},{"lat":37.9848,"lng":23.7285}]""",
        geometryJson = """[[[{"lat":37.9838,"lng":23.7275}]]]""",
        areaSqMeters = 12345.678,
        perimeterMeters = 987.65,
        claimedAtEpochMs = 1_700_000_000_000,
        colorHex = "#7B1FA2",
        notes = "line one\nline two",
        city = "Athens",
        country = "Greece",
        conqueredAtEpochMs = 1_700_000_900_000,
        conqueredById = "other-claim",
        snappedJson = """[{"lat":37.9838,"lng":23.7275}]""",
        snappedAtEpochMs = 1_700_000_500_000,
        carvedAtEpochMs = 1_700_000_700_000,
        syncStatus = SyncStatus.SYNCED,
    )

    private fun walk(id: String) = WalkEntity(
        id = id,
        ringJson = """[{"lat":37.9838,"lng":23.7275}]""",
        areaSqMeters = 100.0,
        perimeterMeters = 200.0,
        distanceToStartMeters = 3.5,
        closedAtEpochMs = 1_700_000_000_000,
        startedAtEpochMs = 1_699_999_000_000,
        elevationGainMeters = 42.5,
        movingMs = 1_234_567,
        claimed = true,
        syncStatus = SyncStatus.PENDING,
        onFootMeters = 180.5,
        bridgedMeters = 19.5,
        phoneSteps = 260,
        watchSteps = 255,
        trackJson = """[{"lat":37.9838,"lng":23.7275},{"lat":37.99,"lng":23.73}]""",
    )

    private fun full() = BackupData(
        createdAtEpochMs = 1_700_100_000_000,
        appVersionName = "1.0",
        schemaVersion = schema,
        territories = listOf(territory("t1"), territory("t2")),
        walks = listOf(walk("w1")),
        profile = ProfileEntity(
            firstName = "Wandering",
            lastName = "Fox",
            createdAtEpochMs = 1_600_000_000_000,
            isGuest = true,
        ),
        walkProgress = WalkProgressEntity(
            startedAtEpochMs = 1_700_200_000_000,
            activityType = "RUN",
            elevationGainMeters = 12.0,
            movingMs = 60_000,
        ),
        walkProgressPoints = listOf(
            // One stored before times were kept, one ordinary, one across a gap
            // with a reading: every shape a point can have.
            ProgressPoint(LatLng(37.9838, 23.7275)),
            ProgressPoint(LatLng(37.9840, 23.7277), atEpochMs = 1_700_200_003_000),
            ProgressPoint(
                LatLng(37.9842, 23.7279),
                atEpochMs = 1_700_200_600_000,
                afterGap = true,
                motion = "VEHICLE",
            ),
        ),
        walkProgressSteps = listOf(
            ProgressSteps("PHONE", 1_700_200_000_000, 1_700_200_010_000, 17),
            ProgressSteps("WATCH", 1_700_200_000_000, 1_700_200_060_000, 0),
        ),
        offlineRegions = listOf(
            OfflineRegionEntity(
                city = "Athens",
                regionId = 7,
                sizeBytes = 12_000_000,
                visitCount = 9,
                lastVisitedAtEpochMs = 1_700_000_000_000,
                completedAtEpochMs = 1_700_000_100_000,
            ),
        ),
        voidedWalks = listOf(
            VoidedWalkEntity(
                id = "v1",
                pathJson = "[{\"lat\":37.9838,\"lng\":23.7275},{\"lat\":37.985,\"lng\":23.73}]",
                startedAtEpochMs = 1_700_300_000_000,
                voidedAtEpochMs = 1_700_300_600_000,
                distanceMeters = 1_840.5,
                reason = "VEHICLE",
            ),
            VoidedWalkEntity(
                id = "v2",
                pathJson = "[{\"lat\":37.9838,\"lng\":23.7275},{\"lat\":37.99,\"lng\":23.74}]",
                startedAtEpochMs = 1_700_400_000_000,
                voidedAtEpochMs = 1_700_400_900_000,
                distanceMeters = 2_200.0,
                reason = "NOT_CLOSED",
                onFootMeters = 1_900.0,
                bridgedMeters = 300.0,
                phoneSteps = 2_700,
                watchSteps = null,
            ),
        ),
        settings = SettingsSnapshot(
            seenIntro = true,
            activityTypeName = "RUN",
            basemapStyleName = "DARK",
            territorySortName = "LARGEST",
            testMode = true,
            snapToPaths = true,
            panelCollapsed = true,
            floatingWindow = true,
            offlineStyleUrl = "https://tiles.openfreemap.org/styles/dark",
            offlinePixelRatio = 2.75f,
            camera = MapCamera(37.9838, 23.7275, 16.5, 90.0, 30.0),
            home = LatLng(37.9800, 23.7300),
        ),
    )

    private fun decodeOk(text: String): Backup.Decoded.Ok {
        val decoded = Backup.decode(text, currentSchemaVersion = schema)
        assertTrue("expected a readable backup, got $decoded", decoded is Backup.Decoded.Ok)
        return decoded as Backup.Decoded.Ok
    }

    /** The whole point of the feature: everything in, everything back out. */
    @Test
    fun `every table and every setting survives a round trip`() {
        val original = full()

        val restored = decodeOk(Backup.encode(original)).data

        assertEquals(original.territories, restored.territories)
        assertEquals(original.walks, restored.walks)
        assertEquals(original.profile, restored.profile)
        assertEquals(original.walkProgress, restored.walkProgress)
        assertEquals(original.walkProgressPoints, restored.walkProgressPoints)
        assertEquals(original.walkProgressSteps, restored.walkProgressSteps)
        assertEquals(original.offlineRegions, restored.offlineRegions)
        assertEquals(original.voidedWalks, restored.voidedWalks)
        assertEquals(original.settings, restored.settings)
        assertEquals(original.createdAtEpochMs, restored.createdAtEpochMs)
        assertEquals(original.schemaVersion, restored.schemaVersion)
    }

    /**
     * Geometry is carried as the column's own text, unparsed. If this ever
     * changes to re-encoding, a walked outline could come back subtly different,
     * which is the one thing a backup must never do.
     */
    @Test
    fun `geometry text is byte-for-byte what was stored`() {
        val original = full()

        val restored = decodeOk(Backup.encode(original)).data

        assertEquals(original.territories[0].ringJson, restored.territories[0].ringJson)
        assertEquals(original.territories[0].geometryJson, restored.territories[0].geometryJson)
        assertEquals(original.territories[0].snappedJson, restored.territories[0].snappedJson)
    }

    @Test
    fun `an empty device backs up and restores as empty`() {
        val empty = BackupData(
            createdAtEpochMs = 1L,
            appVersionName = "1.0",
            schemaVersion = schema,
        )

        val restored = decodeOk(Backup.encode(empty)).data

        assertTrue(restored.territories.isEmpty())
        assertTrue(restored.walks.isEmpty())
        assertNull(restored.profile)
        assertNull(restored.walkProgress)
        assertEquals(SettingsSnapshot(), restored.settings)
    }

    /**
     * The forward-compatibility promise: a file from an older build, missing
     * every column added since, restores with those columns at their defaults —
     * the same thing a migration would have given them.
     */
    @Test
    fun `a backup missing newer fields restores with defaults`() {
        val old = """
            {
              "formatVersion": 1,
              "schemaVersion": 5,
              "createdAtEpochMs": 1700000000000,
              "territories": [
                {"id":"t1","name":"Old claim","ringJson":"[]","geometryJson":"[]",
                 "areaSqMeters":10.0,"perimeterMeters":20.0,
                 "claimedAtEpochMs":1600000000000,"colorHex":"#2E7D4F"}
              ],
              "walks": [{"id":"w1","ringJson":"[]","closedAtEpochMs":1600000000000}]
            }
        """.trimIndent()

        val data = decodeOk(old).data

        val t = data.territories.single()
        assertEquals("", t.city)
        assertEquals("", t.country)
        assertEquals("", t.snappedJson)
        assertNull(t.conqueredAtEpochMs)
        assertNull(t.carvedAtEpochMs)
        // An unstated status restores as PENDING, never as already-uploaded.
        assertEquals(SyncStatus.PENDING, t.syncStatus)
        // A walk with no recorded start time keeps having none — 0 would draw it
        // as having begun in 1970.
        assertNull(data.walks.single().startedAtEpochMs)
        assertNull(data.walks.single().movingMs)
        // Walked before stretches were judged: no split at all, rather than a
        // zero that would say none of it was on foot.
        assertNull(data.walks.single().onFootMeters)
        assertNull(data.walks.single().bridgedMeters)
        assertNull(data.walks.single().phoneSteps)
        assertNull(data.walks.single().trackJson)
        // Written before voided walks were kept: there are none, not an error.
        assertTrue(data.voidedWalks.isEmpty())
        assertEquals(SettingsSnapshot(), data.settings)
    }

    @Test
    fun `a backup from a newer database restores with a note`() {
        val text = Backup.encode(full().copy(schemaVersion = schema + 3))

        val ok = decodeOk(text)

        assertEquals(
            "a newer schema has to be said out loud",
            Backup.NewerSchema(fileSchema = schema + 3, currentSchema = schema),
            ok.newerSchema,
        )
        assertEquals(2, ok.data.territories.size)
    }

    /** Half-restoring a shape nobody has seen is worse than not restoring it. */
    @Test
    fun `a newer format version is refused`() {
        val text = Backup.encode(full()).replace(
            "\"formatVersion\":${Backup.FORMAT_VERSION}",
            "\"formatVersion\":${Backup.FORMAT_VERSION + 1}",
        )

        val decoded = Backup.decode(text, currentSchemaVersion = schema)

        assertTrue(decoded is Backup.Decoded.Failed)
        assertEquals(
            Backup.Problem.NewerFormat(Backup.FORMAT_VERSION + 1, Backup.FORMAT_VERSION),
            (decoded as Backup.Decoded.Failed).problem,
        )
    }

    @Test
    fun `files that are not backups are refused, not half read`() {
        val notBackups = listOf(
            "" to "empty",
            "not json at all" to "prose",
            """{"tracks":[]}""" to "some other app's JSON",
            "[1,2,3]" to "a JSON array",
            """<?xml version="1.0"?><gpx/>""" to "a GPX file",
        )

        notBackups.forEach { (text, what) ->
            val decoded = Backup.decode(text, currentSchemaVersion = schema)
            assertTrue("$what should be refused", decoded is Backup.Decoded.Failed)
        }
    }

    @Test
    fun `the walk in progress keeps its points in walked order`() {
        val original = full()

        val restored = decodeOk(Backup.encode(original)).data

        assertEquals(original.walkProgressPoints, restored.walkProgressPoints)
        assertEquals(3, restored.walkProgressPoints.size)
        assertEquals(37.9838, restored.walkProgressPoints.first().position.lat, 1e-9)
        assertEquals(37.9842, restored.walkProgressPoints.last().position.lat, 1e-9)
    }

    /**
     * Position first and trailing defaults left off, so an ordinary point is
     * still the `[lat,lng]` pair an older build reads — a file written now
     * opens there with its path intact — and the longest list in the file
     * doesn't grow a `false,null` per fix.
     */
    @Test
    fun `a point with nothing extra is written as a bare pair`() {
        val text = Backup.encode(full())

        assertTrue(text.contains("[37.9838,23.7275]"))
        assertTrue(text.contains("[37.984,23.7277,1700200003000]"))
        assertTrue(text.contains("[37.9842,23.7279,1700200600000,true,\"VEHICLE\"]"))
    }

    /** A file from before times were kept: its points have no clock, as the migration gave the same rows. */
    @Test
    fun `a pair from an older file restores with no time, no gap and no reading`() {
        val text = """
            {"formatVersion":1,"schemaVersion":14,
             "walkInProgress":{"startedAtEpochMs":1,"activityType":"WALK","points":[[1.0,2.0]]}}
        """.trimIndent()

        val point = decodeOk(text).data.walkProgressPoints.single()

        assertNull(point.atEpochMs)
        assertFalse(point.afterGap)
        assertNull(point.motion)
        // And no steps list at all reads as none.
        assertTrue(decodeOk(text).data.walkProgressSteps.isEmpty())
    }

    /** A count that can't be placed on the walk is left out, never put at 1970. */
    @Test
    fun `a step report missing its span is left out`() {
        val text = """
            {"formatVersion":1,"schemaVersion":15,
             "walkInProgress":{"startedAtEpochMs":1,"activityType":"WALK","points":[],
               "steps":[{"source":"PHONE","fromEpochMs":10,"toEpochMs":20,"steps":5},
                        {"source":"PHONE","toEpochMs":30,"steps":5},
                        {"source":"WATCH","fromEpochMs":10,"toEpochMs":40,"steps":9}]}}
        """.trimIndent()

        val steps = decodeOk(text).data.walkProgressSteps

        assertEquals(
            listOf(ProgressSteps("PHONE", 10, 20, 5), ProgressSteps("WATCH", 10, 40, 9)),
            steps,
        )
    }

    /** A truncated or malformed point is dropped; it can't shift the rest along. */
    @Test
    fun `a malformed progress point is skipped rather than shifting the path`() {
        val text = """
            {"formatVersion":1,"schemaVersion":12,
             "walkInProgress":{"startedAtEpochMs":1,"activityType":"WALK",
               "points":[[1.0,2.0],[3.0],"nonsense",[5.0,6.0]]}}
        """.trimIndent()

        val data = decodeOk(text).data

        assertEquals(
            listOf(ProgressPoint(LatLng(1.0, 2.0)), ProgressPoint(LatLng(5.0, 6.0))),
            data.walkProgressPoints,
        )
    }

    /**
     * The one setting that sends anything off the device. It has to survive in
     * both directions — a restore must neither turn it on for somebody who had
     * it off, nor turn it off for somebody relying on it.
     */
    @Test
    fun `snapToPaths is carried faithfully both ways`() {
        val on = full().copy(settings = SettingsSnapshot(snapToPaths = true))
        val off = full().copy(settings = SettingsSnapshot(snapToPaths = false))

        assertTrue(decodeOk(Backup.encode(on)).data.settings.snapToPaths)
        assertTrue(!decodeOk(Backup.encode(off)).data.settings.snapToPaths)
    }

    @Test
    fun `cityOutlines is carried faithfully both ways`() {
        // Sends data off the device, like snapToPaths: a restore must keep it as it was.
        val on = full().copy(settings = SettingsSnapshot(cityOutlines = true))
        val off = full().copy(settings = SettingsSnapshot(cityOutlines = false))

        assertTrue(decodeOk(Backup.encode(on)).data.settings.cityOutlines)
        assertFalse(decodeOk(Backup.encode(off)).data.settings.cityOutlines)
    }

    @Test
    fun `a backup from before city outlines restores with them off`() {
        val old = Backup.encode(full()).replace("\"cityOutlines\":false,", "")

        assertFalse(decodeOk(old).data.settings.cityOutlines)
    }

    @Test
    fun `the suggested filename is dated and sorts`() {
        val name = Backup.fileName(1_700_000_000_000)

        assertTrue(name.startsWith("enclose-backup-"))
        assertTrue(name.endsWith(".json"))
        assertTrue(Backup.fileName(1_700_000_000_000) < Backup.fileName(1_800_000_000_000))
    }

    @Test
    fun `a corrupt file is refused with something a person can act on`() {
        val truncated = Backup.encode(full()).take(200)

        val decoded = Backup.decode(truncated, currentSchemaVersion = schema)

        assertTrue(decoded is Backup.Decoded.Failed)
        assertEquals(Backup.Problem.NotJson, (decoded as Backup.Decoded.Failed).problem)
    }

    // --- damaged geometry (ENC-SEC-001) ---------------------------------------
    //
    // Shapes travel as JSON text inside the file and are parsed on every read of
    // the claims. A damaged one restored would throw in the Flow every screen
    // collects — a crash on every launch — so decode must keep it out.

    private fun decodeOk(data: BackupData): BackupData {
        val decoded = Backup.decode(Backup.encode(data), currentSchemaVersion = schema)
        assertTrue(decoded is Backup.Decoded.Ok)
        return (decoded as Backup.Decoded.Ok).data
    }

    @Test
    fun `a claim whose ring can't be read is left out and counted`() {
        val data = full().copy(territories = listOf(territory("good"), territory("bad").copy(ringJson = "x")))

        val restored = decodeOk(data)

        assertEquals(listOf("good"), restored.territories.map { it.id })
        assertEquals(1, restored.damagedRowsSkipped)
    }

    @Test
    fun `a ring with a point that isn't a number is damaged`() {
        val data = full().copy(
            territories = listOf(territory("bad").copy(ringJson = """[{"lat":"a","lng":23.7}]""")),
        )

        assertTrue(decodeOk(data).territories.isEmpty())
    }

    @Test
    fun `a coordinate out of range is damaged`() {
        // MapLibre's LatLng throws on a latitude past 90, so this is a crash too.
        val data = full().copy(
            territories = listOf(territory("bad").copy(ringJson = """[{"lat":91.0,"lng":23.7}]""")),
        )

        assertEquals(1, decodeOk(data).damagedRowsSkipped)
    }

    @Test
    fun `a damaged derived shape is dropped but the claim is kept`() {
        val data = full().copy(
            territories = listOf(territory("t").copy(geometryJson = "{oops", snappedJson = "[1,2]")),
        )

        val t = decodeOk(data).territories.single()

        assertEquals("[]", t.geometryJson)
        assertEquals("", t.snappedJson)
        assertNull(t.snappedAtEpochMs)
        assertEquals(territory("t").ringJson, t.ringJson)
        assertEquals(0, decodeOk(data).damagedRowsSkipped)
    }

    @Test
    fun `a walk whose loop can't be read is left out, a damaged track only dropped`() {
        val data = full().copy(
            walks = listOf(
                walk("bad").copy(ringJson = "[{]"),
                walk("track").copy(trackJson = "not json"),
            ),
        )

        val restored = decodeOk(data)

        assertEquals(listOf("track"), restored.walks.map { it.id })
        assertNull(restored.walks.single().trackJson)
        assertEquals(1, restored.damagedRowsSkipped)
    }

    @Test
    fun `a kept walk whose path can't be read is left out`() {
        val data = full().copy(
            voidedWalks = full().voidedWalks + full().voidedWalks.first().copy(id = "bad", pathJson = "null"),
        )

        val restored = decodeOk(data)

        assertFalse(restored.voidedWalks.any { it.id == "bad" })
        assertEquals(1, restored.damagedRowsSkipped)
    }

    @Test
    fun `a sound backup skips nothing`() {
        assertEquals(0, decodeOk(full()).damagedRowsSkipped)
    }

    // --- fields typed in elsewhere (ENC-SEC-003) --------------------------------

    @Test
    fun `a colour that isn't one the app writes falls back to the default`() {
        listOf("red", "#12345", "#1234567", "#GGGGGG", "", "javascript:alert(1)").forEach { bad ->
            val data = full().copy(territories = listOf(territory("t").copy(colorHex = bad)))

            assertEquals(bad, io.app.enclose.data.Territory.DEFAULT_COLOR, decodeOk(data).territories.single().colorHex)
        }
    }

    @Test
    fun `a colour the app writes is kept`() {
        val data = full().copy(territories = listOf(territory("t").copy(colorHex = "#1e88e5")))

        assertEquals("#1e88e5", decodeOk(data).territories.single().colorHex)
    }

    @Test
    fun `huge names and notes are cut down`() {
        val data = full().copy(
            territories = listOf(territory("t").copy(name = "n".repeat(5_000), notes = "x".repeat(1_000_000))),
        )

        val t = decodeOk(data).territories.single()
        assertEquals(200, t.name.length)
        assertEquals(10_000, t.notes.length)
    }
}
