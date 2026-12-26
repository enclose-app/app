package io.app.enclose.export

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
import io.app.enclose.data.MapCamera
import io.app.enclose.geo.LatLng
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Everything the app holds, in one value: every claim, every closed walk,
 * every walk kept without a claim, the profile, the walk being recorded right
 * now, the cached map regions, and every remembered preference.
 *
 * "All data" is the requirement, so this is checked against the database rather
 * than against memory: it carries one field per table in
 * [io.app.enclose.data.EncloseDatabase] plus [SettingsSnapshot] for the
 * preferences file, which is the only other place anything is kept.
 */
data class BackupData(
    val createdAtEpochMs: Long,
    /** The app that wrote it, for a human reading the file — never branched on. */
    val appVersionName: String,
    /** The Room schema the rows came out of. See [Backup.decode]. */
    val schemaVersion: Int,
    val territories: List<TerritoryEntity> = emptyList(),
    val walks: List<WalkEntity> = emptyList(),
    val profile: ProfileEntity? = null,
    val walkProgress: WalkProgressEntity? = null,
    /**
     * The in-progress walk's path, in walked order, with the evidence each point
     * is judged on.
     *
     * No `seq`: it is an autoincrement rowid, local to the database it came
     * from, and re-inserting one would collide with a sequence this device is
     * still using. Order is the only thing about it that means anything, and a
     * list keeps that. The same goes for [walkProgressSteps].
     */
    val walkProgressPoints: List<ProgressPoint> = emptyList(),
    /** The in-progress walk's step counts, in the order they were reported. */
    val walkProgressSteps: List<ProgressSteps> = emptyList(),
    val offlineRegions: List<OfflineRegionEntity> = emptyList(),
    /** Walks kept without a claim, including the ones the old anti-cheat ended. */
    val voidedWalks: List<VoidedWalkEntity> = emptyList(),
    val settings: SettingsSnapshot = SettingsSnapshot(),
    /**
     * Claims and walks in the file whose shape couldn't be read, left out
     * rather than restored to crash every screen that draws them. See
     * [BackupGeometry].
     */
    val damagedRowsSkipped: Int = 0,
) {
    /** Rows that represent walking — what the headline count is about. */
    val walkedRowCount: Int get() = territories.size + walks.size + voidedWalks.size
}

/**
 * The backup file format: one JSON document holding every table and every
 * setting, written and read by pure code so both halves are testable.
 *
 * **Columns are carried verbatim, including the geometry blobs.** A territory's
 * ring is already a JSON string in the database and it stays a JSON string here,
 * escaped inside the file rather than re-encoded as structure. It makes the file
 * uglier and it is deliberate: re-encoding geometry on the way out and back is
 * an opportunity for a walked outline to come back subtly different, and nothing
 * about a backup is worth that. What goes in the file is what was in the column.
 *
 * **Every field is read with a default** ([str], [long], [double] and friends),
 * so a file written by an older version restores into a newer schema — a column
 * added since simply takes the same default a migration would have given it.
 */
object Backup {

    /**
     * The envelope version. Bumped only when the *shape* of the document changes
     * in a way an older reader would misread; adding a field does not qualify,
     * because every reader defaults what it doesn't find.
     */
    const val FORMAT_VERSION = 1

    const val MIME_TYPE = "application/json"

    private const val KEY_FORMAT = "formatVersion"
    private const val KEY_SCHEMA = "schemaVersion"
    private const val KEY_CREATED = "createdAtEpochMs"
    private const val KEY_APP = "appVersionName"
    private const val KEY_TERRITORIES = "territories"
    private const val KEY_WALKS = "walks"
    private const val KEY_PROFILE = "profile"
    private const val KEY_PROGRESS = "walkInProgress"
    private const val KEY_PROGRESS_POINTS = "points"
    private const val KEY_PROGRESS_STEPS = "steps"
    private const val KEY_OFFLINE = "offlineRegions"
    private const val KEY_VOIDED = "voidedWalks"
    private const val KEY_SETTINGS = "settings"

    /** What [decode] made of a file the user picked. */
    sealed interface Decoded {

        /**
         * A readable backup. [newerSchema] is non-null when the file came from a
         * newer database than this build knows — it restored, but anything this
         * build has no column for was dropped, and that has to be said out loud.
         */
        data class Ok(val data: BackupData, val newerSchema: NewerSchema? = null) : Decoded

