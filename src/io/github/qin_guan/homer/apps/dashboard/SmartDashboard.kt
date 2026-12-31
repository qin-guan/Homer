package io.github.qin_guan.homer.apps.dashboard

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.Entity
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.EntityState
import io.github.qin_guan.hearth.protocol.isAvailable
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.ClimateEntity
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.codegen.NumericSensorEntity
import io.github.qin_guan.homer.codegen.PersonEntity
import io.github.qin_guan.homer.dashboard.ApplianceCycleTracker
import io.github.qin_guan.homer.dashboard.ApplianceInfo
import io.github.qin_guan.homer.dashboard.ApplianceKind
import io.github.qin_guan.homer.dashboard.BathroomInfo
import io.github.qin_guan.homer.dashboard.BlindsInfo
import io.github.qin_guan.homer.dashboard.BusArrival
import io.github.qin_guan.homer.dashboard.BusInfo
import io.github.qin_guan.homer.dashboard.DayPhase
import io.github.qin_guan.homer.dashboard.DeviceInfo
import io.github.qin_guan.homer.dashboard.DeviceKind
import io.github.qin_guan.homer.dashboard.DoorInfo
import io.github.qin_guan.homer.dashboard.EnergyDevice
import io.github.qin_guan.homer.dashboard.EnergyInfo
import io.github.qin_guan.homer.dashboard.EnergyPart
import io.github.qin_guan.homer.dashboard.Format
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.HourForecast
import io.github.qin_guan.homer.dashboard.IndoorClimate
import io.github.qin_guan.homer.dashboard.LowBatteryInfo
import io.github.qin_guan.homer.dashboard.MediaInfo
import io.github.qin_guan.homer.dashboard.PersonInfo
import io.github.qin_guan.homer.dashboard.QuickToggle
import io.github.qin_guan.homer.dashboard.QuickToggleKind
import io.github.qin_guan.homer.dashboard.RoomInfo
import io.github.qin_guan.homer.dashboard.SmartStack
import io.github.qin_guan.homer.dashboard.Tint
import io.github.qin_guan.homer.dashboard.WaterHeaterInfo
import io.github.qin_guan.homer.dashboard.WeatherInfo
import io.github.qin_guan.homer.dashboard.WeatherText
import io.github.qin_guan.homer.dashboard.minus
import io.github.qin_guan.homer.dashboard.toLocal
import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BusArrivals
import io.github.qin_guan.homer.services.BusService
import io.github.qin_guan.homer.services.OpenMeteoForecast
import io.github.qin_guan.homer.watts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import org.slf4j.LoggerFactory
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.math.round
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val PUBLISH_INTERVAL = 1.seconds

/** Also how old the snapshot gets while nobody is looking. */
private val TICK_INTERVAL = 20.seconds

/** Older than this, Home Assistant's own weather is the better guess. */
private val FORECAST_EXPIRY = 1.hours

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.dashboard.SmartDashboard")

/**
 * Reads the home into a [HomeSnapshot] for the living room dashboard and publishes it to [Home.dashboard], which
 * ranks the cards. Rebuilt when a watched entity or Homer service changes, at most once a second, and on a timer so
 * time-based relevance moves on; with nobody looking, only on the timer. Also follows washing machine and dishwasher
 * cycles, which no single entity reports.
 */
suspend fun HearthApp.smartDashboard(home: Home) {
    val reader = HomeReader(home, Entities(hearth), hearth.timeZone)
    val watching = MutableStateFlow(false)

    launch { home.dashboard.hasViewers.collect(watching) }

    val ticks = flow {
        while (true) {
            emit(Unit)
            delay(TICK_INTERVAL)
        }
    }
    val updates = MutableStateFlow(0L) // Counts what the feeds below brought in.
    home.weather.forecasts().subscribe {
        reader.forecast = home.clock.now() to it
        updates.value++
    }
    home.buses?.let { buses ->
        launch {
            // DataMall is polled often, so only while a dashboard is open.
            watching.collectLatest { watched ->
                if (watched) {
                    buses.arrivals().collect {
                        reader.buses[it.service] = it
                        updates.value++
                    }
                }
            }
        }
    }

    var publishedAt: Instant? = null
    launch {
        merge(
            ticks,
            watching.map { },
            updates.map { },
            home.bathroomStatus.changes.map { },
            home.waterHeater.runStatus.map { },
            states.changes(reader.watchedEntityIds).map { },
        ).conflate().collect {
            try {
                reader.trackAppliances()
                val now = home.clock.now()
                if (watching.value || publishedAt.let { it == null || now - it >= TICK_INTERVAL - PUBLISH_INTERVAL }) {
                    home.dashboard.publish(reader.read())
                    publishedAt = now
                }
            } catch (e: IllegalArgumentException) {
                // A state that does not parse must not end the dashboard. The next change or tick retries.
                log.warn("Failed to build the dashboard snapshot", e)
            }
            delay(PUBLISH_INTERVAL)
        }
    }
}

