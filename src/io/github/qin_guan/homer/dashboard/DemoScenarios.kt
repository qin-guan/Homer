package io.github.qin_guan.homer.dashboard

import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BathroomState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.round
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * Sample homes for previewing the dashboard without Home Assistant and for tests. Local times are today's date at the
 * scenario's time of day; the water heater's are relative to the actual time, so that its countdown runs.
 */
object DemoScenarios {
    val NAMES = listOf("morning", "rain", "evening", "bedtime", "away", "hot")

    /** The scenario called [name], or the morning if there is none. */
    fun create(name: String, at: Instant = Clock.System.now()): HomeSnapshot {
        val today = at.toJavaInstant().atZone(ZoneId.systemDefault()).toLocalDate()
        return when (name) {
            "rain" -> rain(today.atTime(15, 20), at)
            "evening" -> evening(today.atTime(20, 40), at)
            "bedtime" -> bedtime(today.atTime(23, 45), at)
            "away" -> away(today.atTime(14, 5), at)
            "hot" -> hot(today.atTime(13, 30), at)
            else -> morning(nextWeekday(today).atTime(7, 45), at)
        }
    }

    private fun nextWeekday(date: LocalDate): LocalDate = generateSequence(date) { it.plusDays(1) }
        .first { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }

    private fun morning(now: LocalDateTime, at: Instant) = base(now, DayPhase.Morning, at).copy(
        weather = weather(now, code = 1, temperature = 27.6, rain = listOf(5, 10, 10, 20, 25, 30, 30, 40)),
        hallwayOccupied = true,
        bathrooms = listOf(
            BathroomInfo(BathroomId.Bathroom, "浴室", BathroomState.Occupied, now - 4.minutes),
            BathroomInfo(BathroomId.MasterBathroom, "主浴室", BathroomState.Unoccupied, null),
        ),
        buses = buses(now, listOf(3, 14, 26), listOf(8, 19, 33)),
    )

    private fun rain(now: LocalDateTime, at: Instant) = base(now, DayPhase.Afternoon, at).copy(
        weather = weather(now, code = 3, temperature = 29.1, rain = listOf(35, 65, 85, 90, 70, 40, 20, 10)),
        appliances = listOf(
            ApplianceInfo(
                ApplianceKind.WashingMachine,
                "洗衣机",
                ApplianceStatus.Finished,
                now - 78.minutes,
                now - 18.minutes,
                0.0,
            ),
            ApplianceInfo(ApplianceKind.Dishwasher, "洗碗机", ApplianceStatus.Idle, null, null, 0.0),
        ),
        devices = devices(now, "climate.daikinap35095"),
        buses = buses(now, listOf(6, 18), listOf(11, 24)),
    )

    private fun evening(now: LocalDateTime, at: Instant) = base(now, DayPhase.Night, at).copy(
        weather = weather(now, code = 2, temperature = 27.2, rain = listOf(10, 10, 5, 5, 5, 10, 10, 15), isDay = false),
        bathrooms = listOf(
            BathroomInfo(BathroomId.Bathroom, "浴室", BathroomState.Unoccupied, null),
            BathroomInfo(BathroomId.MasterBathroom, "主浴室", BathroomState.Showering, now - 7.minutes),
        ),
        waterHeater = WaterHeaterInfo(
            on = true,
            turnOffAt = at + 8.minutes + 24.seconds,
            lastOnAt = at - 4.minutes,
            inventoryMinutes = 6.4,
            budgetLeftMinutes = 71.0,
        ),
        appliances = listOf(
            ApplianceInfo(ApplianceKind.WashingMachine, "洗衣机", ApplianceStatus.Idle, null, null, 0.0),
            ApplianceInfo(ApplianceKind.Dishwasher, "洗碗机", ApplianceStatus.Running, now - 36.minutes, null, 1870.0),
        ),
        media = MediaInfo("media_player.living_room", "playing", "晴天", "周杰伦", "Spotify"),
        devices = devices(now, "light.living_room_kdk", "climate.daikinap59921"),
        energy = energy(
            EnergyPart("热水器", 2980.0, listOf(EnergyDevice("热水器", 2980.0))),
            EnergyPart("洗碗机", 1870.0, listOf(EnergyDevice("洗碗机", 1870.0))),
            EnergyPart(EnergyPart.AIRCONS, 620.0, listOf(EnergyDevice("客厅空调一", 620.0, "climate.daikinap59921"))),
            EnergyPart("插座", 140.0, listOf(EnergyDevice("客厅插座", 90.0), EnergyDevice("主卧插座", 50.0))),
        ),
        buses = buses(now, listOf(9, 21), listOf(4, 17)),
    )

