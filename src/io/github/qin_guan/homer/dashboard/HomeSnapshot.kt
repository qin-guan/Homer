package io.github.qin_guan.homer.dashboard

import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.WaterHeaterInventory
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.round
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinDuration

/**
 * Everything the dashboard knows about the home at one moment. Plain data with value equality: [SmartStack] ranks
 * cards from it, and the page renders it. A [LocalDateTime] is in the home's time zone, [zone].
 */
data class HomeSnapshot(
    /** When the snapshot was taken, truncated to the minute so that it only changes once a minute. */
    val now: LocalDateTime,
    val phase: DayPhase,
    val zone: ZoneId = ZoneId.systemDefault(),
    val weather: WeatherInfo? = null,
    val indoor: IndoorClimate = IndoorClimate(null, null),
    val people: List<PersonInfo> = emptyList(),
    val rooms: List<RoomInfo> = emptyList(),
    /** Lights, fans and aircons that can be left running in an empty room. */
    val devices: List<DeviceInfo> = emptyList(),
    /** Living room controls shown in the dock. */
    val quickToggles: List<QuickToggle> = emptyList(),
    val blinds: BlindsInfo = BlindsInfo(listOf(0.0, 0.0, 0.0)),
    val waterHeater: WaterHeaterInfo = WaterHeaterInfo(),
    val bathrooms: List<BathroomInfo> = emptyList(),
    val appliances: List<ApplianceInfo> = emptyList(),
    val energy: EnergyInfo = EnergyInfo(0.0, emptyList()),
    val buses: List<BusInfo> = emptyList(),
    val frontDoor: DoorInfo = DoorInfo(false, null),
    val media: MediaInfo? = null,
    val lowBatteries: List<LowBatteryInfo> = emptyList(),
    /** When the dehumidifier last reported a full tank while it is still off, otherwise null. */
    val dehumidifierTankFullAt: LocalDateTime? = null,
    /** 晾衣模式: living room fan and light automations are paused while clothes dry. */
    val laundryMode: Boolean = false,
    /** Someone is standing in the hallway by the front door, usually about to head out. */
    val hallwayOccupied: Boolean = false,
) {
    /**
     * No tracked person is home and no room senses anyone. People without a tracked phone still count through room
     * presence, so this stays false while anyone is moving around.
     */
    val nobodyHome: Boolean
        get() = people.isNotEmpty() && people.none { it.home } && rooms.none { it.occupied }

    fun room(id: String): RoomInfo? = rooms.find { it.id == id }
}

enum class DayPhase { LateNight, Dawn, Morning, Afternoon, Dusk, Night }

data class WeatherInfo(
    val temperature: Double?,
    val feelsLike: Double?,
    val humidity: Double?,
    /** WMO weather code. */
    val code: Int,
    val isDay: Boolean,
    val hours: List<HourForecast>,
) {
    val isRaining: Boolean get() = WeatherText.isRainy(code)

    /** Highest chance of rain, in percent, among the forecast hours that start within [window]. */
    fun rainChanceWithin(now: LocalDateTime, window: Duration): Int =
        hours.filter { it.time >= now - 1.hours && it.time < now + window }
            .maxOfOrNull { it.precipitationProbability ?: 0 } ?: 0
}

data class HourForecast(
    val time: LocalDateTime,
    val temperature: Double?,
    val precipitationProbability: Int?,
    val code: Int?,
)

data class IndoorClimate(val temperature: Double?, val humidity: Double?)

data class PersonInfo(val id: String, val name: String, val home: Boolean, val since: LocalDateTime?) {
    val initials: String
        get() = name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
}

/** @property vacantSince When the last presence sensor in the room cleared, while the room is empty. */
data class RoomInfo(val id: String, val name: String, val occupied: Boolean, val vacantSince: LocalDateTime?)

enum class DeviceKind { Light, Fan, Aircon }