private class Room(val id: String, val name: String, vararg val presence: Entity)

private class Device(
    val entity: Entity,
    val name: String,
    val roomId: String,
    val kind: DeviceKind,
    val temperature: NumericSensorEntity? = null,
)

private class Toggle(
    val entity: Entity,
    val label: String,
    val icon: String,
    val tint: Tint,
    val temperature: NumericSensorEntity? = null,
)

/** @property device The device the meter measures, when the dashboard also follows its state. */
private class EnergyMeter(val name: String, val sensor: NumericSensorEntity, val device: Entity? = null)

private class EnergySource(val name: String, vararg val meters: EnergyMeter)

private class HomeReader(private val home: Home, entities: Entities, private val zone: ZoneId) {
    /** The last forecast and when it came in. */
    @Volatile
    var forecast: Pair<Instant, OpenMeteoForecast>? = null

    /** The last arrivals of each bus service. */
    val buses = ConcurrentHashMap<String, BusArrivals>()

    private val binary = entities.binarySensor
    private val sensors = entities.sensor
    private val switches = entities.switch
    private val climates = entities.climate

    private val sun = entities.sun.sun
    private val weather = entities.weather.forecastHome
    private val indoorTemperature = sensors.livingRoomRemoteTemperature
    private val indoorHumidity = sensors.livingRoomRemoteHumidity
    private val frontDoor = binary.frontDoorContact
    private val hallway = binary.presenceSensorFp2B4c4PresenceSensor7
    private val laundryMode = entities.inputBoolean.liangYiMoShi
    private val blinds = entities.inputText.balconyBlindsState
    private val waterHeater = switches.waterHeaterSwitch
    private val waterHeaterBudget = entities.inputNumber.waterHeaterMinutesLeft
    private val media = entities.mediaPlayer.livingRoom
    private val dehumidifier = entities.humidifier.dmakerCn70515807922l
    private val dehumidifierTankFull = entities.event.dmakerCn70515807922lTankFullE71

    // person.homer is Homer itself, not someone who lives here.
    private val people = with(entities.person) { listOf(qinGuan, qinBo, guanXiuji, qinXin, xieRongYin) }

    private val rooms = listOf(
        Room(
            SmartStack.LIVING_ROOM,
            "客厅",
            binary.presenceSensorFp2B4c4PresenceSensor1,
            binary.presenceSensorFp2B4c4PresenceSensor2,
            binary.presenceSensorFp2B4c4PresenceSensor3,
            binary.presenceSensorFp2B4c4PresenceSensor4,
            binary.presenceSensorFp2B4c4PresenceSensor7,
        ),
        Room(SmartStack.DINING_ROOM, "餐厅", binary.presenceSensorFp2B4c4PresenceSensor5),
        Room(
            SmartStack.KITCHEN,
            "厨房",
            binary.humanSensor2a872668AnyPresence,
            binary.presenceSensorFp2B4c4PresenceSensor6,
        ),
        Room(
            SmartStack.BALCONY,
            "阳台",
            binary.humanSensor2aD15cf4AnyPresence,
            binary.presenceSensorFp2B4c4PresenceSensor8,
        ),
        Room("master", "主卧", binary.presenceSensorFp25939PresenceSensor1),
        Room("bedroom4", "卧室四", entities.inputBoolean.bedroom4Presence),
    )

