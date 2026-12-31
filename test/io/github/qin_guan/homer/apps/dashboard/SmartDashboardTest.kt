package io.github.qin_guan.homer.apps.dashboard

import io.github.qin_guan.hearth.test.FakeHomeAssistant
import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.dashboardApps
import io.github.qin_guan.homer.apps.waterHeaterApps
import io.github.qin_guan.homer.apps.waterheater.WaterHeaterController
import io.github.qin_guan.homer.dashboard.ApplianceKind
import io.github.qin_guan.homer.dashboard.ApplianceStatus
import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DashboardActions
import io.github.qin_guan.homer.dashboard.DayPhase
import io.github.qin_guan.homer.dashboard.EnergyPart
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.SmartStack
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.BlindCommand
import io.github.qin_guan.homer.services.BusService
import io.github.qin_guan.homer.services.DataMallArrivals
import io.github.qin_guan.homer.services.OpenMeteoForecast
import io.github.qin_guan.homer.services.WeatherService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val DINING_LIGHTS = "switch.dining_table_lights"
private const val AIRCON = "climate.daikinap59921"
private const val BLINDS = "input_text.balcony_blinds_state"
private const val HEATER = "switch.water_heater_switch"
private const val BUDGET = "input_number.water_heater_minutes_left"
private const val WASHER = "sensor.washing_machine_current_consumption"
private const val MEDIA = "media_player.living_room"
private val START = Instant.parse("2026-01-01T12:00:00Z")

private class Fixture(
    private val scope: HearthTestScope,
    val home: Home,
) {
    val actions = DashboardActions(scope.hearth, home)
    val snapshot: HomeSnapshot get() = assertNotNull(home.dashboard.view.value).home

    private val viewers = mutableListOf<Job>()

    /** Opens a dashboard. */
    fun watch(): Job = home.dashboard.view.onEach { }.launchIn(scope).also {
        viewers += it
        scope.runCurrent()
    }

    fun close() = viewers.forEach { it.cancel() }
}

private fun dashboardTest(
    given: FakeHomeAssistant.() -> Unit = {},
    weather: WeatherService = noRain(),
    buses: BusService? = null,
    withWaterHeater: Boolean = false,
    block: suspend HearthTestScope.(Fixture) -> Unit,
) {
    lateinit var home: Home
    runHearthTest(
        configure = {
            home = Home(clock, weather, buses)
            dashboardApps(home)
            if (withWaterHeater) waterHeaterApps(home)
        },
        given = given,
        start = START,
    ) {
        val fixture = Fixture(this, home)
        ha.clearServiceCalls() // From starting up.
        try {
            block(fixture)
        } finally {
            fixture.close()
        }
    }
}

class SmartDashboardTest {
    @Test
    fun `reads rooms, devices and toggles`() = dashboardTest(
        given = {
            setState(DINING_LIGHTS, "on")
            setState("sensor.daikinap59921_inside_temperature", "27.46")
            setState(AIRCON, "cool", buildJsonObject { put("temperature", 25.0) })
            setState("climate.daikinap16703", "unavailable")
            setState("binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_5", "on")
            setState("binary_sensor.presence_sensor_fp2_b4c4_presence_sensor_1", "off")
            setState("person.qin_guan", "home")
        },
    ) { dashboard ->
        val home = dashboard.snapshot
        assertTrue(home.quickToggles.single { it.key == DINING_LIGHTS }.on)
        assertFalse(home.quickToggles.single { it.key == "switch.balcony_lights" }.available)

        val aircon = home.devices.single { it.entityId == AIRCON }
        assertTrue(aircon.on)
        assertEquals("cool", aircon.mode)
        assertEquals(27.5, aircon.temperature)
        assertEquals(25.0, aircon.targetTemperature)
        assertFalse(home.devices.single { it.entityId == "climate.daikinap16703" }.on)

        assertTrue(assertNotNull(home.room(SmartStack.DINING_ROOM)).occupied)
        val livingRoom = assertNotNull(home.room(SmartStack.LIVING_ROOM))
        assertFalse(livingRoom.occupied)
        assertNotNull(livingRoom.vacantSince)
        assertEquals(1, home.people.count { it.home })
    }

