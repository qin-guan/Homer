package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.bathroom.bathroomLights
import io.github.qin_guan.homer.apps.masterbathroom.masterBathroomLights
import io.github.qin_guan.homer.noRain
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val MORNING = Instant.parse("2026-01-01T07:00:00Z")
private val EVENING = Instant.parse("2026-01-01T19:00:00Z")

class PresenceLightsTest {
    private fun bathroom(start: Instant, lux: String, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("bathroom-lights") { bathroomLights(home) }
        },
        given = {
            setState("input_boolean.bathroom_presence", "off")
            setState("sensor.bathroom_motion_illuminance", lux)
        },
        start = start,
        block = block,
    )

    private fun masterBathroom(start: Instant, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("master-bathroom-lights") { masterBathroomLights(home) }
        },
        given = {
            setState("input_boolean.master_bathroom_presence", "off")
            setState("sensor.master_bathroom_sink_motion_illuminance", "150")
            setState("sensor.master_bathroom_toilet_motion_illuminance", "80")
        },
        start = start,
        block = block,
    )

    @Test
    fun `daytime presence turns on the center light only`() = bathroom(MORNING, lux = "3") {
        ha.setState("input_boolean.bathroom_presence", "on")
        runCurrent()
        assertServiceCalled("switch", "turn_on", "switch.bathroom_lights_center")
        assertServiceNotCalled("switch", "turn_on", "switch.bathroom_lights_left")
    }

    @Test
    fun `evening presence turns on the center and left lights`() = bathroom(EVENING, lux = "3") {
        ha.setState("input_boolean.bathroom_presence", "on")
        runCurrent()
        assertServiceCalled("switch", "turn_on", "switch.bathroom_lights_center")
        assertServiceCalled("switch", "turn_on", "switch.bathroom_lights_left")
    }

    @Test
    fun `a bright room keeps its lights off`() = bathroom(MORNING, lux = "26") {
        ha.setState("input_boolean.bathroom_presence", "on")
        runCurrent()
        assertServiceNotCalled("switch", "turn_on")
    }

    @Test
    fun `the lights go off after the room has been empty for 90 seconds`() = bathroom(MORNING, lux = "3") {
        ha.setState("input_boolean.bathroom_presence", "on")
        runCurrent()
        ha.setState("input_boolean.bathroom_presence", "off")
        advanceTimeBy(89.seconds)
        assertServiceNotCalled("switch", "turn_off")
        advanceTimeBy(1.seconds)
        for (side in listOf("center", "left", "right")) assertServiceCalled("switch", "turn_off", "switch.bathroom_lights_$side")
    }

    @Test
    fun `master bathroom is judged by its darkest sensor and has its own lights`() = masterBathroom(EVENING) {
        ha.setState("input_boolean.master_bathroom_presence", "on")
        runCurrent()
        // 80 lux is below the 100 lux threshold even though the other sensor reads 150.
        assertServiceCalled("switch", "turn_on", "switch.master_bathroom_lights_left")
        assertServiceCalled("switch", "turn_on", "switch.master_bathroom_lights_right")
        assertServiceNotCalled("switch", "turn_on", "switch.master_bathroom_lights_center")
    }
}
