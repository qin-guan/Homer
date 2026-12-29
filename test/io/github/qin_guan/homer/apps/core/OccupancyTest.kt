package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.test.FakeHomeAssistant
import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.bathroom.bathroomPresence
import io.github.qin_guan.homer.noRain
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val MOTION = "binary_sensor.bathroom_motion_occupancy"
private const val DOOR = "binary_sensor.bathroom_door_contact"
private const val PRESENCE = "input_boolean.bathroom_presence"
private const val LAST_PRESENCE = "input_datetime.bathroom_last_presence"

private val START = Instant.parse("2026-01-01T12:00:00Z")

class OccupancyTest {
    private fun test(
        door: String = "off",
        lastPresence: Instant,
        presence: String = "on",
        block: suspend HearthTestScope.() -> Unit,
    ) = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("bathroom-presence") { bathroomPresence(home) }
        },
        given = { given(door, lastPresence, presence) },
        start = START,
        block = block,
    )

    private fun FakeHomeAssistant.given(door: String, lastPresence: Instant, presence: String) {
        setState(DOOR, door)
        setState(MOTION, "on")
        setState(PRESENCE, presence)
        setState(LAST_PRESENCE, "x", buildJsonObject { put("timestamp", lastPresence.epochSeconds.toDouble()) })
    }

    @Test
    fun `motion in an empty room sets presence and the time`() = test(lastPresence = START - 60.seconds, presence = "off") {
        ha.setState(MOTION, "off")
        runCurrent()
        ha.setState(MOTION, "on")
        runCurrent()

        assertServiceCalled("input_boolean", "turn_on", PRESENCE)
        val call = assertServiceCalled("input_datetime", "set_datetime", LAST_PRESENCE)
        assertEquals(JsonPrimitive(now.epochSeconds), call.data["timestamp"])
    }

    @Test
    fun `presence ends when the door changed after the last presence and motion started near it`() =
        test(lastPresence = START - 60.seconds) {
            ha.setState(MOTION, "off")
            runCurrent()
            assertServiceCalled("input_boolean", "turn_off", PRESENCE)
        }

    @Test
    fun `presence stays when someone was seen after the door last changed`() =
        test(lastPresence = START + 10.seconds) {
            ha.setState(MOTION, "off")
            runCurrent()
            assertServiceNotCalled("input_boolean", "turn_off")
        }

    @Test
    fun `presence ends when the door is not closed`() = test(door = "on", lastPresence = START + 10.seconds) {
        ha.setState(MOTION, "off")
        runCurrent()
        assertServiceCalled("input_boolean", "turn_off", PRESENCE)
    }

    @Test
    fun `presence that is already off is left alone`() = test(lastPresence = START - 60.seconds, presence = "off") {
        ha.setState(MOTION, "off")
        runCurrent()
        assertServiceNotCalled("input_boolean", "turn_off")
    }
}
