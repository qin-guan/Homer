package io.github.qin_guan.homer.apps.remotes

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

private const val FAN = "input_boolean.bedroom_4_fan"
private const val SPEED = "input_number.bedroom_4_fan_speed"
private const val LIGHT = "input_boolean.bedroom_4_light"

class Bedroom4RemotesTest {
    private fun test(fan: String, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            app("bedroom4-fan") { bedroom4Fan() }
            app("bedroom4-light") { bedroom4Light() }
        },
        given = {
            setState(FAN, fan)
            setState(SPEED, "40")
            setState(LIGHT, "off")
        },
        block = block,
    )

    private fun HearthTestScope.commands() =
        serviceCalls("remote", "send_command").map { it.data["command"] to it.data["device"] }

    private fun sent(command: String) = JsonPrimitive(command) to JsonPrimitive("Bedroom 4 Fanco")

    @Test
    fun `turning the fan on sends its speed and turning it off sends power`() = test(fan = "off") {
        ha.setState(FAN, "on")
        runCurrent()
        assertEquals(listOf(sent("Fan 3")), commands())
        ha.setState(FAN, "off")
        runCurrent()
        assertEquals(listOf(sent("Fan 3"), sent("Power")), commands())
    }

    @Test
    fun `changing the speed while the fan is on sends the matching command`() = test(fan = "on") {
        for ((value, step) in listOf("10" to 1, "33" to 2, "34" to 3, "66" to 4, "80" to 5, "100" to 6, "101" to 0)) {
            ha.clearServiceCalls()
            ha.setState(SPEED, value)
            runCurrent()
            assertEquals(listOf(sent("Fan $step")), commands(), "speed $value")
        }
    }

    @Test
    fun `the speed is ignored while the fan is off`() = test(fan = "off") {
        ha.setState(SPEED, "90")
        runCurrent()
        assertEquals(emptyList(), commands())
    }

    @Test
    fun `the light helper toggles the light through the remote`() = test(fan = "off") {
        ha.setState(LIGHT, "on")
        runCurrent()
        assertEquals(listOf(sent("Light Power")), commands())
    }
}