    @Test
    fun `follows changes at once while someone is looking, and on a timer otherwise`() = dashboardTest(
        given = { setState(DINING_LIGHTS, "off") },
    ) { dashboard ->
        fun lit() = dashboard.snapshot.quickToggles.single { it.key == DINING_LIGHTS }.on

        advanceTimeBy(5.seconds)
        ha.setState(DINING_LIGHTS, "on")
        advanceTimeBy(5.seconds)
        assertFalse(lit(), "nobody is looking")
        advanceTimeBy(11.seconds)
        assertTrue(lit(), "the timer went")

        val viewer = dashboard.watch()
        ha.setState(DINING_LIGHTS, "off")
        advanceTimeBy(1.seconds)
        assertFalse(lit())

        viewer.cancel()
        advanceTimeBy(2.seconds)
        ha.setState(DINING_LIGHTS, "on")
        advanceTimeBy(2.seconds)
        assertFalse(lit())
    }

    @Test
    fun `survives states that are not what they should be`() = dashboardTest(
        given = {
            setState(WASHER, "nan")
            setState("sensor.water_heater_switch_power", "inf")
            setState("sensor.living_room_remote_temperature", "nan")
            setState("sensor.front_door_battery", "nan")
            setState(BLINDS, "not json")
            setState("event.dmaker_cn_70515807922l_tank_full_e_7_1", "yesterday")
        },
    ) { dashboard ->
        assertEquals(listOf(0.0, 0.0, 0.0), dashboard.snapshot.blinds.positions)
        assertEquals(0.0, dashboard.snapshot.energy.totalWatts)
        assertNull(dashboard.snapshot.indoor.temperature)
        assertEquals(emptyList(), dashboard.snapshot.lowBatteries)
    }

    @Test
    fun `splits energy into parts and drops what draws nothing`() = dashboardTest(
        given = {
            setState("sensor.daikinap59921_compressor_estimated_power_consumption", "0.8", kilowatts())
            setState("sensor.daikinap16703_compressor_estimated_power_consumption", "0", kilowatts())
            setState("sensor.living_room_ikea_plug_power", "4", watts())
            setState("sensor.bedroom_2_ikea_plug_power", "4", watts())
        },
    ) { dashboard ->
        val energy = dashboard.snapshot.energy
        assertEquals(listOf(EnergyPart.AIRCONS, "插座"), energy.parts.map { it.name })
        assertEquals(listOf("客厅空调一"), energy.parts.first().devices.map { it.name })
        // Two plugs that round to nothing on their own still add up to something.
        assertEquals(10.0, energy.parts.last().watts)
        assertEquals(emptyList(), energy.parts.last().devices)
        assertEquals(810.0, energy.totalWatts)
    }

    @Test
    fun `follows a wash with nobody looking, also across a reconnect`() = dashboardTest(
        given = { setState(WASHER, "300", watts()) },
    ) { dashboard ->
        fun washer() = dashboard.snapshot.appliances.single { it.kind == ApplianceKind.WashingMachine }

        advanceTimeBy(5.minutes)
        assertEquals(ApplianceStatus.Running, washer().status)
        val startedAt = washer().startedAt

        ha.disconnect()
        advanceTimeBy(1.minutes)
        ha.reconnect()
        advanceTimeBy(20.minutes)
        assertEquals(ApplianceStatus.Running, washer().status)
        assertEquals(startedAt, washer().startedAt)

        ha.setState(WASHER, "0", watts())
        advanceTimeBy(30.minutes)
        assertEquals(ApplianceStatus.Finished, washer().status)
    }

