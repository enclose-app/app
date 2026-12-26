package io.app.enclose.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TerritoryEntity::class,
        WalkEntity::class,
        ProfileEntity::class,
        WalkProgressEntity::class,
        WalkProgressPointEntity::class,
        WalkProgressStepEntity::class,
        OfflineRegionEntity::class,
        VoidedWalkEntity::class,
    ],
    version = 15,
    // Exported to app/schemas so every future migration can be written against
    // the real previous schema and verified, instead of guessed at.
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class EncloseDatabase : RoomDatabase() {

    abstract fun territoryDao(): TerritoryDao

    abstract fun walkDao(): WalkDao

    abstract fun profileDao(): ProfileDao

    abstract fun walkProgressDao(): WalkProgressDao

    abstract fun offlineRegionDao(): OfflineRegionDao

    abstract fun voidedWalkDao(): VoidedWalkDao

    companion object {
        @Volatile
        private var instance: EncloseDatabase? = null

        /**
         * Adds the reverse-geocoded city to territories. It backfills as blank,
         * and the resolver fills it in.
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE territories ADD COLUMN city TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        /**
         * Lets a conquered territory be archived instead of deleted. Both
         * columns are nullable, so every existing claim reads as still standing,
         * which is exactly what it is.
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE territories ADD COLUMN conqueredAtEpochMs INTEGER")
                db.execSQL("ALTER TABLE territories ADD COLUMN conqueredById TEXT")
            }
        }

        /**
         * Adds storage for the walk in progress. Both statements are copied
         * verbatim from the exported `8.json` — Room compares the live schema
         * against that file, so hand-written CREATE TABLE has to match it to the
         * character.
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `walk_progress` " +
                        "(`id` TEXT NOT NULL, `startedAtEpochMs` INTEGER NOT NULL, " +
                        "`activityType` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `walk_progress_points` " +
                        "(`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`lat` REAL NOT NULL, `lng` REAL NOT NULL)",
                )
            }
        }

        /**
         * Adds climb and start time to walks, and climb to the walk in progress.
         *
         * `startedAtEpochMs` is nullable because walks recorded before this
         * genuinely have no start time — inventing one (the close time, say)
         * would show every old walk as instantaneous rather than as unknown.
         * `elevationGainMeters` is NOT NULL, so it needs a SQL default for the
         * existing rows; 0 is honest, since no altitude was ever recorded.
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE walks ADD COLUMN startedAtEpochMs INTEGER")
                db.execSQL(
                    "ALTER TABLE walks ADD COLUMN elevationGainMeters REAL NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE walk_progress " +
                        "ADD COLUMN elevationGainMeters REAL NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * Adds the country to claims (for the passport) and moving time to walks
         * (so pace excludes waiting at crossings).
         *
         * `movingMs` on `walks` is nullable while the same column on
         * `walk_progress` is not: an old walk genuinely never measured moving
         * time, and storing 0 would assert the walker never moved, whereas a
         * walk in progress always starts from a real zero.
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE territories ADD COLUMN country TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE walks ADD COLUMN movingMs INTEGER")
                db.execSQL("ALTER TABLE walk_progress ADD COLUMN movingMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Tracks which cities have their map tiles cached, and how often the
         * user actually goes there — MapLibre owns the tiles but knows neither.
         * SQL copied verbatim from the exported `11.json`.
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `offline_regions` " +
                        "(`city` TEXT NOT NULL, `regionId` INTEGER NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, `visitCount` INTEGER NOT NULL, " +
                        "`lastVisitedAtEpochMs` INTEGER NOT NULL, " +
                        "`completedAtEpochMs` INTEGER, PRIMARY KEY(`city`))",
                )
            }
        }

        /**
         * Adds the road-matched outline to claims, plus the two timestamps that
         * make sense of it.
         *
         * `snappedJson` needs the SQL `DEFAULT ''` even though the Kotlin
         * property has one — a constructor default is not a column default, and
         * existing rows are written by SQLite, not by Kotlin. It backfills blank,
         * which reads as "no matched outline", which is exactly true.
         *
         * Both timestamps are nullable so every existing claim reads as never
         * matched and never carved. Never-carved is right by construction: a
         * claim that *was* carved before this column existed has no record of
         * when, and guessing a date would be inventing history. The cost of
         * getting it wrong is only that such a claim may draw a matched outline
         * once it is matched — and it can only be matched at all if the user opts
         * in, at which point [SnapPolicy] still has to accept the result.
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE territories ADD COLUMN snappedJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE territories ADD COLUMN snappedAtEpochMs INTEGER")
                db.execSQL("ALTER TABLE territories ADD COLUMN carvedAtEpochMs INTEGER")
            }
        }

        /**
         * Adds `voided_walks`: walks the old anti-cheat ended, kept rather than
         * erased (see [VoidedWalk]). A new table, so nothing existing changes;
         * the SQL is copied verbatim from schemas/13.json, which Room validates
         * against. Starts empty — voids before this version were already gone.
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `voided_walks` (`id` TEXT NOT NULL, " +
                        "`pathJson` TEXT NOT NULL, `startedAtEpochMs` INTEGER, " +
                        "`voidedAtEpochMs` INTEGER NOT NULL, `distanceMeters` REAL NOT NULL, " +
                        "`reason` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        /**
         * Puts every claim that carving cut back to the shape it was walked
         * with (see [WalkedShape]). Claims are layers from this version on: a
         * newer claim is drawn over an older one and takes nothing from it.
         *
         * No schema change — 14.json matches 13.json — only data, and only the
         * columns carving derived: the shape, the area and the stamps.
         * `ringJson` is read and never written, so the outline as walked is the
         * one thing this cannot alter.
         *
         * A cut claim is found by its stamp *or* by a shape that differs from
         * its ring, because claims cut before version 12 carry no stamp. One
         * that was never cut isn't written at all, so its sync status is left
         * alone; a restored one is marked PENDING, since what it covers has
         * changed. A row whose JSON can't be read is skipped rather than allowed
         * to throw — see [TerritoryEntity.walkedColumns].
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val restored = mutableListOf<Pair<String, TerritoryEntity.WalkedColumns>>()
                db.query(
                    "SELECT id, ringJson, geometryJson, conqueredAtEpochMs, conqueredById, " +
                        "carvedAtEpochMs FROM territories",
                ).withRoomForBigRows().use { cursor ->
                    while (cursor.moveToNext()) {
                        val cut = !cursor.isNull(3) || !cursor.isNull(4) || !cursor.isNull(5)
                        TerritoryEntity.walkedColumns(
                            ringJson = cursor.getString(1),
                            geometryJson = cursor.getString(2),
                            cut = cut,
                        )?.let { restored += cursor.getString(0) to it }
                    }
                }
                restored.forEach { (id, walked) ->
                    db.execSQL(
                        "UPDATE territories SET geometryJson = ?, areaSqMeters = ?, " +
                            "conqueredAtEpochMs = NULL, conqueredById = NULL, " +
                            "carvedAtEpochMs = NULL, syncStatus = 'PENDING' WHERE id = ?",
                        arrayOf<Any>(walked.geometryJson, walked.areaSqMeters, id),
                    )
                }
            }
        }

        /**
         * The evidence a walk is judged on at Stop, now that the app no longer
         * ends walks itself: steps can vouch for movement faster than walking
         * pace, and a stretch nothing vouches for becomes a straight line in the
         * claim (see `tracking.StretchJudge`).
         *
         *  - `walk_progress_points` gains each fix's time, whether the line to it
         *    crosses unobserved ground, and the classifier's reading, so a walk
         *    restored after a process kill is judged on the same evidence.
         *    Points stored before this have no time, and a stretch with no clock
         *    is never judged — they count, as they did when they were recorded.
         *    `afterGap` is `NOT NULL`, so it needs the SQL `DEFAULT 0` for rows
         *    already there (see [MIGRATION_8_9]).
         *  - `walk_progress_steps` is new: the step counts of the walk in progress.
         *    SQL copied verbatim from schemas/15.json.
         *  - `walks` and `voided_walks` gain the on-foot/bridged split and the
         *    step counts, nullable: a walk from before this was never judged, and
         *    null says so where zero would claim it was. `walks` also gains the
         *    full recorded track, kept when it differs from the claimed ring.
         *
         * Every existing row keeps every value it had.
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE walk_progress_points ADD COLUMN atEpochMs INTEGER")
                db.execSQL("ALTER TABLE walk_progress_points ADD COLUMN afterGap INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE walk_progress_points ADD COLUMN motion TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `walk_progress_steps` (" +
                        "`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `source` TEXT NOT NULL, " +
                        "`fromEpochMs` INTEGER NOT NULL, `toEpochMs` INTEGER NOT NULL, " +
                        "`steps` INTEGER NOT NULL)",
                )
                for (table in listOf("walks", "voided_walks")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN onFootMeters REAL")
                    db.execSQL("ALTER TABLE $table ADD COLUMN bridgedMeters REAL")
                    db.execSQL("ALTER TABLE $table ADD COLUMN phoneSteps INTEGER")
                    db.execSQL("ALTER TABLE $table ADD COLUMN watchSteps INTEGER")
                }
                db.execSQL("ALTER TABLE walks ADD COLUMN trackJson TEXT")
            }
        }

        /**
         * There is deliberately **no** destructive-migration fallback here.
         *
         * A territory is a walk someone actually went out and did; it cannot be
         * re-entered from the couch the way a note or a setting can. Dropping
         * the tables to make a schema change land is therefore never an
         * acceptable trade, not even pre-release.
         *
         * The consequence is that every version bump MUST ship a [Migration]
         * covering it. Without one, Room throws when the database is opened
         * rather than quietly emptying it — a loud failure in development, in
         * exchange for user data that cannot silently disappear in the field.
         */
        fun get(context: Context): EncloseDatabase =
            instance ?: synchronized(this) {
                // enclose-demo.db while demo mode is on: a separate file,
                // so the real one is never opened by it — see DemoMode.
                instance ?: open(context, DemoMode.databaseName(context)).also { instance = it }
            }

        /**
         * The database in the file [name], migrated by the real migrations. Apart
         * from [get] so tests can open one old database after another.
         */
        internal fun open(context: Context, name: String): EncloseDatabase =
            Room.databaseBuilder(context.applicationContext, EncloseDatabase::class.java, name)
                .openHelperFactory(BigRowsOpenHelperFactory())
                .addMigrations(
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                )
                .build()
    }
}
