package io.app.enclose.tracking

import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.ProgressSteps
import io.app.enclose.data.WalkProgressStore
import io.app.enclose.geo.LatLng
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recording must outlast a disk that is full for a while, and never mix two walks. */
class WalkProgressRecorderFailureTest {

    private class Store(var failing: Boolean = false) : WalkProgressStore {
        var startedAt: Long? = null
        val points = mutableListOf<LatLng>()
        private fun write(block: () -> Unit) {
            if (failing) throw java.io.IOException("database or disk is full")
            block()
        }
        override suspend fun begin(startedAtEpochMs: Long, activityTypeName: String) =
            write { startedAt = startedAtEpochMs; points.clear() }
        override suspend fun append(points: List<ProgressPoint>) =
            write { this.points += points.map { it.position } }
        override suspend fun appendSteps(steps: List<ProgressSteps>) = write {}
        override suspend fun setTotals(elevationGainMeters: Double, movingMs: Long) = write {}
        override suspend fun clear(startedAtEpochMs: Long) =
            write { if (startedAt == startedAtEpochMs) { startedAt = null; points.clear() } }
    }

    private fun path(n: Int, lat: Double = 35.0) = List(n) { LatLng(lat + it / 1000.0, 33.0) }

    private fun walking(path: List<LatLng>, startedAt: Long) =
        TrackingManager.WalkState(isTracking = true, path = path, start = path.first(), startedAtMs = startedAt)

    @Test
    fun `a full disk doesn't end the recording, and the missed points are written once it has room`() = runBlocking {
        val store = Store()
        WalkProgressRecorder(store).record(
            flow {
                emit(walking(path(2), 10L))
                store.failing = true
                emit(walking(path(3), 10L))
                emit(walking(path(4), 10L))
                store.failing = false
                emit(walking(path(5), 10L))
            },
        )
        assertEquals(path(5), store.points)
    }

    @Test
    fun `a new walk started before the last one's end was seen is stored as its own`() = runBlocking {
        // The walk is a StateFlow: a recorder busy writing can miss the idle state between two walks.
        val store = Store()
        val second = path(3, lat = 36.0)
        WalkProgressRecorder(store).record(
            flowOf(walking(path(5), 10L), walking(second.take(1), 99L), walking(second, 99L)),
        )
        assertEquals(second, store.points)
        assertEquals(99L, store.startedAt)
    }

    @Test
    fun `an ended walk stays on disk until what came of it is stored`() = runBlocking {
        val store = Store()
        var saved = false
        val recorder = WalkProgressRecorder(store, awaitSaved = { saved })
        recorder.onState(walking(path(5), 10L))
        recorder.onState(TrackingManager.WalkState(isTracking = false))
        assertEquals(path(5), store.points)

        saved = true
        recorder.onState(walking(path(3), 99L))
        recorder.onState(TrackingManager.WalkState(isTracking = false))
        assertEquals(emptyList<LatLng>(), store.points)
    }

    @Test
    fun `finishing one walk late doesn't erase the next`() = runBlocking {
        val store = Store()
        val old = WalkProgressRecorder(store)
        old.onState(walking(path(5), 10L))
        WalkProgressRecorder(store).onState(walking(path(3), 99L))
        old.finish()
        assertEquals(path(3), store.points)
    }

    @Test
    fun `a walk stopped while its save is still running leaves nothing behind`() = runBlocking {
        val store = Store()
        val saved = CompletableDeferred<Unit>()
        val recorder = WalkProgressRecorder(store, awaitSaved = { saved.await(); true })
        recorder.onState(walking(path(5), 10L))
        // Stop: the service's own scope starts clearing, waits, and is cancelled.
        val inService = launch(start = CoroutineStart.UNDISPATCHED) {
            recorder.onState(TrackingManager.WalkState(isTracking = false))
        }
        inService.cancelAndJoin()
        assertEquals(path(5), store.points)

        val afterService = launch(start = CoroutineStart.UNDISPATCHED) { recorder.finish() }
        saved.complete(Unit)
        afterService.join()
        assertEquals("it would come back as an interrupted walk", emptyList<LatLng>(), store.points)
    }
}