data class DeviceInfo(
    val entityId: String,
    val name: String,
    val roomId: String,
    val kind: DeviceKind,
    val on: Boolean,
    val onSince: LocalDateTime?,
    val temperature: Double? = null,
    val targetTemperature: Double? = null,
    val mode: String? = null,
)

enum class QuickToggleKind { Toggle, Blinds, WaterHeater }

enum class Tint { Amber, Ice, Mint, Sky, Ember }

data class QuickToggle(
    val key: String,
    val label: String,
    val icon: String,
    val kind: QuickToggleKind,
    val on: Boolean,
    val available: Boolean,
    val tint: Tint,
    val detail: String? = null,
)

/** @property positions Each blind's position, from 0 (fully up, open) to [CLOSED] (fully down). */
data class BlindsInfo(val positions: List<Double>) {
    val anyOpen: Boolean get() = positions.any { it < CLOSED - 0.1 }

    /** How far the blinds are down on average, 0 to 100. */
    val percentClosed: Int get() = if (positions.isEmpty()) 0 else round(positions.average() / CLOSED * 100).toInt()

    companion object {
        const val CLOSED = 3.0
    }
}

data class WaterHeaterInfo(
    val on: Boolean = false,
    val turnOffAt: Instant? = null,
    val lastOnAt: Instant? = null,
    /** Estimated usable heat in the tank, in minutes of element time. */
    val inventoryMinutes: Double = 0.0,
    val capacityMinutes: Double = WaterHeaterInventory.CapacityMinutes,
    val budgetLeftMinutes: Double? = null,
) {
    val inventoryFraction: Double
        get() = if (capacityMinutes <= 0) 0.0 else (inventoryMinutes / capacityMinutes).coerceIn(0.0, 1.0)
}

data class BathroomInfo(val id: BathroomId, val name: String, val state: BathroomState, val since: LocalDateTime?)

enum class ApplianceKind { WashingMachine, Dishwasher }

enum class ApplianceStatus { Idle, Running, Finished }

data class ApplianceInfo(
    val kind: ApplianceKind,
    val name: String,
    val status: ApplianceStatus,
    val startedAt: LocalDateTime?,
    val finishedAt: LocalDateTime?,
    val watts: Double?,
)

/** @property entityId The device the meter belongs to where the dashboard follows it too, such as an aircon. */
data class EnergyDevice(val name: String, val watts: Double, val entityId: String? = null)

/** @property devices The meters behind this part that are drawing power, highest first. */
data class EnergyPart(val name: String, val watts: Double, val devices: List<EnergyDevice> = emptyList()) {
    companion object {
        /** The part for every aircon's compressor, which the breakdown lists unit by unit even when idle. */
        const val AIRCONS = "空调"
    }
}

data class EnergyInfo(val totalWatts: Double, val parts: List<EnergyPart>)

/** @property load LTA crowding: SEA seats available, SDA standing available, LSD limited standing. */
data class BusArrival(val at: LocalDateTime, val load: String?)

data class BusInfo(val service: String, val stop: String, val arrivals: List<BusArrival>)

data class DoorInfo(val open: Boolean, val lastChanged: LocalDateTime?)

data class MediaInfo(
    val entityId: String,
    val state: String,
    val title: String?,
    val artist: String?,
    val app: String?,
) {
    val isPlaying: Boolean get() = state == "playing"
}

data class LowBatteryInfo(val name: String, val percent: Double)

internal fun Instant.toLocal(zone: ZoneId): LocalDateTime = toJavaInstant().atZone(zone).toLocalDateTime()

internal operator fun LocalDateTime.plus(duration: Duration): LocalDateTime = plus(duration.toJavaDuration())

internal operator fun LocalDateTime.minus(duration: Duration): LocalDateTime = minus(duration.toJavaDuration())

/** The time from [earlier] to this, negative if this comes first. */
internal infix fun LocalDateTime.since(earlier: LocalDateTime): Duration =
    java.time.Duration.between(earlier, this).toKotlinDuration()
