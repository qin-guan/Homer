package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.protocol.HaCommandException
import io.github.qin_guan.hearth.test.FakeHomeAssistant
import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.waterHeaterApps
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.BathroomStatusChange
import io.github.qin_guan.homer.services.WaterHeaterControl
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val HEATER = "switch.water_heater_switch"
private const val BUDGET = "input_number.water_heater_minutes_left"

private fun FakeHomeAssistant.givenHeater(on: Boolean = false, minutesLeft: Double = 120.0) {
    simulateServices = true
    setState(HEATER, if (on) "on" else "off")
    setState(BUDGET, minutesLeft.toString())
    onService("input_number", "set_value") { call ->
        setState(BUDGET, call.data.getValue("value").jsonPrimitive.content)
        null
    }
}

private fun FakeHomeAssistant.stateOf(entityId: String): String? = state(entityId)?.state

private fun FakeHomeAssistant.budget(): Double = state(BUDGET)!!.state.toDouble()

private fun HearthTestScope.offCalls() = serviceCalls("switch", "turn_off").filter { HEATER in it.entityIds }

private fun HearthTestScope.onCalls() = serviceCalls("switch", "turn_on").filter { HEATER in it.entityIds }

private fun refused() = HaCommandException("failed", "refused")

/** Runs the controller alone, or with all water heater apps, and hands the test the controller. */
private fun heaterTest(
    given: FakeHomeAssistant.() -> Unit = { givenHeater() },
    start: Instant = Instant.parse("2026-01-01T12:00:00Z"),
    allApps: Boolean = false,
    prepare: (Home) -> Unit = {},
    block: suspend HearthTestScope.(Home, WaterHeaterControl) -> Unit,
) {
    lateinit var home: Home
    runHearthTest(
        configure = {
            home = Home(clock, noRain()).also(prepare)
            if (allApps) waterHeaterApps(home) else app("controller") { WaterHeaterController.start(this, home) }
        },
        given = given,
        start = start,
    ) {
        block(home, assertNotNull(home.waterHeater.controller, "the controller attached itself"))
    }
}