        /** Nothing usable, and why. The UI words it — this file carries no text. */
        data class Failed(val problem: Problem) : Decoded
    }

    /** The file's database version, and this build's. */
    data class NewerSchema(val fileSchema: Int, val currentSchema: Int)

    /** Why a file was refused. */
    sealed interface Problem {
        /** Not JSON at all. */
        data object NotJson : Problem

        /** JSON, but not an object — some other file entirely. */
        data object NotABackup : Problem

        /** A JSON object with no format version: another app's JSON. */
        data object NoFormatVersion : Problem

        /** Written by a newer Enclose in a shape this build can't read. */
        data class NewerFormat(val fileFormat: Int, val supportedFormat: Int) : Problem
    }

    /**
     * A suggested filename, dated so a folder of backups sorts and reads in the
     * order they were taken. The date is the device's own — this names a file
     * for the person who made it, not a UTC timestamp for a machine.
     */
    fun fileName(atEpochMs: Long): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(atEpochMs))
        return "enclose-backup-$stamp.json"
    }

    fun encode(data: BackupData): String = Json.write(
        linkedMapOf(
            KEY_FORMAT to FORMAT_VERSION,
            KEY_SCHEMA to data.schemaVersion,
            KEY_CREATED to data.createdAtEpochMs,
            KEY_APP to data.appVersionName,
            KEY_TERRITORIES to data.territories.map(::territoryToMap),
            KEY_WALKS to data.walks.map(::walkToMap),
            KEY_PROFILE to data.profile?.let(::profileToMap),
            KEY_PROGRESS to data.walkProgress?.let {
                progressToMap(it, data.walkProgressPoints, data.walkProgressSteps)
            },
            KEY_OFFLINE to data.offlineRegions.map(::offlineRegionToMap),
            KEY_VOIDED to data.voidedWalks.map(::voidedWalkToMap),
            KEY_SETTINGS to settingsToMap(data.settings),
        ),
    )

    /**
     * Read [text] back, or say why it can't be.
     *
     * A **newer envelope is refused**: the one thing a reader cannot do is guess
     * what a shape it has never seen means, and half-restoring a backup is worse
     * than not restoring it, because the user believes they have their walks
     * back. A newer *schema* is accepted with a note instead — the rows are still
     * rows, and anything this build has no column for is dropped rather than
     * fabricated.
     *
     * @param currentSchemaVersion the database version of the build reading it.
     */
    fun decode(text: String, currentSchemaVersion: Int): Decoded {
        val root = runCatching { Json.parse(text) }.getOrElse {
            return Decoded.Failed(Problem.NotJson)
        }.asObject() ?: return Decoded.Failed(Problem.NotABackup)

        val format = root.int(KEY_FORMAT, fallback = -1)
        if (format < 0) {
            return Decoded.Failed(Problem.NoFormatVersion)
        }
        if (format > FORMAT_VERSION) {
            return Decoded.Failed(Problem.NewerFormat(format, FORMAT_VERSION))
        }

        val schema = root.int(KEY_SCHEMA, fallback = currentSchemaVersion)
        val progress = root[KEY_PROGRESS].asObject()
        val territoriesInFile = root.objects(KEY_TERRITORIES).map(::territoryFromMap)
        val walksInFile = root.objects(KEY_WALKS).map(::walkFromMap)
        val voidedInFile = root.objects(KEY_VOIDED).map(::voidedWalkFromMap)
        val territories = territoriesInFile.mapNotNull(::readableTerritory)
        val walks = walksInFile.mapNotNull(::readableWalk)
        val voidedWalks = voidedInFile.filter { BackupGeometry.isPoints(it.pathJson) }
        val data = BackupData(
            createdAtEpochMs = root.long(KEY_CREATED),
            appVersionName = root.str(KEY_APP),
            schemaVersion = schema,
            territories = territories,
            walks = walks,
            profile = root[KEY_PROFILE].asObject()?.let(::profileFromMap),
            walkProgress = progress?.let(::progressFromMap),
            walkProgressPoints = progress?.let(::progressPointsFromMap).orEmpty(),
            walkProgressSteps = progress?.let(::progressStepsFromMap).orEmpty(),
            offlineRegions = root.objects(KEY_OFFLINE).map(::offlineRegionFromMap),
            // Absent from files written before the table existed: reads as none.
            voidedWalks = voidedWalks,
            settings = root[KEY_SETTINGS].asObject()?.let(::settingsFromMap) ?: SettingsSnapshot(),
            damagedRowsSkipped = (territoriesInFile.size - territories.size) +
                (walksInFile.size - walks.size) + (voidedInFile.size - voidedWalks.size),
        )
        val newerSchema = if (schema > currentSchemaVersion) {
            NewerSchema(fileSchema = schema, currentSchema = currentSchemaVersion)
        } else {
            null
        }
        return Decoded.Ok(data, newerSchema)
    }

    // --- damaged geometry ----------------------------------------------------

    /**
     * [t] as it can safely be restored, or null when it can't be at all. The
     * ring is the claim — everything else is derived from it — so a claim
     * whose ring can't be read is left out. A damaged derived shape is only
     * dropped: the walked shape is rebuilt from the ring on restore (see
     * [TerritoryEntity.asWalked]), and a lost snap is simply offered again.
     */
    private fun readableTerritory(t: TerritoryEntity): TerritoryEntity? {
        if (!BackupGeometry.isPoints(t.ringJson)) return null
        var out = t
        if (!BackupGeometry.isPolygons(t.geometryJson)) out = out.copy(geometryJson = "[]")
        if (t.snappedJson.isNotBlank() && !BackupGeometry.isPoints(t.snappedJson)) {
            out = out.copy(snappedJson = "", snappedAtEpochMs = null)
        }
        return out
    }

    /** As [readableTerritory]: no readable loop, no walk; a damaged track is only dropped. */
    private fun readableWalk(w: WalkEntity): WalkEntity? {
        if (!BackupGeometry.isPoints(w.ringJson)) return null
        val track = w.trackJson
        return if (track != null && !BackupGeometry.isPoints(track)) w.copy(trackJson = null) else w
    }

    // --- fields typed in elsewhere ---------------------------------------------
    //
    // A backup is a file anyone can edit, and these go places that trust them:
    // the colour straight into MapLibre's style (which draws a bad one black or
    // not at all — Compose's own parse falls back, MapLibre's doesn't), the text
    // into every row read. Checked on the way in, like the geometry.

    /** `#RRGGBB`, the only form the app writes. */
    private val HEX_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

    /** Far past any name typed in the app; a cap, not a style rule. */
    private const val MAX_NAME_CHARS = 200

    /** Far past any note typed in the app; keeps one row from holding megabytes. */
    private const val MAX_NOTES_CHARS = 10_000

    // --- territories ---------------------------------------------------------

    private fun territoryToMap(t: TerritoryEntity): Map<String, Any?> = linkedMapOf(
        "id" to t.id,
        "name" to t.name,
        "ringJson" to t.ringJson,
        "geometryJson" to t.geometryJson,
        "areaSqMeters" to t.areaSqMeters,
        "perimeterMeters" to t.perimeterMeters,
        "claimedAtEpochMs" to t.claimedAtEpochMs,
        "colorHex" to t.colorHex,
        "notes" to t.notes,
        "city" to t.city,
        "country" to t.country,
        "conqueredAtEpochMs" to t.conqueredAtEpochMs,
        "conqueredById" to t.conqueredById,
        "snappedJson" to t.snappedJson,
        "snappedAtEpochMs" to t.snappedAtEpochMs,
        "carvedAtEpochMs" to t.carvedAtEpochMs,
        "syncStatus" to t.syncStatus.name,
    )

    /**
     * The row's id, or for a file that lost it one made from the row itself.
     * Rows land by id, so under one shared blank id each would replace the last
     * and a single one survive; made from the row, restoring twice adds no copies.
     */
    private fun idOf(m: Map<String, Any?>): String =
        m.str("id").ifBlank { UUID.nameUUIDFromBytes(Json.write(m).toByteArray()).toString() }

    private fun territoryFromMap(m: Map<String, Any?>): TerritoryEntity = TerritoryEntity(
        id = idOf(m),
        name = m.str("name").take(MAX_NAME_CHARS),
        // Blank, not "[]", when absent: TerritoryEntity.toDomain already guards a
        // blank snapped ring, and an empty geometry array is what the rest of the
        // app reads as "nothing to draw" either way.
        ringJson = m.str("ringJson", "[]"),
        geometryJson = m.str("geometryJson", "[]"),
        areaSqMeters = m.double("areaSqMeters"),
        perimeterMeters = m.double("perimeterMeters"),
        claimedAtEpochMs = m.long("claimedAtEpochMs"),
        colorHex = m.str("colorHex").takeIf(HEX_COLOR::matches) ?: io.app.enclose.data.Territory.DEFAULT_COLOR,
        notes = m.str("notes").take(MAX_NOTES_CHARS),
        city = m.str("city"),
        country = m.str("country"),
        conqueredAtEpochMs = m.longOrNull("conqueredAtEpochMs"),
        conqueredById = m.strOrNull("conqueredById"),
        snappedJson = m.str("snappedJson"),
        snappedAtEpochMs = m.longOrNull("snappedAtEpochMs"),
        carvedAtEpochMs = m.longOrNull("carvedAtEpochMs"),
        syncStatus = syncStatus(m.strOrNull("syncStatus")),
    )

    // --- walks ---------------------------------------------------------------

    private fun walkToMap(w: WalkEntity): Map<String, Any?> = linkedMapOf(
        "id" to w.id,
        "ringJson" to w.ringJson,
        "areaSqMeters" to w.areaSqMeters,
        "perimeterMeters" to w.perimeterMeters,
        "distanceToStartMeters" to w.distanceToStartMeters,
        "closedAtEpochMs" to w.closedAtEpochMs,
        "startedAtEpochMs" to w.startedAtEpochMs,
        "elevationGainMeters" to w.elevationGainMeters,
        "movingMs" to w.movingMs,
        "claimed" to w.claimed,
        "syncStatus" to w.syncStatus.name,
        "onFootMeters" to w.onFootMeters,
        "bridgedMeters" to w.bridgedMeters,
        "phoneSteps" to w.phoneSteps,
        "watchSteps" to w.watchSteps,
        "trackJson" to w.trackJson,
    )

    private fun walkFromMap(m: Map<String, Any?>): WalkEntity = WalkEntity(
        id = idOf(m),
        ringJson = m.str("ringJson", "[]"),
        areaSqMeters = m.double("areaSqMeters"),
        perimeterMeters = m.double("perimeterMeters"),
        distanceToStartMeters = m.double("distanceToStartMeters"),
        closedAtEpochMs = m.long("closedAtEpochMs"),
        // Null rather than 0: a walk recorded before start times were kept has no
        // start time, and 0 would draw it as having begun in 1970.
        startedAtEpochMs = m.longOrNull("startedAtEpochMs"),
        elevationGainMeters = m.double("elevationGainMeters"),
        movingMs = m.longOrNull("movingMs"),
        claimed = m.bool("claimed"),
        syncStatus = syncStatus(m.strOrNull("syncStatus")),
        // Null, like the columns: a walk from before stretches were judged has
        // no split, and zero would say nothing was walked.
        onFootMeters = m.doubleOrNull("onFootMeters"),
        bridgedMeters = m.doubleOrNull("bridgedMeters"),
        phoneSteps = m.longOrNull("phoneSteps")?.toInt(),
        watchSteps = m.longOrNull("watchSteps")?.toInt(),
        trackJson = m.strOrNull("trackJson"),
    )

    // --- voided walks --------------------------------------------------------

    private fun voidedWalkToMap(w: VoidedWalkEntity): Map<String, Any?> = linkedMapOf(
        "id" to w.id,
        "pathJson" to w.pathJson,
        "startedAtEpochMs" to w.startedAtEpochMs,
        "voidedAtEpochMs" to w.voidedAtEpochMs,
        "distanceMeters" to w.distanceMeters,
        "reason" to w.reason,
        "onFootMeters" to w.onFootMeters,
        "bridgedMeters" to w.bridgedMeters,
        "phoneSteps" to w.phoneSteps,
        "watchSteps" to w.watchSteps,
    )

    private fun voidedWalkFromMap(m: Map<String, Any?>): VoidedWalkEntity = VoidedWalkEntity(
        id = idOf(m),
        pathJson = m.str("pathJson", "[]"),
        startedAtEpochMs = m.longOrNull("startedAtEpochMs"),
        voidedAtEpochMs = m.long("voidedAtEpochMs"),
        distanceMeters = m.double("distanceMeters"),
        reason = m.str("reason"),
        onFootMeters = m.doubleOrNull("onFootMeters"),
        bridgedMeters = m.doubleOrNull("bridgedMeters"),
        phoneSteps = m.longOrNull("phoneSteps")?.toInt(),
        watchSteps = m.longOrNull("watchSteps")?.toInt(),
    )

    // --- profile -------------------------------------------------------------

    private fun profileToMap(p: ProfileEntity): Map<String, Any?> = linkedMapOf(
        "id" to p.id,
        "firstName" to p.firstName,
        "lastName" to p.lastName,
        "createdAtEpochMs" to p.createdAtEpochMs,
        "isGuest" to p.isGuest,
    )

    private fun profileFromMap(m: Map<String, Any?>): ProfileEntity = ProfileEntity(
        // Always the one row there is: under any other id nothing would find it.
        id = ProfileEntity.SINGLETON_ID,
        firstName = m.str("firstName"),
        lastName = m.str("lastName"),
        createdAtEpochMs = m.long("createdAtEpochMs"),
        isGuest = m.bool("isGuest", fallback = true),
    )

    // --- the walk in progress ------------------------------------------------

    private fun progressToMap(
        session: WalkProgressEntity,
        points: List<ProgressPoint>,
        steps: List<ProgressSteps>,
    ): Map<String, Any?> = linkedMapOf(
        "id" to session.id,
        "startedAtEpochMs" to session.startedAtEpochMs,
        "activityType" to session.activityType,
        "elevationGainMeters" to session.elevationGainMeters,
        "movingMs" to session.movingMs,
        // Flat [lat, lng, time, gap, reading] arrays rather than objects: this is
        // the longest list in the file by a wide margin (one entry per GPS fix),
        // and the key names repeated a few thousand times are most of what it
        // would weigh. Trailing defaults are left off — most points crossed no
        // gap and carry no reading — and position comes first, so a reader that
        // only knows [lat, lng] still reads the path.
        KEY_PROGRESS_POINTS to points.map { p ->
            listOf(p.position.lat, p.position.lng, p.atEpochMs, p.afterGap, p.motion)
                .dropLastWhile { it == null || it == false }
        },
        KEY_PROGRESS_STEPS to steps.map {
            linkedMapOf(
                "source" to it.source,
                "fromEpochMs" to it.fromEpochMs,
                "toEpochMs" to it.toEpochMs,
                "steps" to it.steps,
            )
        },
    )

    private fun progressFromMap(m: Map<String, Any?>): WalkProgressEntity = WalkProgressEntity(
        id = WalkProgressEntity.SINGLETON_ID,
        startedAtEpochMs = m.long("startedAtEpochMs"),
        activityType = m.str("activityType", "WALK"),
        elevationGainMeters = m.double("elevationGainMeters"),
        movingMs = m.long("movingMs"),
    )

    private fun progressPointsFromMap(m: Map<String, Any?>): List<ProgressPoint> =
        m[KEY_PROGRESS_POINTS].asArray().mapNotNull { entry ->
            val fields = entry.asArray()
            if (fields.size < 2) return@mapNotNull null
            val lat = fields[0].asDouble() ?: return@mapNotNull null
            val lng = fields[1].asDouble() ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
            // Files from before times were kept have pairs: those points read as
            // having no clock, which is what the migration gave the same rows.
            ProgressPoint(
                position = LatLng(lat, lng),
                atEpochMs = fields.getOrNull(2).asLong(),
                afterGap = fields.getOrNull(3) as? Boolean ?: false,
                motion = fields.getOrNull(4) as? String,
            )
        }

    private fun progressStepsFromMap(m: Map<String, Any?>): List<ProgressSteps> =
        m.objects(KEY_PROGRESS_STEPS).mapNotNull { s ->
            // A report missing its span can't be placed on the walk, so it is
            // left out rather than read as having been counted at 1970.
            val from = s.longOrNull("fromEpochMs") ?: return@mapNotNull null
            val to = s.longOrNull("toEpochMs") ?: return@mapNotNull null
            ProgressSteps(
                source = s.str("source", "PHONE"),
                fromEpochMs = from,
                toEpochMs = to,
                steps = s.int("steps"),
            )
        }

    // --- offline regions -----------------------------------------------------

    private fun offlineRegionToMap(r: OfflineRegionEntity): Map<String, Any?> = linkedMapOf(
        "city" to r.city,
        "regionId" to r.regionId,
        "sizeBytes" to r.sizeBytes,
        "visitCount" to r.visitCount,
        "lastVisitedAtEpochMs" to r.lastVisitedAtEpochMs,
        "completedAtEpochMs" to r.completedAtEpochMs,
    )

    private fun offlineRegionFromMap(m: Map<String, Any?>): OfflineRegionEntity =
        OfflineRegionEntity(
            city = m.str("city"),
            regionId = m.long("regionId"),
            sizeBytes = m.long("sizeBytes"),
            visitCount = m.int("visitCount"),
            lastVisitedAtEpochMs = m.long("lastVisitedAtEpochMs"),
            completedAtEpochMs = m.longOrNull("completedAtEpochMs"),
        )

    // --- settings ------------------------------------------------------------

    private fun settingsToMap(s: SettingsSnapshot): Map<String, Any?> = linkedMapOf(
        "seenIntro" to s.seenIntro,
        "activityTypeName" to s.activityTypeName,
        "basemapStyleName" to s.basemapStyleName,
        "territorySortName" to s.territorySortName,
        "testMode" to s.testMode,
        "snapToPaths" to s.snapToPaths,
        "cityOutlines" to s.cityOutlines,
        "panelCollapsed" to s.panelCollapsed,
        "floatingWindow" to s.floatingWindow,
        "offlineStyleUrl" to s.offlineStyleUrl,
        "offlinePixelRatio" to s.offlinePixelRatio.toDouble(),
        "home" to s.home?.let { listOf(it.lat, it.lng) },
        "camera" to s.camera?.let {
            linkedMapOf(
                "lat" to it.lat,
                "lng" to it.lng,
                "zoom" to it.zoom,
                "bearing" to it.bearing,
                "tilt" to it.tilt,
            )
        },
    )

    private fun settingsFromMap(m: Map<String, Any?>): SettingsSnapshot {
        val defaults = SettingsSnapshot()
        val camera = m["camera"].asObject()
        val home = m["home"].asArray()
        return SettingsSnapshot(
            seenIntro = m.bool("seenIntro"),
            activityTypeName = m.strOrNull("activityTypeName"),
            basemapStyleName = m.strOrNull("basemapStyleName"),
            territorySortName = m.strOrNull("territorySortName"),
            testMode = m.bool("testMode"),
            snapToPaths = m.bool("snapToPaths"),
            cityOutlines = m.bool("cityOutlines"),
            panelCollapsed = m.bool("panelCollapsed"),
            floatingWindow = m.bool("floatingWindow"),
            offlineStyleUrl = m.strOrNull("offlineStyleUrl"),
            offlinePixelRatio = m.double(
                "offlinePixelRatio",
                defaults.offlinePixelRatio.toDouble(),
            ).toFloat(),
            camera = camera?.let {
                MapCamera(
                    lat = it.double("lat"),
                    lng = it.double("lng"),
                    zoom = it.double("zoom"),
                    bearing = it.double("bearing"),
                    tilt = it.double("tilt"),
                )
            },
            home = if (home.size >= 2) {
                val lat = home[0].asDouble()
                val lng = home[1].asDouble()
                if (lat != null && lng != null) LatLng(lat, lng) else null
            } else {
                null
            },
        )
    }

    /**
     * An unreadable status restores as `PENDING`, never as `SYNCED`. Both are
     * guesses, but one of them tells a future backend the row is already up
     * there when nothing has ever been sent — and re-sending a row costs a
     * request, while skipping one loses it.
     */
    private fun syncStatus(name: String?): SyncStatus =
        SyncStatus.entries.firstOrNull { it.name == name } ?: SyncStatus.PENDING

    private fun Any?.asDouble(): Double? = when (this) {
        is Double -> this
        is Long -> toDouble()
        else -> null
    }

    private fun Any?.asLong(): Long? = when (this) {
        is Long -> this
        is Double -> toLong()
        else -> null
    }
}
