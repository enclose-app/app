package io.app.enclose

import io.app.enclose.data.VoidedWalk
import io.app.enclose.data.VoidedWalkRepository
import io.app.enclose.data.WalkRepository
import io.app.enclose.tracking.TrackingManager
import io.app.enclose.tracking.TrackingManager.EndedWalk
import io.app.enclose.ui.toWalk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Stores every walk that ends: a closed loop as a walk, whether or not it goes on
 * to be claimed, and one stopped without a claim as a kept walk, with the
 * evidence it was judged on. Nothing walked is erased either way.
 *
 * Works through [TrackingManager.unsaved] rather than listening for events: a
 * walk stays in it until it is stored, so a save that fails is tried again and
 * none can be missed.
 */
internal class EndedWalkSaver(
    private val walks: WalkRepository,
    private val keptWalks: VoidedWalkRepository,
    private val retryMs: Long = 1_000L,
    private val onFailure: (Exception) -> Unit = {},
) {

    /** Runs until cancelled. */
    suspend fun run() {
        var wait = retryMs
        while (true) {
            // Each on its own: one that can't be stored mustn't hold up the rest.
            val stored = TrackingManager.unsaved.first { it.isNotEmpty() }.map { store(it) }
            if (stored.all { it }) {
                wait = retryMs
            } else {
                delay(wait)
                wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
            }
        }
    }

    private suspend fun store(walk: EndedWalk): Boolean = try {
        when (walk) {
            is EndedWalk.Closed -> walks.saveClosed(walk.claim.toWalk(claimed = false))
            is EndedWalk.Unclaimed -> keptWalks.save(walk.recording.toVoidedWalk())
        }
        TrackingManager.markSaved(walk.id)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        false
    }

    private companion object {
        const val MAX_RETRY_MS = 60_000L
    }
}

private fun TrackingManager.UnclaimedRecording.toVoidedWalk() = VoidedWalk(
    id = id,
    path = path,
    startedAtEpochMs = startedAtEpochMs,
    voidedAtEpochMs = endedAtEpochMs,
    distanceMeters = distanceMeters,
    reason = VoidedWalk.Reason.of(reason.name),
    onFootMeters = onFootMeters,
    bridgedMeters = bridgedMeters,
    phoneSteps = phoneSteps,
    watchSteps = watchSteps,
)