class WaterHeaterControllerTest {
    @Test
    fun `a run is paid for up front and the heater is turned off when it ends`() = heaterTest { _, controller ->
        controller.requestHeating("test", 10.minutes)

        assertEquals("on", ha.stateOf(HEATER))
        assertEquals(110.0, ha.budget())
        advanceTimeBy(9.minutes + 59.seconds)
        // Our own "on" event is not a bypass.
        assertEquals("on", ha.stateOf(HEATER))
        assertTrue(offCalls().isEmpty())

        advanceTimeBy(1.seconds)
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(1, offCalls().size)
        assertEquals(110.0, ha.budget())
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `a run never lasts more than 25 minutes`() = heaterTest { _, controller ->
        controller.requestHeating("test", 60.minutes)

        assertEquals(95.0, ha.budget())
        advanceTimeBy(24.minutes + 59.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `a run is limited to what is left of the budget, and none starts without any`() = heaterTest(
        given = { givenHeater(minutesLeft = 5.0) },
    ) { _, controller ->
        controller.requestHeating("test", 20.minutes)
        assertEquals(0.0, ha.budget())
        advanceTimeBy(5.minutes)
        assertEquals("off", ha.stateOf(HEATER))

        controller.requestHeating("test", 20.minutes)
        assertEquals(1, onCalls().size)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `a heater that is on when the app starts is turned off`() = heaterTest(
        given = { givenHeater(on = true) },
    ) { _, controller ->
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `a turn-on that bypasses the controller is reverted`() = heaterTest { _, controller ->
        ha.setState(HEATER, "on")
        runCurrent()

        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `releasing before the minimum run postpones the turn-off and refunds the rest`() = heaterTest { _, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(2.minutes)

        controller.releaseHeating("test")
        assertEquals("on", ha.stateOf(HEATER))
        assertEquals(120.0 - 7.0, ha.budget())

        advanceTimeBy(4.minutes + 59.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(113.0, ha.budget())
    }

    @Test
    fun `releasing after the minimum run turns off now and refunds once`() = heaterTest { _, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(10.minutes)

        controller.releaseHeating("test")
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(110.0, ha.budget())

        // The "off" event of our own turn-off must not refund again, nor must the deadline.
        advanceTimeBy(30.minutes)
        assertEquals(110.0, ha.budget())
        assertEquals(1, offCalls().size)
    }

    @Test
    fun `a shorter request refunds and a longer one extends within the maximum`() = heaterTest { _, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(8.minutes)

        controller.requestHeating("shorter", 10.minutes)
        assertEquals(102.0, ha.budget())
        advanceTimeBy(9.minutes + 59.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals("off", ha.stateOf(HEATER))

        controller.requestHeating("again", 10.minutes)
        advanceTimeBy(5.minutes)
        controller.requestHeating("longer", 60.minutes)
        // 25 minutes from the start of the run in total.
        assertEquals(102.0 - 25.0, ha.budget())
        advanceTimeBy(20.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `a failed turn-on leaves no constraint, state or budget behind`() = heaterTest { _, controller ->
        ha.onService("switch", "turn_on") { throw refused() }

        assertFailsWith<HaCommandException> { controller.requestHeating("test", 10.minutes) }
        assertEquals(120.0, ha.budget())
        assertFalse(controller.isHeaterOn)
        advanceTimeBy(30.minutes)
        assertTrue(offCalls().isEmpty())

        ha.onService("switch", "turn_on") {
            ha.setState(HEATER, "on")
            null
        }
        controller.requestHeating("test", 10.minutes)
        assertEquals("on", ha.stateOf(HEATER))
        assertEquals(110.0, ha.budget())
    }

    @Test
    fun `a turn-on that failed but happened is reverted when it shows up`() = heaterTest { _, controller ->
        ha.onService("switch", "turn_on") {
            ha.setState(HEATER, "on")
            throw refused()
        }

        assertFailsWith<HaCommandException> { controller.requestHeating("test", 10.minutes) }
        runCurrent()
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `no run starts if the budget cannot be recorded`() = heaterTest { _, controller ->
        ha.onService("input_number", "set_value") { throw refused() }

        assertFailsWith<HaCommandException> { controller.requestHeating("test", 10.minutes) }
        assertTrue(onCalls().isEmpty())
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `a failed turn-off is retried until it works`() = heaterTest { _, controller ->
        var failures = 2
        ha.onService("switch", "turn_off") {
            if (failures-- > 0) throw refused()
            ha.setState(HEATER, "off")
            null
        }
        controller.requestHeating("test", 10.minutes)
        advanceTimeBy(10.minutes)
        assertEquals(1, offCalls().size)
        assertEquals("on", ha.stateOf(HEATER))
        assertTrue(controller.isHeaterOn)

        // Nothing new is started while the heater is on without a constraint.
        controller.requestHeating("more", 10.minutes)
        assertEquals(1, onCalls().size)

        advanceTimeBy(9.seconds)
        assertEquals(1, offCalls().size)
        advanceTimeBy(1.seconds)
        assertEquals(2, offCalls().size)
        advanceTimeBy(10.seconds)
        assertEquals(3, offCalls().size)
        assertEquals("off", ha.stateOf(HEATER))
        assertFalse(controller.isHeaterOn)

        advanceTimeBy(5.minutes)
        assertEquals(3, offCalls().size)
        // A failed turn-off is paid for: nothing was refunded.
        assertEquals(110.0, ha.budget())
    }

    @Test
    fun `a turn-on that is never answered does not hold up the controller`() = heaterTest { _, controller ->
        ha.onService("switch", "turn_on") {
            ha.setState(HEATER, "on")
            awaitCancellation()
        }

        assertFailsWith<IOException> { controller.requestHeating("test", 10.minutes) }
        runCurrent()
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `a turn-off that is never answered is retried`() = heaterTest { _, controller ->
        controller.requestHeating("test", 10.minutes)
        ha.onService("switch", "turn_off") { awaitCancellation() }
        advanceTimeBy(10.minutes + 5.seconds)
        ha.onService("switch", "turn_off") {
            ha.setState(HEATER, "off")
            null
        }

        advanceTimeBy(20.seconds)
        assertEquals("off", ha.stateOf(HEATER))
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `stopping the app while a turn-off is being retried tries once more`() = heaterTest { _, controller ->
        controller.requestHeating("test", 10.minutes)
        ha.onService("switch", "turn_off") { throw refused() }
        advanceTimeBy(10.minutes + 1.seconds)
        ha.onService("switch", "turn_off") {
            ha.setState(HEATER, "off")
            null
        }

        hearth.stop()
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `a turn-off that was accepted but did not happen is repeated`() = heaterTest { _, controller ->
        ha.onService("switch", "turn_off") { null }
        controller.requestHeating("test", 10.minutes)
        advanceTimeBy(10.minutes)
        assertEquals(1, offCalls().size)

        ha.onService("switch", "turn_off") {
            ha.setState(HEATER, "off")
            null
        }
        advanceTimeBy(1.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `retrying stops once the switch reports off`() = heaterTest { _, controller ->
        ha.onService("switch", "turn_off") { throw refused() }
        controller.requestHeating("test", 10.minutes)
        advanceTimeBy(10.minutes + 25.seconds)
        assertEquals(3, offCalls().size)

        ha.setState(HEATER, "off")
        advanceTimeBy(1.minutes)
        assertEquals(3, offCalls().size)
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `a stale off event from the previous run does not clear the new run`() = heaterTest { home, controller ->
        var turnedOff = 0
        val listener = home.waterHeater.heaterTurnedOff.onEach { turnedOff++ }.launchIn(this)
        runCurrent()
        // The switch confirms our turn-off only late.
        ha.onService("switch", "turn_off") { null }
        controller.requestHeating("first", 10.minutes)
        advanceTimeBy(10.minutes)

        // The off arrives as the next run starts: the event is handled after the run exists.
        ha.setState(HEATER, "off")
        controller.requestHeating("second", 10.minutes)
        runCurrent()
        assertEquals("on", ha.stateOf(HEATER))
        assertTrue(controller.isHeaterOn)
        assertEquals(0, turnedOff)
        assertEquals(100.0, ha.budget())

        advanceTimeBy(9.minutes + 59.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals(2, offCalls().size)
        listener.cancel()
    }

    @Test
    fun `an off event is announced to listeners`() = heaterTest { home, controller ->
        var turnedOff = 0
        val listener = home.waterHeater.heaterTurnedOff.onEach { turnedOff++ }.launchIn(this)
        runCurrent()
        controller.requestHeating("test", 10.minutes)
        advanceTimeBy(10.minutes)
        assertEquals(1, turnedOff)
        listener.cancel()
    }

    @Test
    fun `the budget starts over at midnight`() = heaterTest(
        start = Instant.parse("2026-01-01T23:40:00Z"),
    ) { _, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(19.minutes + 59.seconds)
        assertEquals(100.0, ha.budget())
        advanceTimeBy(1.seconds)
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `the budget follows edits made in Home Assistant`() = heaterTest { _, controller ->
        advanceTimeBy(1.minutes)
        ha.setState(BUDGET, "8.0")
        runCurrent()

        controller.requestHeating("test", 20.minutes)
        assertEquals(0.0, ha.budget())
        advanceTimeBy(8.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `stopping the app turns the heater off and refunds the unused time`() = heaterTest { home, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(3.minutes)

        hearth.stop()

        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(117.0, ha.budget())
        assertEquals(null, home.waterHeater.controller)
        assertFalse(controller.isHeaterOn)
    }

    @Test
    fun `if the turn-off fails when the app stops, nothing is refunded`() = heaterTest { _, controller ->
        controller.requestHeating("test", 20.minutes)
        ha.onService("switch", "turn_off") { throw refused() }
        hearth.stop()
        assertEquals("on", ha.stateOf(HEATER))
        assertEquals(100.0, ha.budget())
    }
}

class ShowerHeatingTest {
    private fun showering(home: Home) = home.bathroomStatus.set(
        BathroomStatusChange(BathroomId.Bathroom, BathroomState.Showering, "test"),
    )

    @Test
    fun `a shower on an empty tank heats once the mid-shower delay has passed`() = heaterTest(
        allApps = true,
        prepare = { it.waterHeaterInventory.applyDelta(-6.0) },
    ) { home, _ ->
        showering(home)
        advanceTimeBy(89.seconds)
        assertTrue(onCalls().isEmpty())

        advanceTimeBy(31.seconds)
        assertEquals(1, onCalls().size)
        assertEquals("on", ha.stateOf(HEATER))
    }

    @Test
    fun `heating is requested again when a run ends during a shower`() = heaterTest(
        allApps = true,
        prepare = { it.waterHeaterInventory.applyDelta(-6.0) },
    ) { home, _ ->
        showering(home)
        advanceTimeBy(2.minutes)
        assertEquals(1, onCalls().size)

        // Requests every tick keep moving the first run's turn-off, up to the 25 minute maximum.
        advanceTimeBy(30.minutes)
        assertEquals(1, offCalls().size)
        assertTrue(onCalls().size >= 2, "the second run follows the first")
    }

    @Test
    fun `a full tank is not heated during a shower`() = heaterTest(allApps = true) { home, _ ->
        showering(home)
        // 12 minutes of heat, less four of undetected draw, lasts a short shower.
        advanceTimeBy(3.minutes)
        assertTrue(onCalls().isEmpty())
    }

    @Test
    fun `the preheat window heats only an empty tank`() = heaterTest(
        allApps = true,
        start = Instant.parse("2026-01-01T06:29:00Z"),
        prepare = { it.waterHeaterInventory.applyDelta(-10.0) },
    ) { _, _ ->
        advanceTimeBy(1.minutes)
        assertEquals(1, onCalls().size)
        assertEquals("on", ha.stateOf(HEATER))
    }

    @Test
    fun `the preheat window leaves a tank with heat alone`() = heaterTest(
        allApps = true,
        start = Instant.parse("2026-01-01T18:29:00Z"),
    ) { _, _ ->
        advanceTimeBy(2.minutes)
        assertTrue(onCalls().isEmpty())
    }

    @Test
    fun `nothing is heated at night`() = heaterTest(
        allApps = true,
        start = Instant.parse("2026-01-01T02:00:00Z"),
        prepare = { it.waterHeaterInventory.applyDelta(-10.0) },
    ) { _, _ ->
        advanceTimeBy(30.minutes)
        assertTrue(onCalls().isEmpty())
    }
}

class WaterHeaterSchedulesTest {
    private fun scheduleTest(start: String, block: suspend HearthTestScope.(Home, WaterHeaterControl) -> Unit) = heaterTest(start = Instant.parse(start), allApps = true, block = block)

    /** The hours of the day, sampled at half past, during which the heater is on. */
    private fun HearthTestScope.heatedHours(): List<Int> = (0..23).filter {
        advanceTimeBy(30.minutes)
        val on = ha.stateOf(HEATER) == "on"
        advanceTimeBy(30.minutes)
        on
    }

    @Test
    fun `the daily hours are heated without touching the budget`() = scheduleTest("2026-01-06T00:00:00Z") { _, _ ->
        assertEquals(listOf(9, 17, 20, 22), heatedHours())
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `the first hour of Monday is heated too`() = scheduleTest("2026-01-04T23:59:00Z") { _, _ ->
        advanceTimeBy(1.minutes)
        assertEquals(listOf(0, 9, 17, 20, 22), heatedHours())
    }

    @Test
    fun `heating starts and ends on the hour`() = scheduleTest("2026-01-06T08:59:59Z") { _, _ ->
        assertEquals("off", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(59.minutes + 59.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.seconds)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `starting in the middle of an hour heats for the rest of it`() = scheduleTest("2026-01-06T09:40:00Z") { _, _ ->
        advanceTimeBy(10.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(20.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `other requests neither shorten nor release it`() = scheduleTest("2026-01-06T08:59:00Z") { _, controller ->
        advanceTimeBy(10.minutes)
        controller.requestHeating("test", 8.minutes)
        controller.releaseHeating("test")
        advanceTimeBy(50.minutes)
        assertEquals("on", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
        advanceTimeBy(1.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `it takes over a budgeted run and refunds the rest`() = scheduleTest("2026-01-06T08:55:00Z") { _, controller ->
        controller.requestHeating("test", 20.minutes)
        advanceTimeBy(5.minutes)
        assertEquals(115.0, ha.budget())
        advanceTimeBy(59.minutes)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.minutes)
        assertEquals("off", ha.stateOf(HEATER))
    }

    @Test
    fun `switching it off by hand is respected`() = scheduleTest("2026-01-06T08:59:00Z") { _, _ ->
        advanceTimeBy(10.minutes)
        ha.setState(HEATER, "off")
        advanceTimeBy(30.minutes)
        assertEquals("off", ha.stateOf(HEATER))
        assertEquals(120.0, ha.budget())
    }

    @Test
    fun `a failed start is retried`() = scheduleTest("2026-01-06T08:59:00Z") { _, _ ->
        ha.onService("switch", "turn_on") { throw refused() }
        advanceTimeBy(1.minutes + 5.seconds)
        ha.onService("switch", "turn_on") {
            ha.setState(HEATER, "on")
            null
        }
        advanceTimeBy(10.seconds)
        assertEquals("on", ha.stateOf(HEATER))
        advanceTimeBy(1.hours)
        assertEquals("off", ha.stateOf(HEATER))
    }
}

class WaterHeaterKeepAliveTest {
    @Test
    fun `the led is toggled every minute`() = heaterTest(allApps = true) { _, _ ->
        advanceTimeBy(3.minutes)
        assertEquals(3, serviceCalls("switch", "toggle").size)
    }
}