    @Test
    fun `shows the forecast in the home's time, and Home Assistant's weather when it is too old`() {
        var online = true
        val forecast = OpenMeteoForecast(
            OpenMeteoForecast.Current(3, temperature = 29.44, relativeHumidity = 70.0, isDay = 1),
            OpenMeteoForecast.Hourly(listOf("2026-01-01T20:00"), listOf(28.6), listOf(40), listOf(61)),
            utcOffsetSeconds = 8 * 3600,
        )
        dashboardTest(
            given = { setState("weather.forecast_home", "sunny", buildJsonObject { put("temperature", 31.0) }) },
            weather = WeatherService { if (online) forecast else throw IOException("offline") },
        ) { dashboard ->
            val weather = assertNotNull(dashboard.snapshot.weather)
            assertEquals(29.4, weather.temperature)
            assertEquals(3, weather.code)
            assertEquals(LocalDateTime.parse("2026-01-01T12:00"), weather.hours.single().time) // The test home is in UTC.
            assertEquals(40, weather.hours.single().precipitationProbability)

            online = false
            advanceTimeBy(30.minutes)
            assertEquals(29.4, dashboard.snapshot.weather?.temperature)
            advanceTimeBy(1.hours)
            assertEquals(31.0, dashboard.snapshot.weather?.temperature)
        }
    }

    @Test
    fun `asks for buses only while someone is looking`() {
        var requests = 0
        val buses = BusService { stop ->
            requests++
            val service = BusService.SERVICES.single { it.second == stop }.first
            DataMallArrivals(
                listOf(
                    DataMallArrivals.Service("999", DataMallArrivals.Bus("2026-01-01T20:01:00+08:00")),
                    DataMallArrivals.Service(
                        service,
                        DataMallArrivals.Bus("2026-01-01T20:06:00+08:00", "SEA"),
                        DataMallArrivals.Bus("2026-01-01T19:30:00+08:00", "SDA"),
                        DataMallArrivals.Bus("", ""),
                    ),
                ),
            )
        }
        dashboardTest(buses = buses) { dashboard ->
            advanceTimeBy(5.minutes)
            assertEquals(0, requests)

            val viewer = dashboard.watch()
            advanceTimeBy(2.seconds)
            assertEquals(2, requests)
            assertEquals(listOf("74", "54"), dashboard.snapshot.buses.map { it.service })
            val arrival = dashboard.snapshot.buses.first().arrivals.single() // Without the one long gone.
            assertEquals(LocalDateTime.parse("2026-01-01T12:06"), arrival.at)
            assertEquals("SEA", arrival.load)

            viewer.cancel()
            advanceTimeBy(1.seconds)
            requests = 0
            advanceTimeBy(5.minutes)
            assertEquals(0, requests)
        }
    }

    @Test
    fun `knows when the heater turns off and was last on`() = dashboardTest(
        given = { givenHeater() },
        withWaterHeater = true,
    ) { dashboard ->
        dashboard.watch()
        assertTrue(dashboard.actions.run(DashboardAction.HeatWater(10)))
        advanceTimeBy(1.seconds)
        assertTrue(dashboard.snapshot.waterHeater.on)
        assertEquals(START + 10.minutes, dashboard.snapshot.waterHeater.turnOffAt)

        advanceTimeBy(11.minutes)
        assertFalse(dashboard.snapshot.waterHeater.on)
        assertNull(dashboard.snapshot.waterHeater.turnOffAt)
        assertEquals(START, dashboard.snapshot.waterHeater.lastOnAt)
    }

