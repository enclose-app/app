package io.app.enclose

import io.app.enclose.data.SyncStatus
import io.app.enclose.data.VoidedWalk
import io.app.enclose.geo.LatLng
import io.app.enclose.tracking.TrackingManager
import io.app.enclose.ui.EncloseViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** From Stop to the database, through the real app object and view model. */
class WalkSavingTest : AppTest() {

    private val viewModel by lazy { viewModel<EncloseViewModel>() }

    @Test
    fun `a closed loop is stored before anyone claims it`() {
        walkALoop()
        TrackingManager.finishWalk()
        val pending = TrackingManager.pendingClaim.value!!
        waitUntil("the walk is stored") { app.database.walkDao().allIds() == listOf(pending.id) }
        val walk = runBlocking { app.walkRepository.walks.first().single() }
        assertEquals(false, walk.claimed)
        assertEquals(pending.ring, walk.ring)
        waitUntil("nothing is left to store") { TrackingManager.unsaved.value.isEmpty() }
    }

    @Test
    fun `a walk stopped without a loop is kept`() {
        TrackingManager.startWalk(relaxedThresholds = true)
        repeat(5) { TrackingManager.onLocation(LatLng(35.0 + it / 1000.0, 33.0)) }
        TrackingManager.saveWalk()
        waitUntil("the walk is kept") { app.database.voidedWalkDao().allIds().size == 1 }
        val kept = runBlocking { app.voidedWalkRepository.voidedWalks.first().single() }
        assertEquals(VoidedWalk.Reason.NOT_CLOSED, kept.reason)
        assertEquals(5, kept.path.size)
    }

    @Test
    fun `a claim is made even when the app is closed right after pressing Claim`() {
        walkALoop()
        TrackingManager.finishWalk()
        val pending = TrackingManager.pendingClaim.value!!
        viewModel.confirmClaim("Mine", "#112233")
        screen.clear() // the activity is gone before the database has answered
        waitUntil("the claim is stored") { app.database.territoryDao().allIds() == listOf(pending.id) }
        waitUntil("its walk is marked") { app.walkRepository.walks.first().single().claimed }
        waitUntil("the dialog closes") { TrackingManager.pendingClaim.value == null }
    }

    @Test
    fun `pressing Claim twice makes one claim`() {
        walkALoop()
        TrackingManager.finishWalk()
        viewModel.confirmClaim("First", "#112233")
        viewModel.confirmClaim("Second", "#445566")
        waitUntil("the claim is stored") { app.database.territoryDao().all().isNotEmpty() }
        waitUntil("the dialog closes") { TrackingManager.pendingClaim.value == null }
        assertEquals("First", runBlocking { app.database.territoryDao().all().single().name })
    }

    @Test
    fun `answering the claim dialog doesn't end a walk started since`() {
        walkALoop()
        TrackingManager.finishWalk()
        // Start pressed on the watch, with the dialog still open on the phone.
        TrackingManager.startWalk(relaxedThresholds = true)
        repeat(3) { TrackingManager.onLocation(LatLng(36.0 + it / 1000.0, 33.0)) }
        viewModel.discardClaim()
        assertTrue(TrackingManager.walk.value.isTracking)
        assertEquals(3, TrackingManager.walk.value.path.size)
    }

    @Test
    fun `edits made one after another all stick`() {
        walkALoop()
        TrackingManager.finishWalk()
        val id = TrackingManager.pendingClaim.value!!.id
        viewModel.confirmClaim("Before", "#112233")
        waitUntil("the claim is stored") { app.database.territoryDao().allIds() == listOf(id) }
        runBlocking { app.repository.setPlace(id, "Strovolos", "Cyprus") }

        // Quicker than the screen's own copy of the claims is refreshed.
        viewModel.renameTerritory(id, "  After ")
        viewModel.recolorTerritory(id, "#445566")
        viewModel.updateNotes(id, "lovely")
        waitUntil("every edit is stored") {
            val row = app.database.territoryDao().all().single()
            listOf(row.name, row.colorHex, row.notes, row.city) == listOf("After", "#445566", "lovely", "Strovolos")
        }
        assertEquals(SyncStatus.PENDING, runBlocking { app.database.territoryDao().all().single().syncStatus })
    }

    @Test
    fun `a claim keeps its ground when it is deleted and brought back`() {
        walkALoop()
        TrackingManager.finishWalk()
        val id = TrackingManager.pendingClaim.value!!.id
        viewModel.confirmClaim("Kept", "#112233")
        waitUntil("the claim is stored") { app.database.territoryDao().allIds() == listOf(id) }
        val before = runBlocking { app.repository.territories.first().single() }
        viewModel.deleteTerritory(id)
        waitUntil("it is gone") { app.database.territoryDao().allIds().isEmpty() }
        viewModel.restoreTerritory(before)
        waitUntil("it is back") { app.database.territoryDao().allIds() == listOf(id) }
        assertEquals(before, runBlocking { app.repository.territories.first().single() })
    }
}
