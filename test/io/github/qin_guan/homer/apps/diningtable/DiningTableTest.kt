package io.github.qin_guan.homer.apps.diningtable

import io.github.qin_guan.hearth.protocol.HaCommandException
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.LivingRoomRemoteCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val DINING = "binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_5"
private const val NEAR = "binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_4"
private const val PLUG = "switch.living_room_ikea_plug"

class DiningTableTest {
    @Test
    fun `dining table light goes off after a minute without presence`() = runHearthTest(
        configure = { app("dining-table-light") { diningTableLight() } },
        given = { setState(DINING, "on") },
    ) {
        ha.setState(DINING, "off")
        advanceTimeBy(59.seconds)
        assertServiceNotCalled("switch", "turn_off")
        advanceTimeBy(1.seconds)
        assertServiceCalled("switch", "turn_off", "switch.dining_table_lights")
    }

    @Test
    fun `presence for 45 seconds powers the plug and queues the Dyson command`() {
        lateinit var home: Home
        runHearthTest(
            configure = {
                home = Home(clock, noRain())
                app("dyson-fan") { dysonFan(home) }
            },
            given = {
                setState(DINING, "off")
                setState(NEAR, "off")
            },
        ) {
            ha.clearServiceCalls()
            ha.setState(NEAR, "on")
            advanceTimeBy(44.seconds)
            assertServiceNotCalled("switch", "turn_on")
            advanceTimeBy(1.seconds)
            assertServiceCalled("switch", "turn_on", PLUG)
            assertEquals(LivingRoomRemoteCommand.Dyson, home.livingRoomRemoteCommands.tryReceive().getOrNull())
        }
    }

    @Test
    fun `an empty room power cycles the plug, which comes back on even if turning it off failed or someone returns`() {
        runHearthTest(
            configure = {
                val home = Home(clock, noRain())
                app("dyson-fan") { dysonFan(home) }
            },
            given = {
                setState(DINING, "on")
                setState(NEAR, "on")
            },
        ) {
            ha.onService("switch", "turn_off") { throw HaCommandException("failed", "no") }
            ha.setState(DINING, "off")
            ha.setState(NEAR, "off")
            advanceTimeBy(30.seconds)
            assertServiceCalled("switch", "turn_off", PLUG)

            ha.setState(NEAR, "on")
            advanceTimeBy(9.seconds)
            assertServiceNotCalled("switch", "turn_on")
            advanceTimeBy(1.seconds)
            assertServiceCalled("switch", "turn_on", PLUG)
        }
    }

    @Test
    fun `the plug stays on while another zone still sees someone`() = runHearthTest(
        configure = {
            val home = Home(clock, noRain())
            app("dyson-fan") { dysonFan(home) }
        },
        given = {
            setState(DINING, "on")
            setState(NEAR, "on")
        },
    ) {
        ha.setState(DINING, "off")
        advanceTimeBy(5.minutes)
        assertServiceNotCalled("switch", "turn_off")
    }
}
