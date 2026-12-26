package io.app.enclose.tracking

import io.app.enclose.data.ProgressPoint
import io.app.enclose.data.ProgressSteps
import io.app.enclose.data.WalkProgressStore
import io.app.enclose.geo.LatLng
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hundreds of random walks — spikes, silences, late and repeated fixes, drives,
 * steps from two sources, a disk that fails now and then, the app being killed —
 * and the promises that have to hold whatever happens in them.
 */
class TrackingSoakTest {

    @After
    fun reset() {
        TrackingManager.cancelWalk()
        TrackingManager.clearPending()
        TrackingManager.unsaved.value.forEach { TrackingManager.markSaved(it.id) }
    }

    /** Storage as the database keeps it, which refuses some writes. */
    private class Disk(private val random: Random, private val failureShare: Double) : WalkProgressStore {
        var startedAt: Long? = null
        val points = mutableListOf<ProgressPoint>()
        val steps = mutableListOf<ProgressSteps>()
        var gain = 0.0
        var movingMs = 0L
        var failing = true
        private fun write(block: () -> Unit) {
            if (failing && random.nextDouble() < failureShare) throw java.io.IOException("disk is full")
            block()
        }
        private fun empty() { startedAt = null; points.clear(); steps.clear(); gain = 0.0; movingMs = 0L }
        override suspend fun begin(startedAtEpochMs: Long, activityTypeName: String) =
            write { empty(); startedAt = startedAtEpochMs }
        override suspend fun append(points: List<ProgressPoint>) = write { this.points += points }
        override suspend fun appendSteps(steps: List<ProgressSteps>) = write { this.steps += steps }
        override suspend fun setTotals(elevationGainMeters: Double, movingMs: Long) =
            write { gain = elevationGainMeters; this.movingMs = movingMs }
        override suspend fun clear(startedAtEpochMs: Long) = write { if (startedAt == startedAtEpochMs) empty() }
    }

    private fun check(what: String, state: TrackingManager.WalkState) {
        assertEquals("$what: every point has its evidence", state.path.size, state.track.size)
        for ((name, value) in listOf(
            "distance" to state.distanceMeters, "on foot" to state.onFootMeters, "bridged" to state.bridgedMeters,
            "climb" to state.elevationGainMeters, "share" to state.bridgedShare,
        )) assertTrue("$what: $name is $value", value.isFinite() && value >= 0.0)
        assertTrue("$what: on foot within the distance", state.onFootMeters <= state.distanceMeters + 1e-6)
        assertTrue("$what: moving time", state.movingMs >= 0)
        assertTrue("$what: start on the path", state.path.isEmpty() || state.start == state.path[state.startIndex])
        state.doubtfulRuns.forEach { assertTrue("$what: $it in the path", it.first >= 0 && it.last < state.path.size) }
        assertTrue("$what: a state no one can reach", !state.readyToClose || state.canCloseLoop)
    }

