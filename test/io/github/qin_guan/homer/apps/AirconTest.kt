package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.apps.aircon.airconMetrics
import io.github.qin_guan.homer.apps.aircon.allAirconSchedule
import io.github.qin_guan.homer.apps.aircon.climateEnforcer
import io.github.qin_guan.homer.apps.notify.suspiciousAirconUsage
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val AIRCONS = listOf("16703", "25067", "35095", "59921", "79207", "97235").map { "climate.daikinap$it" }
private const val NOTIFY = "mobile_app_qins_iphone_18_pro_max"

class AirconTest {
    @Test
    fun `an aircon switched on gets the preferred settings`() = runHearthTest(
        configure = { app("climate-enforcer") { climateEnforcer() } },
        given = { AIRCONS.forEach { setState(it, "off") } },
    ) {
        ha.setState("climate.daikinap16703", "cool")
        runCurrent()

        assertEquals(
            26.0,
            assertServiceCalled("climate", "set_temperature", "climate.daikinap16703").data
                .getValue("temperature").jsonPrimitive.content.toDouble(),
        )
        assertEquals(
            "auto",
            assertServiceCalled("climate", "set_fan_mode", "climate.daikinap16703").data
                .getValue("fan_mode").jsonPrimitive.content,
        )
        assertEquals(
            "eco",
            assertServiceCalled("climate", "set_preset_mode", "climate.daikinap16703").data
                .getValue("preset_mode").jsonPrimitive.content,
        )
    }

    @Test
    fun `an aircon that merely changes mode is left alone`() = runHearthTest(
        configure = { app("climate-enforcer") { climateEnforcer() } },
        given = { setState("climate.daikinap16703", "cool") },
    ) {
        ha.setState("climate.daikinap16703", "dry")
        ha.setState("climate.daikinap16703", "off")
        runCurrent()
        assertServiceNotCalled("climate", "set_temperature")
    }

    @Test
    fun `the 03 30 schedule leaves the bedrooms with their own schedules and the water heaters alone`() = runHearthTest(
        configure = { app("all-aircon-schedule") { allAirconSchedule() } },
        given = { (AIRCONS + "climate.water_heater_2").forEach { setState(it, "cool") } },
    ) {
        advanceTimeBy(15.hours + 29.minutes)
        assertServiceNotCalled("climate", "turn_off")
        advanceTimeBy(1.minutes)

        val off = serviceCalls("climate", "turn_off").flatMap { it.entityIds }
        assertEquals(
            setOf("climate.daikinap16703", "climate.daikinap35095", "climate.daikinap59921", "climate.daikinap79207"),
            off.toSet(),
        )
    }

    @Test
    fun `notifies when the last aircon starts and all six are running`() = runHearthTest(
        configure = { app("suspicious-aircon-usage") { suspiciousAirconUsage() } },
        given = {
            AIRCONS.forEach { setState(it, "cool") }
            setState(AIRCONS.last(), "off")
        },
    ) {
        ha.setState(AIRCONS.last(), "dry")
        runCurrent()
        assertEquals(1, serviceCalls("notify", NOTIFY).size)

        // Mode changes between running states are not a start.
        ha.setState(AIRCONS.last(), "cool")
        runCurrent()
        assertEquals(1, serviceCalls("notify", NOTIFY).size)
    }

    @Test
    fun `stays quiet while an aircon is off or unavailable`() = runHearthTest(
        configure = { app("suspicious-aircon-usage") { suspiciousAirconUsage() } },
        given = {
            AIRCONS.forEach { setState(it, "cool") }
            setState(AIRCONS[0], "off")
            setState(AIRCONS[1], "unavailable")
        },
    ) {
        ha.setState(AIRCONS[0], "cool")
        runCurrent()
        assertServiceNotCalled("notify", NOTIFY)

        // Coming back from unavailable to running is a start once all the others run.
        ha.setState(AIRCONS[1], "cool")
        runCurrent()
        assertEquals(1, serviceCalls("notify", NOTIFY).size)
    }

    @Test
    fun `metrics start against missing sensors`() = runHearthTest(
        configure = { app("aircon-metrics") { airconMetrics() } },
    ) {
        runCurrent()
    }
}