    private fun bedtime(now: LocalDateTime, at: Instant) = base(now, DayPhase.Night, at).copy(
        weather = weather(now, code = 0, temperature = 26.4, rain = listOf(0, 0, 5, 5, 0, 0, 0, 0), isDay = false),
        rooms = rooms(now, occupied = emptySet(), vacantMinutes = 20),
        devices = devices(
            now,
            "light.living_room_kdk",
            "switch.dining_table_lights",
            "switch.balcony_lights",
            "climate.daikinap59921",
            "climate.daikinap79207",
        ),
        energy = energy(
            EnergyPart(
                EnergyPart.AIRCONS,
                1240.0,
                listOf(
                    EnergyDevice("客厅空调一", 760.0, "climate.daikinap59921"),
                    EnergyDevice("主卧空调", 480.0, "climate.daikinap79207"),
                ),
            ),
            EnergyPart("插座", 520.0, listOf(EnergyDevice("客厅插座", 380.0), EnergyDevice("主卧插座", 140.0))),
        ),
    )

    private fun away(now: LocalDateTime, at: Instant) = base(now, DayPhase.Afternoon, at).copy(
        weather = weather(now, code = 1, temperature = 31.5, rain = listOf(10, 15, 20, 25, 20, 15, 10, 10)),
        people = people(now, home = emptySet()),
        rooms = rooms(now, occupied = emptySet(), vacantMinutes = 50),
        devices = devices(now, "climate.daikinap59921", "switch.balcony_lights", "fan.living_room_kdk"),
        frontDoor = DoorInfo(false, now - 48.minutes),
        energy = energy(
            EnergyPart(EnergyPart.AIRCONS, 1180.0, listOf(EnergyDevice("客厅空调一", 1180.0, "climate.daikinap59921"))),
            EnergyPart("插座", 280.0, listOf(EnergyDevice("客厅插座", 160.0), EnergyDevice("卧室四插座", 120.0))),
        ),
    )

    private fun hot(now: LocalDateTime, at: Instant) = base(now, DayPhase.Afternoon, at).copy(
        weather = weather(now, code = 0, temperature = 33.4, rain = listOf(5, 5, 10, 15, 30, 45, 35, 20)),
        indoor = IndoorClimate(30.4, 71.0),
        frontDoor = DoorInfo(true, now - 3.minutes),
        people = people(
            now,
            home = setOf("person.qin_guan", "person.qin_bo", "person.guan_xiuji"),
            arrived = "person.qin_bo",
        ),
        lowBatteries = listOf(LowBatteryInfo("前门传感器", 9.0), LowBatteryInfo("窗帘二", 12.0)),
    )

    private fun base(now: LocalDateTime, phase: DayPhase, at: Instant) = HomeSnapshot(
        now = now,
        phase = phase,
        indoor = IndoorClimate(27.4, 64.0),
        people = people(now, setOf("person.qin_guan", "person.qin_bo", "person.guan_xiuji", "person.qin_xin")),
        rooms = rooms(now, occupied = setOf(SmartStack.LIVING_ROOM), vacantMinutes = 30),
        devices = devices(now),
        quickToggles = listOf(
            toggle("light.living_room_kdk", "客厅灯", "fa-lightbulb", Tint.Amber, on = phase == DayPhase.Night),
            toggle("switch.dining_table_lights", "餐桌灯", "fa-utensils", Tint.Amber),
            toggle("switch.balcony_lights", "阳台灯", "fa-lightbulb", Tint.Amber),
            toggle("switch.daikinap59921_none", "空调一", "fa-snowflake", Tint.Ice, detail = "27.4°"),
            toggle("switch.daikinap16703_none", "空调二", "fa-snowflake", Tint.Ice, detail = "27.8°"),
            toggle("fan.living_room_kdk", "风扇", "fa-fan", Tint.Mint, on = true),
            QuickToggle("blinds", "窗帘", "blinds", QuickToggleKind.Blinds, false, true, Tint.Sky, "全开"),
            QuickToggle(
                "water-heater",
                "热水器",
                "fa-fire-flame-curved",
                QuickToggleKind.WaterHeater,
                false,
                true,
                Tint.Ember,
                "12 分钟",
            ),
        ),
        blinds = BlindsInfo(listOf(0.0, 0.0, 0.6)),
        waterHeater = WaterHeaterInfo(inventoryMinutes = 12.4, budgetLeftMinutes = 96.0, lastOnAt = at - 9.hours),
        bathrooms = listOf(
            BathroomInfo(BathroomId.Bathroom, "浴室", BathroomState.Unoccupied, null),
            BathroomInfo(BathroomId.MasterBathroom, "主浴室", BathroomState.Unoccupied, null),
        ),
        appliances = listOf(
            ApplianceInfo(ApplianceKind.WashingMachine, "洗衣机", ApplianceStatus.Idle, null, null, 0.0),
            ApplianceInfo(ApplianceKind.Dishwasher, "洗碗机", ApplianceStatus.Idle, null, null, 0.0),
        ),
        energy = energy(
            EnergyPart("插座", 520.0, listOf(EnergyDevice("客厅插座", 380.0), EnergyDevice("主卧插座", 140.0))),
        ),
        frontDoor = DoorInfo(false, now - 2.hours),
    )

