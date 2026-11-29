package io.app.enclose.watch

import io.app.enclose.tracking.TrackingManager
import io.app.enclose.watchlink.WatchStatus
import io.app.enclose.watchlink.WatchStatus.Phase

/**
 * What the watch is told about the walk. Pure, so the rounding and the phase
 * rules are tested here and the Data Layer plumbing around it stays thin.
 *
 * A closed loop waiting to be claimed outranks everything: it is the one thing
 * on the watch that needs the user to take out their phone.
 */
fun watchStatusOf(
    walk: TrackingManager.WalkState,
    pending: TrackingManager.PendingClaim?,
): WatchStatus = when {
    pending != null -> WatchStatus(
        phase = Phase.CLOSED,
        closedAreaSqMeters = Math.round(pending.areaSqMeters).toInt(),
    )
    walk.isTracking -> WatchStatus(
        phase = Phase.WALKING,
        startedAtEpochMs = walk.startedAtMs,
        // What counts towards the loop, as the phone's panel shows it.
        distanceMeters = WatchStatus.round(walk.onFootMeters, WatchStatus.DISTANCE_STEP_M),
        toStartMeters = walk.distanceToStartMeters
            ?.let { WatchStatus.round(it, WatchStatus.TO_START_STEP_M) },
        canCloseLoop = walk.canCloseLoop,
        readyToClose = walk.readyToClose,
        doubtful = walk.doubtful,
        notRecording = walk.recordingFailure != null,
        loopClosedAtEpochMs = walk.earlierLoopClosedAtMs,
    )
    else -> WatchStatus()
}

/**
 * Whether opening the app from the watch's Start should begin a walk, given
 * the same three things the on-screen Start button weighs.
 *
 * When it says no, the app just opens on the map, where the panel already
 * explains what's missing and offers the fix: test mode asks before starting,
 * and a location problem needs the user's hands on the phone either way.
 */
fun shouldStartFromWatch(isTracking: Boolean, testMode: Boolean, canRecord: Boolean): Boolean =
    !isTracking && !testMode && canRecord

/** What the start link does once the app is open. */
enum class StartLinkAction {
    /** Start the walk, behind the same checks as the Start button. */
    START,

    /** Ask "Start a walk?" first. */
    ASK,
}

/**
 * What the start link should do (ENC-SEC-004).
 *
 * The link has to be BROWSABLE for the watch's RemoteActivityHelper to deliver
 * it, which means any web page or app can open it too, and nothing in the
 * intent says who sent it. With a paired watch connected, the watch's Start is
 * by far the likely sender and is honoured as it always was; with none, there
 * is no watch that could have pressed it, so the phone asks first.
 */
fun startLinkAction(watchConnected: Boolean): StartLinkAction =
    if (watchConnected) StartLinkAction.START else StartLinkAction.ASK
