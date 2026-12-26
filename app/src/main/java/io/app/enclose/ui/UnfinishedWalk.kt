package io.app.enclose.ui

import io.app.enclose.data.WalkInProgress
import io.app.enclose.geo.Geo
import io.app.enclose.tracking.ActivityType

/**
 * A walk whose recording stopped before the walker ended it — the phone
 * restarted, its battery ran out, the app was closed by force — as the offer to
 * resume it describes it.
 */
data class UnfinishedWalk(
    val startedAtEpochMs: Long,
    /** When its last point was recorded; its start when none carries a time. */
    val lastRecordedAtEpochMs: Long,
    val distanceMeters: Double,
    val activityType: ActivityType,
) {
    companion object {
        /** Null for one that never got past its first point: there is nothing to carry on. */
        fun of(walk: WalkInProgress): UnfinishedWalk? {
            if (walk.points.size < 2) return null
            return UnfinishedWalk(
                startedAtEpochMs = walk.startedAtEpochMs,
                lastRecordedAtEpochMs = walk.points.mapNotNull { it.atEpochMs }.maxOrNull() ?: walk.startedAtEpochMs,
                distanceMeters = Geo.pathLengthMeters(walk.path),
                activityType = ActivityType.entries.firstOrNull { it.name == walk.activityTypeName } ?: ActivityType.WALK,
            )
        }
    }
}
