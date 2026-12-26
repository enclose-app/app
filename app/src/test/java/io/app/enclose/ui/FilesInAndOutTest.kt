package io.app.enclose.ui

import android.net.Uri
import io.app.enclose.AppTest
import io.app.enclose.data.VoidedWalk
import io.app.enclose.export.GeoExporter
import io.app.enclose.geo.LatLng
import io.app.enclose.tracking.TrackingManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backups and GPX files, from the button to the database and back. */
class FilesInAndOutTest : AppTest() {

    private val viewModel by lazy { viewModel<EncloseViewModel>() }

    private fun claimALoop(name: String) {
        walkALoop()
        TrackingManager.finishWalk()
        val id = TrackingManager.pendingClaim.value!!.id
        viewModel.confirmClaim(name, "#112233")
        waitUntil("$name is claimed") { id in app.database.territoryDao().allIds() }
        waitUntil("the dialog closes") { TrackingManager.pendingClaim.value == null }
    }

    private fun backupResult(): BackupJob {
        waitUntil("the backup job ends") { viewModel.backup.value?.isRunning == false }
        return viewModel.backup.value!!.also { viewModel.dismissBackup() }
    }

    @Test
    fun `a new phone gets everything back from a backup`() {
        claimALoop("Πάρκο \"one\" 🌳")
        TrackingManager.startWalk(relaxedThresholds = true)
        loop().take(9).forEach { TrackingManager.onLocation(it) }
        TrackingManager.saveWalk()
        waitUntil("the walk is kept") { app.database.voidedWalkDao().allIds().size == 1 }
        viewModel.setHome(LatLng(35.1, 33.3))
        viewModel.setPanelCollapsed(true)
        val claims = runBlocking { app.repository.territories.first() }
        val walks = runBlocking { app.walkRepository.walks.first() }
        val kept = runBlocking { app.voidedWalkRepository.voidedWalks.first() }

        val backup = Uri.fromFile(file("backup.json"))
        viewModel.exportBackup(backup)
        assertTrue(backupResult() is BackupJob.Done)

        // A wiped phone.
        runBlocking { withContext(Dispatchers.IO) { app.database.clearAllTables() } }
        viewModel.clearHome()
        viewModel.setPanelCollapsed(false)

        viewModel.importBackup(backup)
        val report = backupResult()
        assertTrue("$report", report is BackupJob.Done)
        assertEquals(claims, runBlocking { app.repository.territories.first() })
        assertEquals(walks, runBlocking { app.walkRepository.walks.first() })
        assertEquals(kept, runBlocking { app.voidedWalkRepository.voidedWalks.first() })
        assertEquals(LatLng(35.1, 33.3), viewModel.home.value)
        assertTrue(viewModel.panelCollapsed.value)

        // Restored a second time, nothing doubles.
        viewModel.importBackup(backup)
        assertTrue(backupResult() is BackupJob.Done)
        assertEquals(claims, runBlocking { app.repository.territories.first() })
        assertEquals(kept, runBlocking { app.voidedWalkRepository.voidedWalks.first() })
    }

    @Test
    fun `a file that isn't a backup is refused, and nothing changes`() {
        claimALoop("Mine")
        val before = runBlocking { app.repository.territories.first() }
        for (text in listOf("", "hello", "{}", "[]", "{\"format\":999}", "\u0000\u0001")) {
            val file = file("bad.json").apply { writeText(text) }
            viewModel.importBackup(Uri.fromFile(file))
            assertTrue("'$text'", backupResult() is BackupJob.Failed)
        }
        viewModel.importBackup(Uri.fromFile(file("missing.json")))
        assertTrue(backupResult() is BackupJob.Failed)
        assertEquals(before, runBlocking { app.repository.territories.first() })
    }

    @Test
    fun `no restore while a walk is running`() {
        TrackingManager.startWalk(relaxedThresholds = true)
        viewModel.importBackup(Uri.fromFile(file("any.json")))
        assertTrue(backupResult() is BackupJob.Failed)
    }

    @Test
    fun `a claim exported as GPX can be walked again from the file`() {
        claimALoop("Exported")
        val claim = runBlocking { app.repository.territories.first().single() }
        val gpx = file("loop.gpx").apply { writeText(GeoExporter.toGpx(claim)) }
        viewModel.importGpx(Uri.fromFile(gpx))
        waitUntil("the import ends") { viewModel.gpxImport.value?.isRunning == false }
        assertTrue("${viewModel.gpxImport.value}", viewModel.gpxImport.value is GpxImport.Done)
        assertTrue(TrackingManager.walk.value.readyToClose)
        TrackingManager.finishWalk()
        val again = TrackingManager.pendingClaim.value!!
        assertEquals(claim.areaSqMeters, again.areaSqMeters, claim.areaSqMeters * 0.01)
    }

    @Test
    fun `an unreadable GPX says so, and one never interrupts a real walk`() {
        viewModel.importGpx(Uri.fromFile(file("missing.gpx")))
        waitUntil("the import ends") { viewModel.gpxImport.value?.isRunning == false }
        assertTrue(viewModel.gpxImport.value is GpxImport.Failed)

        TrackingManager.startWalk()
        TrackingManager.onLocation(LatLng(35.0, 33.0))
        val gpx = file("other.gpx").apply {
            writeText("<gpx>" + loop().joinToString("") { "<trkpt lat=\"${it.lat}\" lon=\"${it.lng}\"/>" } + "</gpx>")
        }
        viewModel.importGpx(Uri.fromFile(gpx))
        assertTrue(viewModel.gpxImport.value is GpxImport.Failed)
        assertEquals(listOf(LatLng(35.0, 33.0)), TrackingManager.walk.value.path)
    }

    @Test
    fun `a walk the phone died on is kept when the next one starts`() {
        runBlocking {
            app.walkProgressRepository.begin(5_000L, "WALK")
            app.walkProgressRepository.append(
                loop().mapIndexed { i, p -> io.app.enclose.data.ProgressPoint(p, 5_000L + i, false, null) },
            )
            app.walkProgressRepository.begin(9_000L, "WALK")
        }
        val kept = runBlocking { app.voidedWalkRepository.voidedWalks.first().single() }
        assertEquals(VoidedWalk.Reason.INTERRUPTED, kept.reason)
        assertEquals(loop(), kept.path)
    }
}
