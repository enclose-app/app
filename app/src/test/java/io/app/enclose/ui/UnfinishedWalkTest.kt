package io.app.enclose.ui

import android.Manifest
import android.net.Uri
import android.os.Looper
import io.app.enclose.AppTest
import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.VoidedWalk
import io.app.enclose.tracking.ActivityType
import io.app.enclose.tracking.LocationService
import io.app.enclose.tracking.MotionEvidence
import io.app.enclose.tracking.TrackingManager
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The offer to carry on a walk the phone died on, from the disk to the recorder and back. */
class UnfinishedWalkTest : AppTest() {

    private val path = loop().dropLast(20)

    private fun leaveAWalkOnDisk(points: Int = path.size, type: String = "WALK") = runBlocking {
        app.walkProgressRepository.begin(STARTED, type)
        app.walkProgressRepository.append(path.take(points).mapIndexed { i, p -> ProgressPoint(p, STARTED + i * 5_000L) })
    }

    private fun onDisk() = runBlocking { app.walkProgressRepository.load() }

    private fun kept() = runBlocking { app.voidedWalkRepository.voidedWalks.first() }

    /** The app opened, and past the moment it would have offered anything. */
    private fun openApp() = viewModel<EncloseViewModel>().also { settle() }

    private fun openAppOffering(): EncloseViewModel {
        val viewModel = viewModel<EncloseViewModel>()
        waitUntil("the walk is offered") { viewModel.unfinishedWalk.value != null }
        return viewModel
    }

    private fun settle() = repeat(40) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }

    @Test
    fun `it is offered when the app opens, with what was recorded`() {
        leaveAWalkOnDisk(type = "RUN")
        val offered = openAppOffering().unfinishedWalk.value!!
        assertEquals(STARTED, offered.startedAtEpochMs)
        assertEquals(STARTED + (path.size - 1) * 5_000L, offered.lastRecordedAtEpochMs)
        assertEquals(io.app.enclose.geo.Geo.pathLengthMeters(path), offered.distanceMeters, 0.001)
        assertEquals(ActivityType.RUN, offered.activityType)
    }

    @Test
    fun `resuming brings the same walk back, and the ground in between is marked`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        viewModel.resumeUnfinishedWalk()
        assertNull(viewModel.unfinishedWalk.value)

        val intent = shadowOf(app).nextStartedService
        assertEquals(LocationService::class.java.name, intent.component?.className)
        val service = Robolectric.buildService(LocationService::class.java, intent).create()
        service.get().onStartCommand(intent, 0, 1)
        waitUntil("the walk is back") { TrackingManager.walk.value.isTracking }
        assertEquals(path, TrackingManager.walk.value.path)
        assertEquals(STARTED, TrackingManager.walk.value.startedAtMs)
        assertFalse(viewModel.injectedWalk.value)

        TrackingManager.onLocation(loop()[45], accuracyMeters = 5f, atElapsedMs = 1_000L, atEpochMs = STARTED + 7_200_000L)
        waitUntil("the next point is on disk") { onDisk()?.points?.size == path.size + 1 }
        val next = onDisk()!!.points.last()
        assertTrue(next.afterGap)
        assertEquals(MotionEvidence.NOT_RECORDED.name, next.motion)
        assertEquals(emptyList<VoidedWalk>(), kept())
        service.destroy()
    }

    @Test
    fun `when the recorder can't start, the walk is offered again`() {
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        viewModel.resumeUnfinishedWalk()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        waitUntil("it is offered again") { viewModel.unfinishedWalk.value != null }
        assertEquals(path.size, onDisk()?.points?.size)
    }

    @Test
    fun `saving keeps one record and ends it`() {
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        assertTrue(runBlocking { viewModel.saveUnfinishedWalk() })
        assertNull(viewModel.unfinishedWalk.value)
        assertNull(onDisk())

        runBlocking { app.walkProgressRepository.begin(STARTED + 1, "WALK") }
        val record = kept().single()
        assertEquals(VoidedWalk.Reason.INTERRUPTED, record.reason)
        assertEquals(path, record.path)
    }

    @Test
    fun `a save that fails loses nothing and is offered again`() {
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        app.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER full BEFORE INSERT ON voided_walks BEGIN SELECT RAISE(ABORT, 'full'); END",
        )
        assertFalse(runBlocking { viewModel.saveUnfinishedWalk() })
        assertNotNull(viewModel.unfinishedWalk.value)
        assertEquals(path.size, onDisk()?.points?.size)
    }

    @Test
    fun `not now loses nothing, and it is offered the next time`() {
        leaveAWalkOnDisk()
        openAppOffering().dismissUnfinishedWalk()
        assertEquals(path.size, onDisk()?.points?.size)
        assertEquals(emptyList<VoidedWalk>(), kept())

        screen.clear()
        openAppOffering()
    }

    @Test
    fun `starting another walk withdraws the offer`() {
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        TrackingManager.startWalk()
        waitUntil("the offer is gone") { viewModel.unfinishedWalk.value == null }

        // Neither button does anything to a walk being recorded.
        viewModel.resumeUnfinishedWalk()
        assertNull(shadowOf(app).nextStartedService)
        assertFalse(runBlocking { viewModel.saveUnfinishedWalk() })
        assertEquals(path.size, onDisk()?.points?.size)
    }

    @Test
    fun `nothing is offered while a walk runs, or for one that never got going`() {
        assertNull(openApp().unfinishedWalk.value)
        screen.clear()

        leaveAWalkOnDisk(points = 1)
        assertNull(openApp().unfinishedWalk.value)
        screen.clear()

        leaveAWalkOnDisk()
        TrackingManager.startWalk()
        assertNull(openApp().unfinishedWalk.value)
    }

    @Test
    fun `one that came back in a backup is offered`() {
        leaveAWalkOnDisk()
        val viewModel = openAppOffering()
        val backup = Uri.fromFile(file("backup.json"))
        viewModel.exportBackup(backup)
        waitUntil("the backup is written") { viewModel.backup.value?.isRunning == false }
        assertTrue(viewModel.backup.value is BackupJob.Done)
        viewModel.dismissBackup()
        viewModel.dismissUnfinishedWalk()
        runBlocking { withContext(Dispatchers.IO) { app.database.clearAllTables() } }

        viewModel.importBackup(backup)
        waitUntil("the walk is offered") { viewModel.unfinishedWalk.value != null }
        assertEquals(STARTED, viewModel.unfinishedWalk.value!!.startedAtEpochMs)
    }

    private companion object {
        const val STARTED = 1_700_000_000_000L
    }
}
