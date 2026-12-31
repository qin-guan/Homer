package io.github.qin_guan.homer.dashboard

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplianceCycleTrackerTest {
    private val start = LocalDateTime.of(2026, 10, 10, 9, 0)
    private var time = start

    /** Feeds one reading a minute: each step holds that draw for that many minutes. */
    private fun ApplianceCycleTracker.feed(vararg steps: Pair<Int, Double?>) {
        for ((minutes, watts) in steps) {
            repeat(minutes) {
                update(time, watts)
                time = time.plusMinutes(1)
            }
        }
    }

    @Test
    fun `a wash finishes once the draw stays low`() {
        val tracker = ApplianceCycleTracker.washingMachine()
        tracker.feed(2 to 0.0, 45 to 450.0, 7 to 1.0)

        assertEquals(ApplianceStatus.Finished, tracker.status)
        assertEquals(start.plusMinutes(2), tracker.startedAt)
        assertEquals(start.plusMinutes(47), tracker.finishedAt)
    }

    @Test
    fun `a soak in the middle of a wash does not finish it`() {
        val tracker = ApplianceCycleTracker.washingMachine()
        tracker.feed(20 to 450.0, 4 to 2.0, 20 to 450.0)

        assertEquals(ApplianceStatus.Running, tracker.status)
    }

    @Test
    fun `standby draw between the thresholds keeps the cycle running`() {
        val tracker = ApplianceCycleTracker.washingMachine()
        tracker.feed(20 to 450.0, 15 to 8.0)

        assertEquals(ApplianceStatus.Running, tracker.status)
    }

    @Test
    fun `a short blip is not a cycle`() {
        val tracker = ApplianceCycleTracker.washingMachine()
        tracker.feed(3 to 300.0, 6 to 0.0)

        assertEquals(ApplianceStatus.Idle, tracker.status)
        assertEquals(null, tracker.finishedAt)
    }

    @Test
    fun `an unavailable plug leaves the cycle alone`() {
        val tracker = ApplianceCycleTracker.dishwasher()
        tracker.feed(30 to 1800.0, 60 to null)

        assertEquals(ApplianceStatus.Running, tracker.status)
    }

    @Test
    fun `a new cycle clears the previous finish`() {
        val tracker = ApplianceCycleTracker.washingMachine()
        tracker.feed(30 to 450.0, 6 to 0.0)
        assertEquals(ApplianceStatus.Finished, tracker.status)

        tracker.feed(5 to 450.0)

        assertEquals(ApplianceStatus.Running, tracker.status)
        assertEquals(null, tracker.finishedAt)
    }
}
