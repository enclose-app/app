package io.app.enclose.ui

import android.view.MotionEvent
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.app.enclose.AppTest
import io.app.enclose.R
import io.app.enclose.data.DemoMode
import io.app.enclose.data.SyncStatus
import io.app.enclose.data.Territory
import io.app.enclose.data.VoidedWalk
import io.app.enclose.geo.Geo
import io.app.enclose.geo.LatLng
import io.app.enclose.tracking.ActivityType
import io.app.enclose.tracking.TrackingManager
import io.app.enclose.ui.theme.EncloseTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The screens, drawn from the real database and pressed. The map itself needs a phone. */
class ScreensTest : AppTest() {

    @get:Rule
    val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val viewModel by lazy { viewModel<EncloseViewModel>() }

    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    private fun show(content: @Composable () -> Unit) = compose.setContent { EncloseTheme { content() } }

    private fun waitForText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun claim(id: String, name: String, ring: List<LatLng> = loop()) = Territory(
        id = id, name = name, ring = ring, polygons = Territory.polygonsFromRing(ring),
        areaSqMeters = Geo.polygonAreaSqMeters(ring), perimeterMeters = Geo.pathLengthMeters(ring),
        claimedAtEpochMs = 1_700_000_000_000L, colorHex = "#112233", syncStatus = SyncStatus.PENDING,
    )

    private fun pending() = TrackingManager.PendingClaim(
        id = "p", ring = loop(), areaSqMeters = 12_345.0, perimeterMeters = 1_500.0, distanceToStartMeters = 3.0,
        closedAtEpochMs = 9L, startedAtEpochMs = 1L, elevationGainMeters = 4.0, movingMs = 5L,
        hadSignalGap = true, suggestedName = "Brave Meadow", phoneSteps = 1_200, stepsCoveredGap = true,
    )

    // --- The claim dialog: a loop is offered once, so nothing may lose it by accident.

