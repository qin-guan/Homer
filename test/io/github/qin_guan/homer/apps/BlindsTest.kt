package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.balcony.blinds
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.BlindCommand
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val STATE = "input_text.balcony_blinds_state"
private const val MID_CONTACT = "binary_sensor.balcony_blind_1_mid_contact_contact"

private fun HearthTestScope.remoteCommands() = serviceCalls("remote", "send_command").map { it.data.getValue("command").jsonPrimitive.content }

private fun HearthTestScope.savedPositions() = serviceCalls("input_text", "set_value").last().data.getValue("value").jsonPrimitive.content

class BlindsTest {
    private lateinit var home: Home

    private fun blindsTest(block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            home = Home(clock, noRain())
            app("blinds") { blinds(home) }
        },
        given = { setState(STATE, "[0, 0, 0]") },
        block = block,
    )

    @Test
    fun `go to runs the motor for the travel time then stops it and saves`() = blindsTest {
        home.blindCommands.send(BlindCommand.GoTo(listOf(0), 1.5))
        runCurrent()
        assertEquals(listOf("One Down"), remoteCommands())

        advanceTimeBy(14.seconds)
        assertEquals(listOf("One Down"), remoteCommands())
        advanceTimeBy(2.seconds)
        assertEquals(listOf("One Down", "One Stop"), remoteCommands())
        assertEquals("[1.5,0.0,0.0]", savedPositions())
        assertEquals("Balcony Blinds", serviceCalls("remote", "send_command").first().data["device"]?.jsonPrimitive?.content)
    }

    @Test
    fun `go to the current position does nothing`() = blindsTest {
        home.blindCommands.send(BlindCommand.GoTo(listOf(0), 0.05))
        advanceTimeBy(1.minutes)
        assertEquals(emptyList(), remoteCommands())
    }

    @Test
    fun `starts from the saved positions`() = runHearthTest(
        configure = {
            home = Home(clock, noRain())
            app("blinds") { blinds(home) }
        },
        given = { setState(STATE, "[3.0, 0.0, 1.0]") },
    ) {
        home.blindCommands.send(BlindCommand.GoTo(listOf(0, 2), 2.0))
        advanceTimeBy(20.seconds)
        assertEquals(setOf("One Up", "Three Down", "One Stop", "Three Stop"), remoteCommands().toSet())
        assertEquals("[2.0,0.0,2.0]", savedPositions())
    }

    @Test
    fun `a new command cancels only that blind and keeps its position`() = blindsTest {
        home.blindCommands.send(BlindCommand.Down(listOf(0, 1)))
        advanceTimeBy(5.seconds)
        home.blindCommands.send(BlindCommand.Stop(listOf(0)))
        advanceTimeBy(40.seconds)

        val commands = remoteCommands()
        assertEquals(setOf("One Down", "Two Down", "One Stop"), commands.toSet())
        assertFalse("Two Stop" in commands, "Down runs into the end stop, where the motor stops itself")
        assertEquals("[0.5,3.0,0.0]", savedPositions())
    }

    @Test
    fun `calibrate finds the middle from the contact sensor`() = blindsTest {
        ha.setState(MID_CONTACT, "off")
        home.blindCommands.send(BlindCommand.Calibrate(listOf(0)))
        advanceTimeBy(34.seconds)
        assertEquals(listOf("One Up"), remoteCommands())
        advanceTimeBy(2.seconds)
        assertEquals(listOf("One Up", "One Down"), remoteCommands())

        ha.setState(MID_CONTACT, "on")
        runCurrent()
        assertEquals(listOf("One Up", "One Down", "One Stop"), remoteCommands())
        assertEquals("[1.5,0.0,0.0]", savedPositions())
    }

    @Test
    fun `calibrate stops anyway when the contact never comes`() = blindsTest {
        home.blindCommands.send(BlindCommand.Calibrate(listOf(1)))
        advanceTimeBy(36.seconds + 30.seconds)
        assertEquals(listOf("Two Up", "Two Down", "Two Stop"), remoteCommands())
        assertEquals("[0.0,0.0,0.0]", savedPositions())
    }
}