    private fun aircon(entity: ClimateEntity, name: String, roomId: String, temperature: NumericSensorEntity) = Device(entity, name, roomId, DeviceKind.Aircon, temperature)

    // Only lights known to be wired to a relay of their own: some wall switch channels run decoupled and stay on.
    private val devices = listOf(
        Device(entities.light.livingRoomKdk, "客厅灯", SmartStack.LIVING_ROOM, DeviceKind.Light),
        Device(entities.fan.livingRoomKdk, "客厅风扇", SmartStack.LIVING_ROOM, DeviceKind.Fan),
        Device(switches.diningTableLights, "餐桌灯", SmartStack.DINING_ROOM, DeviceKind.Light),
        Device(switches.kitchenLightsRight, "厨房灯", SmartStack.KITCHEN, DeviceKind.Light),
        Device(switches.kitchenLightsLeft, "厨房夜灯", SmartStack.KITCHEN, DeviceKind.Light),
        Device(entities.fan.dmakerSg4682300181cS2Fan, "厨房风扇", SmartStack.KITCHEN, DeviceKind.Fan),
        Device(switches.balconyLights, "阳台灯", SmartStack.BALCONY, DeviceKind.Light),
        aircon(climates.daikinap59921, "客厅空调一", SmartStack.LIVING_ROOM, sensors.daikinap59921InsideTemperature),
        aircon(climates.daikinap16703, "客厅空调二", SmartStack.LIVING_ROOM, sensors.daikinap16703InsideTemperature),
        aircon(climates.daikinap79207, "主卧空调", "master", sensors.daikinap79207InsideTemperature),
        aircon(climates.daikinap97235, "卧室四空调", "bedroom4", sensors.daikinap97235InsideTemperature),
        aircon(climates.daikinap35095, "卧室二空调", "bedroom2", sensors.daikinap35095InsideTemperature),
        aircon(climates.daikinap25067, "卧室三空调", "bedroom3", sensors.daikinap25067InsideTemperature),
    )

    private val toggles = listOf(
        Toggle(entities.light.livingRoomKdk, "客厅灯", "fa-lightbulb", Tint.Amber),
        Toggle(switches.diningTableLights, "餐桌灯", "fa-utensils", Tint.Amber),
        Toggle(switches.balconyLights, "阳台灯", "fa-lightbulb", Tint.Amber),
        Toggle(switches.daikinap59921None, "空调一", "fa-snowflake", Tint.Ice, sensors.daikinap59921InsideTemperature),
        Toggle(switches.daikinap16703None, "空调二", "fa-snowflake", Tint.Ice, sensors.daikinap16703InsideTemperature),
        Toggle(entities.fan.livingRoomKdk, "风扇", "fa-fan", Tint.Mint),
    )

    private val energy = with(sensors) {
        listOf(
            EnergySource(
                EnergyPart.AIRCONS,
                EnergyMeter("客厅空调一", daikinap59921CompressorEstimatedPowerConsumption, climates.daikinap59921),
                EnergyMeter("客厅空调二", daikinap16703CompressorEstimatedPowerConsumption, climates.daikinap16703),
                EnergyMeter("主卧空调", daikinap79207CompressorEstimatedPowerConsumption, climates.daikinap79207),
                EnergyMeter("卧室四空调", daikinap97235CompressorEstimatedPowerConsumption, climates.daikinap97235),
                EnergyMeter("卧室二空调", daikinap35095CompressorEstimatedPowerConsumption, climates.daikinap35095),
                EnergyMeter("卧室三空调", daikinap25067CompressorEstimatedPowerConsumption, climates.daikinap25067),
            ),
            EnergySource("热水器", EnergyMeter("热水器", waterHeaterSwitchPower)),
            EnergySource("洗衣机", EnergyMeter("洗衣机", washingMachineCurrentConsumption)),
            EnergySource("洗碗机", EnergyMeter("洗碗机", dishwasherPlugCurrentConsumption)),
            EnergySource(
                "插座",
                EnergyMeter("卧室二插座", bedroom2IkeaPlugPower),
                EnergyMeter("卧室三插座", bedroom3IkeaPlugPower),
                EnergyMeter("卧室四插座", bedroom4IkeaPlugPower),
                EnergyMeter("主卧插座", masterBedroomIkeaPlugPower),
                EnergyMeter("客厅插座", livingRoomIkeaPlugPower),
                EnergyMeter("Wi-Fi 插座", smartWiFiPlugPower),
            ),
        )
    }