    @Test
    fun `Back on the claim dialog asks before the loop is thrown away`() {
        var discarded = 0
        show { ClaimDialog(pending(), onClaim = { _, _ -> }, onDiscard = { discarded++ }) }
        compose.onNodeWithText("Brave Meadow").performTextReplacement("My own name")

        // A tap beside it, first: nothing happens.
        val dialog = ShadowDialog.getLatestDialog()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            compose.runOnUiThread { dialog.onTouchEvent(MotionEvent.obtain(0, 0, action, -50f, -50f, 0)) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("My own name").assertExists()

        compose.runOnUiThread { (dialog as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(text(R.string.claim_discard_title)).assertIsDisplayed()
        assertEquals(0, discarded)

        // Thought better of it: the dialog is back, with the name typed so far.
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.onNodeWithText("My own name").assertExists()

        compose.onNodeWithText(text(R.string.claim_discard)).performScrollTo().performClick()
        assertEquals(0, discarded)
        compose.onNodeWithText(text(R.string.claim_discard)).performClick()
        assertEquals(1, discarded)
    }

    @Test
    fun `claiming hands over the name as typed`() {
        val claimed = mutableListOf<String>()
        show { ClaimDialog(pending(), onClaim = { name, _ -> claimed += name }, onDiscard = {}) }
        compose.onNodeWithText("Brave Meadow").performTextReplacement("  Around the lake ")
        compose.onNodeWithText(text(R.string.claim_confirm)).performScrollTo().performClick()
        assertEquals(listOf("Around the lake"), claimed)
    }

    // --- Stop

    @Test
    fun `away from the start, Stop offers the earlier loop first, and every choice does its own thing`() {
        val pressed = mutableListOf<String>()
        val walk = TrackingManager.WalkState(
            isTracking = true, path = loop(), distanceToStartMeters = 420.0, activityType = ActivityType.WALK,
        )
        show {
            StopDialog(
                walk, TrackingManager.EarlierLoop(closedAtEpochMs = null),
                onClaimEarlier = { pressed += "claim" }, onSave = { pressed += "save" },
                onDiscard = { pressed += "discard" }, onDismiss = { pressed += "keep" },
            )
        }
        for (id in listOf(R.string.stop_claim_earlier, R.string.stop_save, R.string.stop_keep_walk, R.string.panel_discard_walk)) {
            compose.onNodeWithText(text(id)).performClick()
        }
        assertEquals(listOf("claim", "save", "keep", "discard"), pressed)
    }

    // --- A walk the phone died on

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the unfinished walk is described, and every choice does its own thing`() {
        val pressed = mutableListOf<String>()
        val walk = UnfinishedWalk(1L, System.currentTimeMillis(), distanceMeters = 1_240.0, ActivityType.RUN)
        show {
            UnfinishedWalkDialog(
                walk, onResume = { pressed += "resume" }, onSave = { pressed += "save" }, onDismiss = { pressed += "later" },
            )
        }
        compose.onNodeWithText(text(R.string.unfinished_title_run)).assertExists()
        compose.onNodeWithText(
            text(
                R.string.unfinished_body,
                app.resources.formatDistance(1_240.0),
                app.resources.formatRelativeDay(walk.lastRecordedAtEpochMs),
            ),
        ).assertExists()
        for (id in listOf(R.string.unfinished_resume_run, R.string.stop_save, R.string.unfinished_later)) {
            compose.onNodeWithText(text(id)).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("resume", "save", "later"), pressed)
    }

    // --- The panel, in every state it can be in

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `the panel draws in every state, folded and open`() {
        val walking = TrackingManager.WalkState(
            isTracking = true, path = loop().take(30), start = loop().first(), current = loop()[29],
            distanceMeters = 900.0, startedAtMs = System.currentTimeMillis() - 600_000, distanceToStartMeters = 300.0,
            hadSignalGap = true, bridgedMeters = 80.0, hasLeftStart = true,
        )
        val states = listOf(
            TrackingManager.WalkState(),
            TrackingManager.WalkState(isTracking = true),
            walking,
            walking.copy(canCloseLoop = true, readyToClose = true, distanceToStartMeters = 4.0),
            walking.copy(recordingFailure = io.app.enclose.tracking.RecordingFailure.PERMISSION),
        )
        val shown = androidx.compose.runtime.mutableStateOf(Triple(states[0], LocationReadiness.READY, false))
        show {
            val (walk, location, collapsed) = shown.value
            Column {
                ControlPanel(
                    walk = walk, testMode = false, injectedWalk = false, askingWatch = false,
                    activityType = ActivityType.WALK, onSelectActivity = {}, location = location, onStart = {},
                    onClaim = {}, onFinishWithoutClaim = {}, onRequestPermission = {}, onOpenAppSettings = {},
                    onOpenLocationSettings = {}, onHowItWorks = {}, collapsed = collapsed, foldable = true,
                    onCollapsedChange = {},
                )
            }
        }
        for (walk in states) for (location in LocationReadiness.entries) for (collapsed in listOf(true, false)) {
            shown.value = Triple(walk, location, collapsed)
            compose.waitForIdle()
        }
        shown.value = Triple(states[0], LocationReadiness.READY, false)
        compose.onNodeWithText(text(R.string.panel_start_walk)).assertIsDisplayed()
        shown.value = Triple(states[2], LocationReadiness.READY, false)
        compose.onNodeWithText(text(R.string.panel_end_walk)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h560dp-mdpi")
    // Text is really measured only in this mode.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `in the largest text on a small phone, the walk can still be started and ended`() {
        val walk = androidx.compose.runtime.mutableStateOf(TrackingManager.WalkState())
        val textScale = androidx.compose.runtime.mutableStateOf(1f)
        show {
            val density = Density(LocalDensity.current.density, textScale.value)
            CompositionLocalProvider(LocalDensity provides density) {
                Box(Modifier.fillMaxSize()) {
                    ControlPanel(
                        walk = walk.value, testMode = false, injectedWalk = false, askingWatch = false,
                        activityType = ActivityType.WALK, onSelectActivity = {}, location = LocationReadiness.READY,
                        onStart = {}, onClaim = {}, onFinishWithoutClaim = {}, onRequestPermission = {},
                        onOpenAppSettings = {}, onOpenLocationSettings = {}, onHowItWorks = {}, collapsed = false,
                        foldable = true, onCollapsedChange = {}, modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        val walking = TrackingManager.WalkState(
            isTracking = true, path = loop().take(30), start = loop().first(), current = loop()[29],
            distanceMeters = 900.0, startedAtMs = System.currentTimeMillis() - 600_000, distanceToStartMeters = 300.0,
            hadSignalGap = true, bridgedMeters = 80.0, hasLeftStart = true, accuracyMeters = 12f,
        )
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            textScale.value = scale
            walk.value = TrackingManager.WalkState()
            compose.onNodeWithText(text(R.string.panel_start_walk)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            walk.value = walking
            compose.onNodeWithText(text(R.string.panel_end_walk)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            walk.value = walking.copy(canCloseLoop = true, readyToClose = true)
            compose.onNodeWithText(text(R.string.panel_close_and_claim)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithText(text(R.string.panel_stop_without_claim)).assertIsDisplayed()
        }
    }

    // --- Claims

    @Test
    fun `a claim can be renamed and annotated, and Delete asks first`() {
        runBlocking { app.repository.claim(claim("a", "Old name")) }
        val deleted = mutableListOf<String>()
        show { TerritoryDetailScreen("a", onBack = {}, onDelete = { deleted += it.id }, viewModel = viewModel) }
        waitForText("Old name")

        compose.onNodeWithContentDescription(text(R.string.territory_rename)).performClick()
        compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(isDialog()))
            .performTextReplacement("New name")
        compose.onNodeWithText(text(R.string.common_save)).performClick()
        waitForText("New name")

        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("sunny")
        compose.onNodeWithText(text(R.string.territory_notes_save)).performScrollTo().performClick()
        waitForText(text(R.string.territory_notes_saved))
        val row = runBlocking { app.database.territoryDao().all().single() }
        assertEquals("New name" to "sunny", row.name to row.notes)

        compose.onNodeWithContentDescription(text(R.string.territory_more_actions)).performClick()
        compose.onNodeWithText(text(R.string.territory_delete)).performClick()
        assertTrue(deleted.isEmpty())
        compose.onNodeWithText(text(R.string.territory_delete_body, "New name")).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.territory_delete_confirm)).performClick()
        assertEquals(listOf("a"), deleted)
    }

    @Test
    fun `the claims list draws, empty and with odd claims in it`() {
        val claims = androidx.compose.runtime.mutableStateOf(emptyList<Territory>())
        show {
            TerritoryListSheet(
                territories = claims.value, totalAreaSqMeters = 5.0, climbById = mapOf("a" to 12.0),
                sort = TerritorySort.LARGEST, onSortChange = {}, onDismiss = {}, onSelect = {}, onShowOnMap = {},
                onRename = { _, _ -> }, onDelete = {},
            )
        }
        compose.onNodeWithText(text(R.string.list_empty_title)).assertExists()
        claims.value = listOf(
            claim("a", "Park"), claim("b", "x".repeat(200)), claim("c", "Point", List(5) { LatLng(35.0, 33.0) }),
            claim("d", "No ring", emptyList()), claim("e", "Bad colour").copy(colorHex = "oops"),
        )
        compose.onNodeWithText("Park").assertExists()
    }

    // --- Profile

    @Test
    fun `the profile draws a full history, and a kept walk is deleted only when confirmed`() {
        runBlocking {
            DemoMode.seedIfEmpty(app.database, System.currentTimeMillis())
            app.voidedWalkRepository.voidedWalks.first().forEach { app.voidedWalkRepository.delete(it.id) }
            app.voidedWalkRepository.save(
                VoidedWalk(
                    id = "k", path = loop(), startedAtEpochMs = 1L, voidedAtEpochMs = 1_700_000_000_000L,
                    distanceMeters = 700.0, reason = VoidedWalk.Reason.INTERRUPTED,
                ),
            )
        }
        val profile = viewModel<ProfileViewModel>()
        show { ProfileScreen(onBack = {}, viewModel = profile, encloseViewModel = viewModel) }
        waitForText(text(R.string.voided_title))
        compose.onNodeWithText(text(R.string.voided_reason_interrupted), substring = true).performScrollTo().assertIsDisplayed()

        val delete = compose.onNodeWithContentDescription(text(R.string.voided_delete))
        delete.performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.voided_delete_keep)).performClick()
        assertEquals(listOf("k"), runBlocking { app.database.voidedWalkDao().allIds() })
        delete.performClick()
        compose.onNodeWithText(text(R.string.voided_delete_confirm)).performClick()
        waitUntil("it is deleted") { app.database.voidedWalkDao().allIds().isEmpty() }
    }

    @Test
    fun `the profile of a new phone draws`() {
        val profile = viewModel<ProfileViewModel>()
        show { ProfileScreen(onBack = {}, viewModel = profile, encloseViewModel = viewModel) }
        compose.onNodeWithText(text(R.string.highlights_empty_title)).performScrollTo().assertIsDisplayed()
        waitUntil("a guest name is given") { app.database.profileDao().get() != null }
    }

    // --- Reports

    @Test
    fun `every import and backup report draws`() {
        val import = androidx.compose.runtime.mutableStateOf<GpxImport?>(null)
        val backup = androidx.compose.runtime.mutableStateOf<BackupJob?>(null)
        show {
            GpxImportDialogs(import.value) {}
            BackupDialogs(backup.value) {}
        }
        for (state in listOf(
            GpxImport.Reading, GpxImport.Replaying(0, 0), GpxImport.Replaying(3, 9),
            GpxImport.Done("head", "detail", loop()), GpxImport.Failed("why"),
        )) {
            import.value = state
            compose.waitForIdle()
        }
        compose.onNodeWithText("why").assertIsDisplayed()
        import.value = null
        for (state in listOf(BackupJob.Exporting, BackupJob.Importing, BackupJob.Done("head", "detail"), BackupJob.Failed("because"))) {
            backup.value = state
            compose.waitForIdle()
        }
        compose.onNodeWithText("because").assertIsDisplayed()
    }

    @Test
    fun `the explainer draws`() {
        show { HowItWorksSheet {} }
        compose.onNodeWithText(text(R.string.how_title)).assertExists()
    }
}