    @Test
    fun `whatever a walk goes through, it is recorded, stored and kept`() = runBlocking {
        var claims = 0
        var kept = 0
        for (seed in 1..400) {
            val random = Random(seed)
            val what = "walk $seed"
            val disk = Disk(random, failureShare = if (seed % 3 == 0) 0.2 else 0.0)
            var recorder = WalkProgressRecorder(disk)
            suspend fun record() = try {
                recorder.onState(TrackingManager.walk.value)
            } catch (_: java.io.IOException) {
            }

            TrackingManager.unsaved.value.forEach { TrackingManager.markSaved(it.id) }
            TrackingManager.clearPending()
            TrackingManager.startWalk(activityType = ActivityType.WALK)
            var elapsed = 1_000_000L * seed
            val epochBase = 1_700_000_000_000L
            var angle = 0.0
            var radius = 0.0015
            var lastSteps = epochBase + elapsed
            val turns = random.nextDouble(0.3, 2.2)
            while (angle < turns * 2 * Math.PI) {
                val speed = if (random.nextInt(40) == 0) 20.0 else random.nextDouble(0.5, 2.0)
                val dt = if (random.nextInt(60) == 0) random.nextLong(46_000, 400_000) else random.nextLong(1_000, 5_000)
                elapsed += dt
                angle += speed * dt / 1000.0 / 160.0
                radius += random.nextDouble(-2e-6, 2e-6)
                val spike = if (random.nextInt(50) == 0) random.nextDouble(-0.01, 0.01) else 0.0
                val at = LatLng(35.145 + radius * cos(angle) + spike, 33.34 + radius * sin(angle))
                repeat(if (random.nextInt(30) == 0) 3 else 1) {
                    TrackingManager.onLocation(
                        point = at,
                        accuracyMeters = listOf(null, 5f, 12f, 49f, 51f, 400f, Float.NaN).random(random),
                        speedMps = listOf(null, 1.4f, Float.NaN, -1f, 30f).random(random),
                        // Now and then a fix from before the last one.
                        atElapsedMs = if (random.nextInt(40) == 0) elapsed - 9_000 else elapsed,
                        motion = MotionSample(
                            MotionActivity.entries.random(random), random.nextInt(101), random.nextInt(101), elapsed,
                        ).takeIf { random.nextBoolean() },
                        altitudeMeters = listOf(null, 100.0 + random.nextDouble(30.0), Double.NaN, -9e9).random(random),
                        atEpochMs = (epochBase + elapsed).takeIf { random.nextInt(20) != 0 },
                    )
                }
                if (random.nextInt(4) == 0) {
                    val until = epochBase + elapsed
                    val source = StepSource.entries.random(random)
                    TrackingManager.onSteps(StepInterval(source, lastSteps, until, random.nextInt(-2, 40)))
                    if (random.nextBoolean()) lastSteps = until
                }
                check(what, TrackingManager.walk.value)
                record()

                if (random.nextInt(150) == 0 && disk.points.isNotEmpty()) {
                    // The app is killed, and Android restarts the recorder from the disk.
                    disk.failing = false
                    val restored = TrackingManager.restore(
                        path = disk.points.map { it.position },
                        startedAtMs = disk.startedAt!!,
                        activityType = ActivityType.WALK,
                        elevationGainMeters = disk.gain,
                        movingMs = disk.movingMs,
                        track = disk.points.map { p ->
                            TrackPoint(p.atEpochMs, p.afterGap, MotionEvidence.entries.firstOrNull { it.name == p.motion })
                        },
                        steps = disk.steps.map {
                            StepInterval(StepSource.valueOf(it.source), it.fromEpochMs, it.toEpochMs, it.steps)
                        },
                    )
                    assertTrue(what, restored)
                    check("$what, restored", TrackingManager.walk.value)
                    recorder = WalkProgressRecorder(disk)
                    recorder.adopt(disk.startedAt!!, disk.points.size, disk.gain, disk.movingMs, disk.steps.size)
                    disk.failing = true
                }
            }

            // Once the disk works, what is on it is the walk, point for point.
            disk.failing = false
            val state = TrackingManager.walk.value
            record()
            if (state.path.isNotEmpty()) {
                assertEquals(what, state.path, disk.points.map { it.position })
                assertEquals(what, state.track.map { it.atEpochMs to it.afterGap }, disk.points.map { it.atEpochMs to it.afterGap })
                assertEquals(what, state.steps.size, disk.steps.size)
                assertEquals(what, state.movingMs, disk.movingMs)
            }

            // Stop: one walk, handed over whole.
            if (random.nextBoolean()) TrackingManager.finishWalk() else TrackingManager.saveWalk()
            assertTrue(what, !TrackingManager.walk.value.isTracking)
            if (state.path.size < 2) continue
            when (val ended = TrackingManager.unsaved.value.single()) {
                is TrackingManager.EndedWalk.Closed -> {
                    claims++
                    val claim = ended.claim
                    assertTrue("$what: ring", claim.ring.size >= 3 && state.path.containsAll(claim.ring))
                    assertTrue("$what: area ${claim.areaSqMeters}", claim.areaSqMeters.isFinite() && claim.areaSqMeters >= 0)
                    assertTrue("$what: share", claim.bridgedShare in 0.0..LoopVerdict.MAX_BRIDGED_SHARE + 1e-9)
                    assertEquals("$what: nothing recorded is dropped", state.path, claim.recordedTrack ?: claim.ring)
                }
                is TrackingManager.EndedWalk.Unclaimed -> {
                    kept++
                    assertEquals("$what: nothing recorded is dropped", state.path, ended.recording.path)
                }
            }
        }
        assertTrue("both endings were seen: $claims claims, $kept kept", claims > 20 && kept > 20)
    }
}