    private val batteries = with(sensors) {
        listOf(
            "前门传感器" to frontDoorBattery,
            "浴室门" to bathroomDoorBattery,
            "浴室人体" to bathroomMotionBattery,
            "浴室门口人体" to bathroomDoorMotionBattery,
            "浴室洗手台" to bathroomSinkMotionBattery,
            "浴室存在" to bathroomTuyaPresenceBattery,
            "主浴室门" to masterBathroomDoorBattery,
            "主浴室洗手台" to masterBathroomSinkMotionBattery,
            "主浴室马桶" to masterBathroomToiletMotionBattery,
            "主卧门" to masterBedroomDoorBattery,
            "窗帘一" to balconyBlind1MidContactBattery,
            "窗帘二" to balconyBlind2MidContactBattery,
            "窗帘三" to balconyBlind3MidContactBattery,
        ).map { (name, sensor) -> Triple(name, sensor, 15.0) } + Triple("打印机墨粉", dcpL2550dwBlackTonerRemaining, 10.0)
    }

    val watchedEntityIds: Set<String> = buildList<Entity?> {
        addAll(listOf(sun, weather, indoorTemperature, indoorHumidity, frontDoor, hallway, laundryMode, blinds))
        addAll(listOf(waterHeater, waterHeaterBudget, media, dehumidifier, dehumidifierTankFull))
        addAll(people)
        rooms.forEach { addAll(it.presence) }
        devices.forEach {
            add(it.entity)
            add(it.temperature)
        }
        toggles.forEach {
            add(it.entity)
            add(it.temperature)
        }
        energy.forEach { source -> source.meters.forEach { add(it.sensor) } }
        batteries.forEach { add(it.second) }
    }.mapNotNullTo(mutableSetOf()) { it?.entityId }

    fun trackAppliances() {
        val now = home.clock.now().toLocal(zone)
        home.washingMachine.update(now, sensors.washingMachineCurrentConsumption.watts.finite())
        home.dishwasher.update(now, sensors.dishwasherPlugCurrentConsumption.watts.finite())
    }

    fun read(): HomeSnapshot {
        val now = home.clock.now().toLocal(zone)
        val blinds = readBlinds()
        return HomeSnapshot(
            now = now.truncatedTo(ChronoUnit.MINUTES),
            phase = phaseFor(now.toLocalTime(), sun.attributes?.elevation, sun.attributes?.rising),
            zone = zone,
            weather = readForecast() ?: readHomeAssistantWeather(),
            indoor = IndoorClimate(indoorTemperature.value.rounded(1), indoorHumidity.value.rounded(0)),
            people = people.map(::readPerson),
            rooms = rooms.map(::readRoom),
            devices = devices.map(::readDevice),
            quickToggles = readQuickToggles(blinds),
            blinds = blinds,
            waterHeater = readWaterHeater(),
            bathrooms = listOf(
                readBathroom(BathroomId.Bathroom, "浴室"),
                readBathroom(BathroomId.MasterBathroom, "主浴室"),
            ),
            appliances = listOf(
                readAppliance(
                    ApplianceKind.WashingMachine,
                    "洗衣机",
                    home.washingMachine,
                    sensors.washingMachineCurrentConsumption,
                ),
                readAppliance(
                    ApplianceKind.Dishwasher,
                    "洗碗机",
                    home.dishwasher,
                    sensors.dishwasherPlugCurrentConsumption,
                ),
            ),
            energy = readEnergy(),
            buses = readBuses(now),
            frontDoor = DoorInfo(frontDoor.state.isOn, frontDoor.state.changedAt),
            media = readMedia(),
            lowBatteries = batteries.mapNotNull { (name, sensor, threshold) ->
                sensor.value.rounded(0)?.takeIf { sensor.value!! < threshold }?.let { LowBatteryInfo(name, it) }
            },
            dehumidifierTankFullAt = if (dehumidifier.state.isOn) null else readTimestamp(dehumidifierTankFull.state),
            laundryMode = laundryMode.state.isOn,
            hallwayOccupied = hallway.state.isOn,
        )
    }