    private fun toggle(
        key: String,
        label: String,
        icon: String,
        tint: Tint,
        on: Boolean = false,
        detail: String? = null,
    ) = QuickToggle(key, label, icon, QuickToggleKind.Toggle, on, available = true, tint, detail)

    private fun energy(vararg parts: EnergyPart) = EnergyInfo(parts.sumOf { it.watts }, parts.toList())

    private fun weather(
        now: LocalDateTime,
        code: Int,
        temperature: Double,
        rain: List<Int>,
        isDay: Boolean = true,
    ): WeatherInfo {
        val hourStart = now.truncatedTo(ChronoUnit.HOURS)
        val hours = rain.mapIndexed { i, chance ->
            val hourCode = if (chance >= 60) {
                63
            } else if (chance >= 40) {
                80
            } else {
                code
            }
            HourForecast(hourStart.plusHours(i.toLong()), round(temperature - i * 0.4), chance, hourCode)
        }
        return WeatherInfo(temperature, round(temperature + 4), 74.0, code, isDay, hours)
    }

    private fun people(now: LocalDateTime, home: Set<String>, arrived: String? = null) = listOf(
        "person.qin_guan" to "Qin Guan",
        "person.qin_bo" to "Qin Bo",
        "person.guan_xiuji" to "Guan Xiuji",
        "person.qin_xin" to "Qin Xin",
        "person.xie_rong_yin" to "Xie Rong Yin",
    ).map { (id, name) -> PersonInfo(id, name, id in home, if (id == arrived) now - 4.minutes else now - 5.hours) }

    private fun rooms(now: LocalDateTime, occupied: Set<String>, vacantMinutes: Int) = listOf(
        SmartStack.LIVING_ROOM to "客厅",
        SmartStack.DINING_ROOM to "餐厅",
        SmartStack.KITCHEN to "厨房",
        SmartStack.BALCONY to "阳台",
        "master" to "主卧",
        "bedroom4" to "卧室四",
    ).map { (id, name) -> RoomInfo(id, name, id in occupied, if (id in occupied) null else now - vacantMinutes.minutes) }

    private fun devices(now: LocalDateTime, vararg on: String): List<DeviceInfo> {
        fun device(id: String, name: String, room: String, kind: DeviceKind, temperature: Double? = null): DeviceInfo {
            val isOn = id in on
            val cooling = isOn && kind == DeviceKind.Aircon
            return DeviceInfo(
                id, name, room, kind, isOn,
                onSince = if (isOn) now - 95.minutes else null,
                temperature = temperature,
                targetTemperature = if (cooling) 26.0 else null,
                mode = if (cooling) "cool" else null,
            )
        }

        return listOf(
            device("light.living_room_kdk", "客厅灯", SmartStack.LIVING_ROOM, DeviceKind.Light),
            device("fan.living_room_kdk", "客厅风扇", SmartStack.LIVING_ROOM, DeviceKind.Fan),
            device("switch.dining_table_lights", "餐桌灯", SmartStack.DINING_ROOM, DeviceKind.Light),
            device("switch.kitchen_lights_right", "厨房灯", SmartStack.KITCHEN, DeviceKind.Light),
            device("switch.balcony_lights", "阳台灯", SmartStack.BALCONY, DeviceKind.Light),
            device("climate.daikinap59921", "客厅空调一", SmartStack.LIVING_ROOM, DeviceKind.Aircon, 27.4),
            device("climate.daikinap16703", "客厅空调二", SmartStack.LIVING_ROOM, DeviceKind.Aircon, 27.8),
            device("climate.daikinap79207", "主卧空调", "master", DeviceKind.Aircon, 26.9),
            device("climate.daikinap35095", "卧室二空调", "bedroom2", DeviceKind.Aircon, 28.1),
        )
    }

    private fun buses(now: LocalDateTime, service74: List<Int>, service54: List<Int>) = listOf(
        BusInfo("74", "53139", service74.map { BusArrival(now + it.minutes + 20.seconds, "SEA") }),
        BusInfo("54", "53131", service54.map { BusArrival(now + it.minutes + 20.seconds, "SDA") }),
    )
}
