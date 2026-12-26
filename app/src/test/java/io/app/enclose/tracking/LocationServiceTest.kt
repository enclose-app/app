package io.app.enclose.tracking

import android.Manifest
import android.app.Service
import android.content.Intent
import io.app.enclose.AppTest
import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.VoidedWalk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The recorder's service as Android runs it: started, stopped, and restarted after a kill. */
class LocationServiceTest : AppTest() {

    private val ring = loop().dropLast(20)

    private fun allowLocation() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

    /** The recording a killed app leaves on disk. */
    private fun leaveAWalkOnDisk() = runBlocking {
        app.walkProgressRepository.begin(1_000L, "WALK")
        app.walkProgressRepository.append(
            ring.mapIndexed { i, p -> ProgressPoint(p, 1_000L + i * 5_000L, false, null) },
        )
    }

    private fun startService() =
        Robolectric.buildService(LocationService::class.java, Intent(app, LocationService::class.java)).create()

    @Test
    fun `after a kill, the walk carries on from the disk`() {
        allowLocation()
        leaveAWalkOnDisk()
        val service = startService()
        assertEquals(Service.START_STICKY, service.get().onStartCommand(null, 0, 1))
        waitUntil("the walk is back") { TrackingManager.walk.value.isTracking }
        assertEquals(ring, TrackingManager.walk.value.path)

        // Killed again with the walk running: the recording stays.
        service.destroy()
        assertEquals(ring.size, runBlocking { app.walkProgressRepository.load() }?.points?.size)
    }

    @Test
    fun `stopping leaves one record of the walk, not two`() {
        allowLocation()
        leaveAWalkOnDisk()
        val service = startService()
        service.get().onStartCommand(null, 0, 1)
        waitUntil("the walk is back") { TrackingManager.walk.value.isTracking }

        TrackingManager.saveWalk()
        service.destroy()
        waitUntil("the walk is kept") { app.database.voidedWalkDao().allIds().size == 1 }
        waitUntil("its recording is cleared") { app.walkProgressRepository.load() == null }

        // The next walk finds nothing left over to keep a second time.
        runBlocking { app.walkProgressRepository.begin(9_000_000L, "WALK") }
        val kept = runBlocking { app.voidedWalkRepository.voidedWalks.first() }
        assertEquals(listOf(VoidedWalk.Reason.NOT_CLOSED), kept.map { it.reason })
    }

    @Test
    fun `without permission nothing crashes and the walk on disk is kept for later`() {
        leaveAWalkOnDisk()
        val service = startService()
        service.get().onStartCommand(null, 0, 1)
        waitUntil("the service gave up") { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        // Still up, so Stop can claim or keep it.
        assertEquals(ring, TrackingManager.walk.value.path)
        assertEquals(ring.size, runBlocking { app.walkProgressRepository.load() }?.points?.size)
    }

    @Test
    fun `restarted with nothing to record, it stops itself`() {
        allowLocation()
        val service = startService()
        service.get().onStartCommand(null, 0, 1)
        waitUntil("the service stops") { shadowOf(service.get()).isStoppedBySelf }
        assertTrue(!TrackingManager.walk.value.isTracking)
        assertNull(runBlocking { app.walkProgressRepository.load() })
    }
}
