package io.app.enclose.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class WalkProgressDao {

    @Query("SELECT * FROM walk_progress WHERE id = '${WalkProgressEntity.SINGLETON_ID}'")
    abstract suspend fun session(): WalkProgressEntity?

    @Query("SELECT * FROM walk_progress_points ORDER BY seq ASC")
    abstract suspend fun points(): List<WalkProgressPointEntity>

    @Insert
    abstract suspend fun insertPoints(points: List<WalkProgressPointEntity>)

    @Query("SELECT * FROM walk_progress_steps ORDER BY seq ASC")
    abstract suspend fun steps(): List<WalkProgressStepEntity>

    @Insert
    abstract suspend fun insertSteps(steps: List<WalkProgressStepEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSession(session: WalkProgressEntity)

    @Query(
        "UPDATE walk_progress SET elevationGainMeters = :gain, movingMs = :movingMs " +
            "WHERE id = '${WalkProgressEntity.SINGLETON_ID}'",
    )
    abstract suspend fun updateTotals(gain: Double, movingMs: Long)

    @Query("DELETE FROM walk_progress")
    abstract suspend fun deleteSession()

    @Query("DELETE FROM walk_progress_points")
    abstract suspend fun deletePoints()

    @Query("DELETE FROM walk_progress_steps")
    abstract suspend fun deleteSteps()

    /**
     * Open a new session in place of anything left behind, which
     * [WalkProgressRepository.begin] has stored elsewhere by now.
     */
    @Transaction
    open suspend fun begin(session: WalkProgressEntity) {
        clear()
        upsertSession(session)
    }

    /** Forget the walk that started at [startedAtEpochMs], unless another has taken its place. */
    @Transaction
    open suspend fun clear(startedAtEpochMs: Long) {
        if (session()?.startedAtEpochMs == startedAtEpochMs) clear()
    }

    @Transaction
    open suspend fun clear() {
        deleteSession()
        deletePoints()
        deleteSteps()
    }
}