    private val EntityState?.changedAt: LocalDateTime? get() = this?.lastChanged?.toLocal(zone)

    private fun readPerson(person: PersonEntity) = PersonInfo(
        person.entityId,
        person.friendlyName ?: person.entityId,
        person.state?.state == "home",
        person.state.changedAt,
    )

    private fun readRoom(room: Room): RoomInfo {
        val occupied = room.presence.any { it.state.isOn }
        val vacantSince = if (occupied) null else room.presence.mapNotNull { it.state.changedAt }.maxOrNull()
        return RoomInfo(room.id, room.name, occupied, vacantSince)
    }

    private fun readDevice(device: Device): DeviceInfo {
        val state = device.entity.state
        val aircon = device.entity as? ClimateEntity
        val on = if (aircon != null) state.isAvailable && state?.state != "off" else state.isOn
        return DeviceInfo(
            entityId = device.entity.entityId,
            name = device.name,
            roomId = device.roomId,
            kind = device.kind,
            on = on,
            onSince = if (on) state.changedAt else null,
            temperature = device.temperature?.value.rounded(1),
            targetTemperature = aircon?.attributes?.temperature,
            mode = if (aircon != null && on) state?.state else null,
        )
    }

    private fun readQuickToggles(blinds: BlindsInfo): List<QuickToggle> = toggles.map {
        QuickToggle(
            key = it.entity.entityId,
            label = it.label,
            icon = it.icon,
            kind = QuickToggleKind.Toggle,
            on = it.entity.state.isOn,
            available = it.entity.state.isAvailable,
            tint = it.tint,
            detail = it.temperature?.value?.finite()?.let(Format::temperature),
        )
    } + QuickToggle(
        "blinds",
        "窗帘",
        "blinds",
        QuickToggleKind.Blinds,
        on = blinds.percentClosed > 2,
        available = true,
        Tint.Sky,
        Format.blindsState(blinds.percentClosed / 100.0),
    ) + QuickToggle(
        "water-heater",
        "热水器",
        "fa-fire-flame-curved",
        QuickToggleKind.WaterHeater,
        on = waterHeater.state.isOn,
        available = waterHeater.state.isAvailable,
        Tint.Ember,
        "${round(home.waterHeaterInventory.stateOfChargeMinutes).toInt()} 分钟",
    )

    private fun readWaterHeater(): WaterHeaterInfo {
        val run = home.waterHeater.runStatus.value
        return WaterHeaterInfo(
            on = waterHeater.state.isOn,
            turnOffAt = run.turnOffAt,
            lastOnAt = run.lastTurnedOnAt,
            inventoryMinutes = home.waterHeaterInventory.stateOfChargeMinutes.rounded(1) ?: 0.0,
            budgetLeftMinutes = waterHeaterBudget.value.rounded(0),
        )
    }

    private fun readBathroom(id: BathroomId, name: String) = BathroomInfo(id, name, home.bathroomStatus.status(id), home.bathroomStatus.since(id)?.toLocal(zone))

    private fun readAppliance(
        kind: ApplianceKind,
        name: String,
        tracker: ApplianceCycleTracker,
        power: NumericSensorEntity,
    ) = ApplianceInfo(kind, name, tracker.status, tracker.startedAt, tracker.finishedAt, power.watts.rounded(-1))

    /** Each part's total is rounded from its meters' sum, so standby draw that rounds away per device still counts. */
    private fun readEnergy(): EnergyInfo {
        val parts = energy.map { source ->
            val readings = source.meters.map { it to (it.sensor.watts.finite() ?: 0.0) }
            EnergyPart(
                source.name,
                readings.sumOf { it.second }.rounded(-1) ?: 0.0,
                readings
                    .map { (meter, watts) -> EnergyDevice(meter.name, watts.rounded(-1) ?: 0.0, meter.device?.entityId) }
                    .filter { it.watts > 0 }
                    .sortedByDescending { it.watts },
            )
        }.filter { it.watts > 0 }.sortedByDescending { it.watts }
        return EnergyInfo(parts.sumOf { it.watts }, parts)
    }

