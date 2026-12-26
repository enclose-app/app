package io.app.enclose

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.work.Configuration
import androidx.work.WorkManager
import io.app.enclose.data.EncloseDatabase
import io.app.enclose.geo.LatLng
import io.app.enclose.tracking.TrackingManager
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A test that runs the real [EncloseApp]: its database, repositories and view
 * models, on a computer. Only MapLibre is left out ([NoMapLibre]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = EncloseApp::class,
    shadows = [NoMapLibre::class],
    instrumentedPackages = ["org.maplibre.android"],
)
abstract class AppTest {

    protected val app get() = RuntimeEnvironment.getApplication() as EncloseApp

    /** Holds the view models; clearing it is what closing the activity does to them. */
    protected val screen = ViewModelStore()

    protected inline fun <reified T : ViewModel> viewModel(): T =
        ViewModelProvider(screen, ViewModelProvider.AndroidViewModelFactory(app as Application))[T::class.java]

    @Before
    fun startIdle() {
        forgetWalks()
        // Takes jobs and never runs them: uploads and tile downloads aren't what
        // these tests are about, and would outlive the database they read.
        runCatching { WorkManager.initialize(app, Configuration.Builder().setExecutor { }.build()) }
    }

    @After
    fun closeApp() {
        forgetWalks()
        screen.clear()
        // Its database is held for the life of the process: let go of it, so the
        // next test gets an app, and a file, of its own.
        app.applicationScope.cancel()
        app.database.close()
        EncloseDatabase::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        app.deleteDatabase("enclose.db")
    }

    private fun forgetWalks() {
        TrackingManager.cancelWalk()
        TrackingManager.clearPending()
        TrackingManager.unsaved.value.forEach { TrackingManager.markSaved(it.id) }
    }

    /** Lets the main thread and the database's threads get on with it until [done]. */
    protected fun waitUntil(what: String, done: suspend () -> Boolean) {
        val giveUpAt = System.nanoTime() + 10_000_000_000L
        while (!runBlocking { done() }) {
            assertTrue("timed out waiting: $what", System.nanoTime() < giveUpAt)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** A loop round ([lat], [lng]), as map taps would walk it: never judged. */
    protected fun walkALoop(lat: Double = 35.145, lng: Double = 33.340, radiusDeg: Double = 0.002) {
        TrackingManager.startWalk(relaxedThresholds = true)
        loop(lat, lng, radiusDeg).forEach { TrackingManager.onLocation(it) }
    }

    protected fun loop(lat: Double = 35.145, lng: Double = 33.340, radiusDeg: Double = 0.002, points: Int = 60) =
        (0..points).map { i ->
            val a = 2 * Math.PI * i / points
            LatLng(lat + radiusDeg * cos(a), lng + radiusDeg * sin(a))
        }

    protected fun file(name: String): File = File(app.cacheDir, name)
}
