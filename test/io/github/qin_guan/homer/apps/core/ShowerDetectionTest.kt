package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.bathroom.bathroomShowerDetection
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.BathroomStatusChange
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.minutes

private const val MOTION = "binary_sensor.bathroom_motion_occupancy"
private const val PRESENCE = "input_boolean.bathroom_presence"

class ShowerDetectionTest {
    private lateinit var home: Home

    private fun test(block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            home = Home(clock, noRain())
            app("bathroom-shower-detection") { bathroomShowerDetection(home) }
        },
        given = {
            setState(MOTION, "off")
            setState(PRESENCE, "off")
        },
        block = block,
    )

    private fun status() = home.bathroomStatus.status(BathroomId.Bathroom)

    @Test
    fun `presence without motion for four minutes is a shower`() = test {
        ha.setState(PRESENCE, "on")
        runCurrent()
        assertEquals(BathroomState.Occupied, status())

        advanceTimeBy(3.minutes)
        assertEquals(BathroomState.Occupied, status())
        advanceTimeBy(1.minutes)
        assertEquals(BathroomState.Showering, status())
    }

    @Test
    fun `motion before confirmation prevents a shower`() = test {
        ha.setState(PRESENCE, "on")
        runCurrent()
        advanceTimeBy(2.minutes)
        ha.setState(MOTION, "on")
        advanceTimeBy(10.minutes)
        assertEquals(BathroomState.Occupied, status())
    }

    @Test
    fun `motion ends a shower and reports how long it lasted`() = test {
        val changes = mutableListOf<BathroomStatusChange>()
        val collector = launch { home.bathroomStatus.changes.collect { changes += it } }
        runCurrent()
        ha.setState(PRESENCE, "on")
        advanceTimeBy(4.minutes)
        advanceTimeBy(6.minutes)
        ha.setState(MOTION, "on")
        runCurrent()

        assertEquals(BathroomState.Occupied, status())
        assertEquals(6.minutes, assertNotNull(changes.last().endedShowerDuration))
        collector.cancel()
    }

    @Test
    fun `presence ending ends a shower`() = test {
        ha.setState(PRESENCE, "on")
        advanceTimeBy(4.minutes)
        assertEquals(BathroomState.Showering, status())
        ha.setState(PRESENCE, "off")
        runCurrent()
        assertEquals(BathroomState.Unoccupied, status())
    }

    @Test
    fun `stopping the app does not leave a shower behind`() = test {
        ha.setState(PRESENCE, "on")
        advanceTimeBy(4.minutes)
        assertEquals(BathroomState.Showering, status())
        hearth.stop()
        assertEquals(BathroomState.Occupied, status())
    }
}