    private fun readBuses(now: LocalDateTime): List<BusInfo> = BusService.SERVICES.mapNotNull { (service, _) -> buses[service] }.map { bus ->
        BusInfo(
            bus.service,
            bus.stop,
            bus.next.map { BusArrival(it.at.toLocal(zone), it.load) }.filter { it.at >= now - 1.minutes },
        )
    }

    private fun readMedia(): MediaInfo? {
        val state = media.state?.state?.takeIf { it == "playing" || it == "paused" } ?: return null
        fun text(attribute: String) = media.attribute(attribute)?.contentOrNull
        return MediaInfo(media.entityId, state, text("media_title"), text("media_artist"), text("app_name"))
    }

    private fun readBlinds(): BlindsInfo {
        val positions = try {
            Json.decodeFromString<List<Double>>(blinds.state?.state ?: "")
        } catch (_: IllegalArgumentException) {
            listOf(0.0, 0.0, 0.0)
        }
        return BlindsInfo(positions.map { it.coerceIn(0.0, BlindsInfo.CLOSED).rounded(1) ?: 0.0 })
    }

    /** An event entity's state is when it last happened. */
    private fun readTimestamp(state: EntityState?): LocalDateTime? = try {
        state?.takeIf { it.isAvailable }?.let { OffsetDateTime.parse(it.state).atZoneSameInstant(zone).toLocalDateTime() }
    } catch (_: DateTimeParseException) {
        null
    }

    private fun readHomeAssistantWeather(): WeatherInfo? {
        val condition = weather.state?.takeIf { it.isAvailable }?.state ?: return null
        return WeatherInfo(
            temperature = weather.attributes?.temperature.rounded(1),
            feelsLike = null,
            humidity = weather.attributes?.humidity?.toDouble(),
            code = WeatherText.fromHomeAssistantCondition(condition),
            isDay = sun.state?.state != "below_horizon",
            hours = emptyList(),
        )
    }

    private fun readForecast(): WeatherInfo? {
        val (fetchedAt, forecast) = forecast ?: return null
        if (home.clock.now() - fetchedAt > FORECAST_EXPIRY) return null

        val offset = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
        val hours = with(forecast.hourly) {
            time.mapIndexed { i, time ->
                HourForecast(
                    LocalDateTime.parse(time).atOffset(offset).atZoneSameInstant(zone).toLocalDateTime(),
                    temperature.getOrNull(i).rounded(0),
                    precipitationProbability.getOrNull(i),
                    weatherCode.getOrNull(i),
                )
            }
        }
        return with(forecast.current) {
            WeatherInfo(
                temperature.rounded(1),
                apparentTemperature.rounded(0),
                relativeHumidity.rounded(0),
                weatherCode,
                isDay != 0,
                hours,
            )
        }
    }
}

/** The part of the day, from the sun's elevation in degrees if it is known. */
internal fun phaseFor(time: LocalTime, sunElevation: Double?, sunRising: Boolean?): DayPhase {
    val morning = time < LocalTime.NOON
    return when {
        time < LocalTime.of(5, 0) -> DayPhase.LateNight

        sunElevation != null -> when {
            sunElevation < -4 -> if (morning) DayPhase.LateNight else DayPhase.Night
            sunElevation < 8 -> if (sunRising ?: morning) DayPhase.Dawn else DayPhase.Dusk
            else -> if (morning) DayPhase.Morning else DayPhase.Afternoon
        }

        time < LocalTime.of(6, 30) -> DayPhase.LateNight

        time < LocalTime.of(7, 30) -> DayPhase.Dawn

        morning -> DayPhase.Morning

        time < LocalTime.of(18, 30) -> DayPhase.Afternoon

        time < LocalTime.of(19, 30) -> DayPhase.Dusk

        else -> DayPhase.Night
    }
}

/** "nan" and "inf" are numbers to Kotlin, and Home Assistant sensors do report them. */
private fun Double?.finite(): Double? = this?.takeIf { it.isFinite() }

/** Rounded to [digits] after the decimal point, or before it if negative. */
private fun Double?.rounded(digits: Int): Double? {
    val scale = 10.0.pow(digits)
    return finite()?.let { round(it * scale) / scale }
}
