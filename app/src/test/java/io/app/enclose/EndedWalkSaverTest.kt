package io.app.enclose

import io.app.enclose.data.EncloseDatabase
import io.app.enclose.data.VoidedWalkRepository
import io.app.enclose.data.WalkRepository
import io.app.enclose.geo.LatLng
import io.app.enclose.tracking.TrackingManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A phone with no room left must not cost the walk that filled it. */
@RunWith(RobolectricTestRunner::class)
class EndedWalkSaverTest {

    private val db = EncloseDatabase.open(RuntimeEnvironment.getApplication(), "saver.db")

    @After
    fun reset() {
        TrackingManager.cancelWalk()
        TrackingManager.clearPending()
        TrackingManager.unsaved.value.forEach { TrackingManager.markSaved(it.id) }
        db.close()
    }

    private fun walkAndSave() {
        TrackingManager.startWalk(relaxedThresholds = true)
        repeat(4) { TrackingManager.onLocation(LatLng(35.0 + it / 1000.0, 33.0)) }
        TrackingManager.saveWalk()
    }

    @Test
    fun `a save that fails is tried again until it works, and only then is the walk let go`() = runBlocking {
        // The way SQLite refuses a write when the phone is full.
        fun sql(text: String) = db.openHelper.writableDatabase.execSQL(text)
        sql("CREATE TRIGGER full BEFORE INSERT ON voided_walks BEGIN SELECT RAISE(ABORT, 'disk is full'); END")
        val failedTwice = CompletableDeferred<Unit>()
        var failures = 0
        val saver = launch(Dispatchers.Default) {
            EndedWalkSaver(
                WalkRepository(db.walkDao()), VoidedWalkRepository(db.voidedWalkDao()), retryMs = 5,
                onFailure = { if (++failures == 2) failedTwice.complete(Unit) },
            ).run()
        }
        walkAndSave()
        walkAndSave()
        val stored = async(Dispatchers.Default) { TrackingManager.awaitSaved() }
        withTimeout(5_000) { failedTwice.await() }
        assertEquals("both walks are still held", 2, TrackingManager.unsaved.value.size)

        sql("DROP TRIGGER full")
        assertTrue(withTimeout(8_000) { stored.await() })
        assertEquals(2, db.voidedWalkDao().allIds().size)
        saver.cancel()
    }
}
