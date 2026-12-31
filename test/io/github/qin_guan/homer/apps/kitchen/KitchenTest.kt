package io.github.qin_guan.homer.apps.kitchen

import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.noRain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val SENSOR = "binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_6"
private const val RIGHT = "switch.kitchen_lights_right"
private const val LEFT = "switch.kitchen_lights_left"
private const val ACTION = "event.kitchen_lights_action"

private fun press(type: String) = buildJsonObject { put("event_type", type) }

class KitchenTest {
    @Test
    fun `lighting preference keeps the strict boundaries and the gap after midnight`() {
        fun at(h: Int, m: Int) = lightingPreference(LocalTime.of(h, m))
        assertEquals(KitchenLightingPreference.All, at(12, 0))
        assertEquals(KitchenLightingPreference.NightLight, at(21, 30))
        assertEquals(KitchenLightingPreference.NightLight, at(23, 59))
        assertEquals(KitchenLightingPreference.NightLight, at(0, 0))
        assertEquals(KitchenLightingPreference.NightLight, at(1, 59))
        assertEquals(KitchenLightingPreference.Disabled, at(2, 0))
        assertEquals(KitchenLightingPreference.Disabled, at(5, 29))
        assertEquals(KitchenLightingPreference.All, at(5, 30))
    }

    @Test
    fun `presence turns the lights on and leaving turns them all off after a minute`() = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("kitchen-lights") { kitchenLights(home) }
        },
        given = { setState(SENSOR, "off") },
    ) {
        assertServiceCalled("switch", "turn_off") // nobody is there at start
        ha.clearServiceCalls()

        ha.setState(SENSOR, "on")
        runCurrent()
        assertEquals(listOf(RIGHT), serviceCalls("switch", "turn_on").single().entityIds)

        ha.setState(SENSOR, "off")
        advanceTimeBy(59.seconds)
        assertServiceNotCalled("switch", "turn_off")
        advanceTimeBy(1.seconds)
        assertEquals(setOf(RIGHT, LEFT), serviceCalls("switch", "turn_off").single().entityIds.toSet())
    }

    @Test
    fun `lights stay on when presence returns within the minute`() = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("kitchen-lights") { kitchenLights(home) }
        },
        given = { setState(SENSOR, "on") },
    ) {
        ha.setState(SENSOR, "off")
        advanceTimeBy(30.seconds)
        ha.setState(SENSOR, "on")
        advanceTimeBy(5.minutes)
        assertServiceNotCalled("switch", "turn_off")
    }

    @Test
    fun `the switch toggles the lights, and a press restored after a reconnect does nothing`() = runHearthTest(
        configure = { app("kitchen-light-switch") { kitchenLightSwitch() } },
        given = { setState(ACTION, "2026-01-01T11:00:00", press("single_left")) },
    ) {
        ha.setState(ACTION, "2026-01-01T12:00:00", press("single_left"))
        runCurrent()
        assertEquals(listOf(LEFT), serviceCalls("switch", "toggle").single().entityIds)

        ha.clearServiceCalls()
        ha.setState(ACTION, "2026-01-01T12:00:01", press("double_left"))
        runCurrent()
        assertEquals(listOf("switch.dining_table_lights"), serviceCalls("switch", "toggle").single().entityIds)

        ha.clearServiceCalls()
        ha.setState(ACTION, "unavailable")
        runCurrent()
        ha.setState(ACTION, "2026-01-01T12:00:01.5", press("single_left"))
        runCurrent()
        assertServiceNotCalled("switch", "toggle")
    }

    @Test
    fun `the fan follows presence`() = runHearthTest(
        configure = { app("kitchen-fan") { kitchenFan() } },
        given = { setState(SENSOR, "off") },
    ) {
        assertServiceCalled("fan", "turn_off", "fan.dmaker_sg_468230018_1c_s_2_fan")
        ha.setState(SENSOR, "on")
        runCurrent()
        assertServiceCalled("fan", "turn_on", "fan.dmaker_sg_468230018_1c_s_2_fan")
    }
}