    @Test
    fun `the phase follows the sun`() {
        assertEquals(DayPhase.LateNight, phaseFor(LocalTime.of(2, 0), -50.0, true))
        assertEquals(DayPhase.LateNight, phaseFor(LocalTime.of(5, 30), -20.0, true))
        assertEquals(DayPhase.Dawn, phaseFor(LocalTime.of(7, 0), 2.0, true))
        assertEquals(DayPhase.Morning, phaseFor(LocalTime.of(9, 0), 30.0, true))
        assertEquals(DayPhase.Afternoon, phaseFor(LocalTime.of(15, 0), 40.0, false))
        assertEquals(DayPhase.Dusk, phaseFor(LocalTime.of(19, 0), 2.0, false))
        assertEquals(DayPhase.Night, phaseFor(LocalTime.of(21, 0), -30.0, false))
        assertEquals(DayPhase.Dawn, phaseFor(LocalTime.of(7, 0), null, null))
        assertEquals(DayPhase.Night, phaseFor(LocalTime.of(20, 0), null, null))
    }
}

class DashboardActionsTest {
    @Test
    fun `controls only the devices the dashboard shows`() = dashboardTest(
        given = {
            setState(DINING_LIGHTS, "off")
            setState("switch.balcony_lights", "unavailable")
            setState("switch.somewhere_else", "off")
            setState(AIRCON, "cool")
        },
    ) { dashboard ->
        val actions = dashboard.actions
        assertTrue(actions.run(DashboardAction.Toggle(DINING_LIGHTS)))
        assertEquals(listOf(DINING_LIGHTS), serviceCalls("switch", "toggle").flatMap { it.entityIds })
        ha.clearServiceCalls()

        assertFalse(actions.run(DashboardAction.Toggle("switch.balcony_lights")), "unavailable")
        assertFalse(actions.run(DashboardAction.Toggle("switch.somewhere_else")))
        assertFalse(actions.run(DashboardAction.Toggle("water-heater")), "has to go through the controller")
        assertFalse(actions.run(DashboardAction.TurnOnAircon(DINING_LIGHTS)))
        assertFalse(actions.run(DashboardAction.TurnOff(listOf("switch.somewhere_else", HEATER))))
        assertFalse(actions.run(DashboardAction.Dismiss("nothing")))
        assertFalse(actions.run(DashboardAction.MediaNext), "nothing is playing")
        assertEquals(emptyList(), ha.serviceCalls)
    }

    @Test
    fun `turns off devices of several domains`() = dashboardTest(
        given = {
            setState(DINING_LIGHTS, "on")
            setState(AIRCON, "cool")
        },
    ) { dashboard ->
        assertTrue(dashboard.actions.run(DashboardAction.TurnOff(listOf(AIRCON, DINING_LIGHTS, "lock.front_door"))))
        assertEquals(
            setOf("climate" to listOf(AIRCON), "switch" to listOf(DINING_LIGHTS)),
            ha.serviceCalls.map { it.domain to it.entityIds.toList() }.toSet(),
        )
    }

    @Test
    fun `controls what is playing and laundry mode`() = dashboardTest(
        given = { setState(MEDIA, "playing", buildJsonObject { put("media_title", "晴天") }) },
    ) { dashboard ->
        assertEquals("晴天", dashboard.snapshot.media?.title)
        assertTrue(dashboard.actions.run(DashboardAction.MediaPlayPause))
        assertTrue(dashboard.actions.run(DashboardAction.SetLaundryMode(true)))
        assertEquals(listOf(MEDIA), serviceCalls("media_player", "media_play_pause").flatMap { it.entityIds })
        assertEquals(
            listOf("input_boolean.liang_yi_mo_shi"),
            serviceCalls("input_boolean", "turn_on").flatMap { it.entityIds },
        )
    }

    @Test
    fun `sends blinds within their range`() = dashboardTest { dashboard ->
        assertTrue(dashboard.actions.run(DashboardAction.MoveBlinds(listOf(1, 1), 7.0)))
        assertFalse(dashboard.actions.run(DashboardAction.MoveBlinds(listOf(1, 3), 1.0)))
        assertFalse(dashboard.actions.run(DashboardAction.MoveBlinds(emptyList(), 1.0)))
        assertTrue(dashboard.actions.run(DashboardAction.StopBlinds))

        val sent = generateSequence { dashboard.home.blindCommands.tryReceive().getOrNull() }.toList()
        assertEquals(listOf(BlindCommand.GoTo(listOf(1), 3.0), BlindCommand.Stop(listOf(0, 1, 2))), sent)
    }

