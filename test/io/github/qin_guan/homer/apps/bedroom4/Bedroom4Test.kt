package io.github.qin_guan.homer.apps.bedroom4

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.noRain
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PRESENCE = "input_boolean.bedroom_4_presence"
private const val LIGHT = "input_boolean.bedroom_4_light"
private const val FAN = "input_boolean.bedroom_4_fan"
private const val SWITCH = "switch.bedroom_4_lights"
private const val AIRCON = "climate.daikinap97235"
private const val FAN_SPEED = "input_number.bedroom_4_fan_speed"

class Bedroom4Test {
    private fun lights(start: String, lux: String, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("bedroom4-lights") { bedroom4Lights(home) }
        },
        given = {
            setState(PRESENCE, "off")
            setState("sensor.human_sensor_2a_06ead0_illuminance", lux)
        },
        start = Instant.parse(start),
        block = block,
    )

    @Test
    fun `presence turns on the ceiling light, the light and the fan`() = lights("2026-01-01T12:00:00Z", "0") {
        ha.setState(PRESENCE, "on")
        runCurrent()
        assertServiceCalled("switch", "turn_on", SWITCH)
        assertServiceNotCalled("input_boolean", "turn_on", LIGHT)
        advanceTimeBy(1.seconds)
        assertServiceCalled("input_boolean", "turn_on", LIGHT)
        assertServiceCalled("input_boolean", "turn_on", FAN)
    }

    @Test
    fun `a lit room or the small hours leave the light off`() {
        lights("2026-01-01T12:00:00Z", "12") {
            ha.setState(PRESENCE, "on")
            advanceTimeBy(2.seconds)
            assertServiceCalled("input_boolean", "turn_on", FAN)
            assertServiceNotCalled("input_boolean", "turn_on", LIGHT)
        }
        lights("2026-01-01T03:00:00Z", "0") {
            ha.setState(PRESENCE, "on")
            advanceTimeBy(2.seconds)
            assertServiceCalled("input_boolean", "turn_on", FAN)
            assertServiceNotCalled("input_boolean", "turn_on", LIGHT)
        }
    }

    @Test
    fun `an empty room switches off after three minutes, the ceiling light last`() =
        lights("2026-01-01T12:00:00Z", "0") {
            ha.setState(PRESENCE, "on")
            advanceTimeBy(2.seconds)
            ha.clearServiceCalls()
            ha.setState(PRESENCE, "off")
            advanceTimeBy(3.minutes - 1.seconds)
            // Leaving does not switch anything on again.
            assertEquals(emptyList(), ha.serviceCalls)
            assertServiceNotCalled("input_boolean", "turn_off")
            advanceTimeBy(1.seconds)
            assertServiceCalled("input_boolean", "turn_off", LIGHT)
            assertServiceCalled("input_boolean", "turn_off", FAN)
            assertServiceNotCalled("switch", "turn_off", SWITCH)
            advanceTimeBy(3.seconds)
            assertServiceCalled("switch", "turn_off", SWITCH)
        }

    private fun airconTest(presence: String, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = { app("bedroom4-aircon-fan-speed") { bedroom4AirconFanSpeed() } },
        given = {
            setState(PRESENCE, presence)
            setState(AIRCON, "off")
        },
        block = block,
    )

    private fun HearthTestScope.fanSpeeds() =
        serviceCalls("input_number", "set_value").map { it.data["value"] }

    @Test
    fun `starting the aircon boosts the fan for five minutes`() = airconTest("on") {
        ha.setState(AIRCON, "cool")
        runCurrent()
        assertEquals(listOf(JsonPrimitive(80.0)), fanSpeeds())
        advanceTimeBy(5.minutes)
        assertEquals(listOf(JsonPrimitive(80.0), JsonPrimitive(16.0)), fanSpeeds())
    }

    @Test
    fun `stopping the aircon raises the fan two hours later`() = airconTest("on") {
        ha.setState(AIRCON, "cool")
        advanceTimeBy(6.minutes)
        ha.clearServiceCalls()
        ha.setState(AIRCON, "off")
        advanceTimeBy(119.minutes)
        assertEquals(emptyList(), fanSpeeds())
        advanceTimeBy(1.minutes)
        assertEquals(listOf(JsonPrimitive(32.0)), fanSpeeds())
    }

    @Test
    fun `the fan is left alone when the room is empty`() = airconTest("off") {
        ha.setState(AIRCON, "cool")
        advanceTimeBy(10.minutes)
        assertEquals(emptyList(), fanSpeeds())
    }
}
