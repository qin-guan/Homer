package io.github.qin_guan.homer.apps.livingroom

import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.noRain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun zone(n: Int) = "binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_$n"
private const val FAN = "fan.living_room_kdk"
private const val LIGHT = "light.living_room_kdk"
private const val LAUNDRY = "input_boolean.liang_yi_mo_shi"
private const val TEMPERATURE = "sensor.daikinap16703_inside_temperature"
private const val LIGHT_LEVEL = "sensor.presence_sensor_fp2_b4c4_light_sensor_light_level"
private const val HUB = "media_player.nesthub1cef"

class LivingRoomTest {
    @Test
    fun `fan starts after ten seconds of presence unless it is too cold`() = runHearthTest(
        configure = { app("living-room-fan") { livingRoomFan() } },
        given = {
            setState(zone(2), "off")
            setState(zone(3), "off")
            setState(LAUNDRY, "off")
            setState(TEMPERATURE, "28")
        },
    ) {
        ha.clearServiceCalls()
        ha.setState(zone(2), "on")
        advanceTimeBy(9.seconds)
        assertServiceNotCalled("fan", "turn_on")
        advanceTimeBy(1.seconds)
        assertServiceCalled("fan", "turn_on", FAN)

        ha.clearServiceCalls()
        ha.setState(TEMPERATURE, "25")
        runCurrent()
        assertServiceCalled("fan", "turn_off", FAN)

        ha.setState(zone(2), "off")
        ha.setState(zone(2), "on")
        advanceTimeBy(10.seconds)
        assertServiceNotCalled("fan", "turn_on")
    }

    @Test
    fun `fan stops a minute after everyone leaves, but laundry mode leaves it alone`() = runHearthTest(
        configure = { app("living-room-fan") { livingRoomFan() } },
        given = {
            setState(zone(2), "on")
            setState(zone(3), "off")
            setState(LAUNDRY, "off")
            setState(TEMPERATURE, "28")
        },
    ) {
        ha.setState(zone(2), "off")
        advanceTimeBy(59.seconds)
        assertServiceNotCalled("fan", "turn_off")
        advanceTimeBy(1.seconds)
        assertServiceCalled("fan", "turn_off", FAN)

        ha.clearServiceCalls()
        ha.setState(LAUNDRY, "on")
        ha.setState(zone(3), "on")
        advanceTimeBy(1.minutes)
        ha.setState(zone(3), "off")
        advanceTimeBy(5.minutes)
        assertTrue(ha.serviceCalls.isEmpty())
    }

    @Test
    fun `light turns on in the dark and off three minutes after leaving`() = runHearthTest(
        configure = { app("living-room-light") { livingRoomLight() } },
        given = {
            setState(zone(2), "off")
            setState(LAUNDRY, "off")
            setState(LIGHT_LEVEL, "3")
            setState("binary_sensor.human_sensor_2a_872668_any_presence", "off")
        },
    ) {
        ha.clearServiceCalls()
        ha.setState(zone(2), "on")
        runCurrent()
        assertServiceCalled("light", "turn_on", LIGHT)

        ha.setState(zone(2), "off")
        advanceTimeBy(3.minutes - 1.seconds)
        assertServiceNotCalled("light", "turn_off")
        advanceTimeBy(1.seconds)
        assertServiceCalled("light", "turn_off", LIGHT)
    }

    @Test
    fun `light stays off in daylight`() = runHearthTest(
        configure = { app("living-room-light") { livingRoomLight() } },
        given = {
            setState(zone(2), "off")
            setState(LAUNDRY, "off")
            setState(LIGHT_LEVEL, "50")
        },
    ) {
        ha.setState(zone(2), "on")
        advanceTimeBy(10.minutes)
        assertServiceNotCalled("light", "turn_on")
    }

    @Test
    fun `switch toggles the light on a single press and ignores presses it does not know`() = runHearthTest(
        configure = { app("living-room-light-switch") { livingRoomLightSwitch() } },
        given = { setState("event.living_room_lights_action", "t0", buildJsonObject { put("event_type", "single_center") }) },
    ) {
        ha.setState("event.living_room_lights_action", "t1", buildJsonObject { put("event_type", "single_center") })
        runCurrent()
        assertServiceCalled("light", "toggle", LIGHT)
        ha.clearServiceCalls()
        ha.setState("event.living_room_lights_action", "t2", buildJsonObject { put("event_type", "hold_center") })
        runCurrent()
        assertTrue(ha.serviceCalls.isEmpty())
    }

    @Test
    fun `casts only when the rules allow it`() {
        val idle = 3.hours
        assertTrue(shouldCast(occupied = true, "off", "E8C28D3C", idle))
        assertTrue(shouldCast(occupied = true, "off", null, IDLE_BEFORE_CAST))
        // The hub's own screens read as "off" too, so someone tapping through them must not be cast over.
        assertFalse(shouldCast(occupied = true, "off", null, 5.seconds))
        assertFalse(shouldCast(occupied = true, "off", null, IDLE_BEFORE_CAST - 1.seconds))
        assertFalse(shouldCast(occupied = false, "off", "E8C28D3C", idle))
        assertFalse(shouldCast(occupied = true, "playing", DASHBOARD_APP_ID, idle))
        assertFalse(shouldCast(occupied = true, "off", DASHBOARD_APP_ID, idle))
        for (state in listOf("playing", "paused", "idle")) assertFalse(shouldCast(true, state, "CC32E753", idle))
        assertFalse(shouldCast(occupied = true, "unavailable", null, idle))
        assertFalse(shouldCast(occupied = true, null, null, idle))
    }

    @Test
    fun `casts the dashboard once the hub has been idle, and not again within the cooldown`() = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("living-room-google-home") { livingRoomGoogleHome(home) }
        },
        given = {
            setState(HUB, "off")
            setState(zone(1), "on")
            setState(zone(2), "off")
        },
    ) {
        advanceTimeBy(4.minutes + 59.seconds)
        assertServiceNotCalled("media_player", "play_media")
        advanceTimeBy(1.seconds)
        val cast = assertServiceCalled("media_player", "play_media", HUB)
        assertEquals(JsonPrimitive("google-home"), (cast.data["media"] as JsonObject)["media_content_id"])

        advanceTimeBy(10.seconds)
        ha.setState(zone(2), "on")
        runCurrent()
        assertEquals(1, serviceCalls("media_player", "play_media").size)
    }

    @Test
    fun `does not cast with nobody around`() = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("living-room-google-home") { livingRoomGoogleHome(home) }
        },
        given = {
            setState(HUB, "off")
            setState(zone(1), "off")
        },
    ) {
        advanceTimeBy(1.hours)
        assertServiceNotCalled("media_player", "play_media")
    }
}