    @Test
    fun `heats only through the controller, and within its limits`() = dashboardTest(given = { givenHeater() }) {
        assertFalse(it.actions.run(DashboardAction.HeatWater(10)), "there is no controller to turn it off again")
        assertEquals("off", ha.state(HEATER)?.state)
    }

    @Test
    fun `refuses to heat too long or without budget`() = dashboardTest(
        given = { givenHeater(minutesLeft = 0.0) },
        withWaterHeater = true,
    ) { dashboard ->
        assertFalse(dashboard.actions.run(DashboardAction.HeatWater(0)))
        assertFalse(dashboard.actions.run(DashboardAction.HeatWater(26)))
        assertFalse(dashboard.actions.run(DashboardAction.HeatWater(10)), "the budget is used up")
        assertEquals("off", ha.state(HEATER)?.state)
    }

    @Test
    fun `stops a run, scheduled or not`() = dashboardTest(
        given = { givenHeater() },
        withWaterHeater = true,
    ) { dashboard ->
        val controller = assertNotNull(dashboard.home.waterHeater.controller)

        assertTrue(dashboard.actions.run(DashboardAction.HeatWater(20)))
        advanceTimeBy(1.minutes)
        // The controller never lets a run be shorter than this.
        assertTrue(dashboard.actions.run(DashboardAction.StopWaterHeater))
        assertEquals(START + WaterHeaterController.MinimumRunDuration, dashboard.home.waterHeater.runStatus.value.turnOffAt)
        assertEquals("on", ha.state(HEATER)?.state)
        advanceTimeBy(WaterHeaterController.MinimumRunDuration)
        assertEquals("off", ha.state(HEATER)?.state)

        assertTrue(dashboard.actions.run(DashboardAction.HeatWater(20)))
        advanceTimeBy(WaterHeaterController.MinimumRunDuration)
        assertTrue(dashboard.actions.run(DashboardAction.StopWaterHeater))
        runCurrent()
        assertEquals("off", ha.state(HEATER)?.state)

        controller.heatUntil("test", now + 1.hours)
        assertTrue(dashboard.home.waterHeater.runStatus.value.scheduled)
        advanceTimeBy(1.minutes)
        assertTrue(dashboard.actions.run(DashboardAction.StopWaterHeater))
        runCurrent()
        assertEquals("off", ha.state(HEATER)?.state)
        assertNull(dashboard.home.waterHeater.runStatus.value.turnOffAt)
    }

    @Test
    fun `an action reads back as it was written, and anything else is refused`() {
        val actions = listOf(
            DashboardAction.Toggle("a"),
            DashboardAction.TurnOff(listOf("a", "b")),
            DashboardAction.StopBlinds,
            DashboardAction.MoveBlinds(listOf(0), 1.5),
            DashboardAction.HeatWater(5),
        )
        for (action in actions) assertEquals(action, DashboardAction.decode(action.encode()))
        for (json in listOf("", "{}", """{"type":"call-service"}""", """{"type":"toggle"}""", """{"type":"heat-water","minutes":"x"}""")) {
            assertFailsWith<IllegalArgumentException>(json) { DashboardAction.decode(json) }
        }
    }
}

private fun watts() = buildJsonObject { put("unit_of_measurement", "W") }

private fun kilowatts() = buildJsonObject { put("unit_of_measurement", "kW") }

private fun FakeHomeAssistant.givenHeater(minutesLeft: Double = 120.0) {
    simulateServices = true
    setState(HEATER, "off")
    setState(BUDGET, minutesLeft.toString())
    onService("input_number", "set_value") { call ->
        setState(BUDGET, call.data.getValue("value").jsonPrimitive.content)
        null
    }
}
