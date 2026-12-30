package io.github.qin_guan.homer

import io.github.qin_guan.homer.dashboard.ApplianceCycleTracker
import io.github.qin_guan.homer.dashboard.DashboardState
import io.github.qin_guan.homer.services.BathroomStatusService
import io.github.qin_guan.homer.services.BlindCommand
import io.github.qin_guan.homer.services.BusService
import io.github.qin_guan.homer.services.LivingRoomRemoteCommand
import io.github.qin_guan.homer.services.WaterHeaterInventory
import io.github.qin_guan.homer.services.WaterHeaterTimerService
import io.github.qin_guan.homer.services.WeatherService
import kotlinx.coroutines.channels.Channel
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.toJavaInstant

/**
 * State shared between apps. There is one per process, and it outlives app restarts, which happen on every
 * reconnect. Apps must therefore not close or cancel the channels: receive with `for (x in channel)`,
 * never with `consumeEach`.
 */
class Home(
    /** Must be the clock Hearth runs on, so that apps follow virtual time in tests. */
    val clock: Clock = Clock.System,
    val weather: WeatherService = WeatherService(),
    /** Bus arrivals for the dashboard, or null without a DataMall account key. */
    val buses: BusService? = null,
) {
    val bathroomStatus = BathroomStatusService(clock)
    val waterHeater = WaterHeaterTimerService()
    val waterHeaterInventory = WaterHeaterInventory(clock)
    val blindCommands = Channel<BlindCommand>(Channel.UNLIMITED)
    val livingRoomRemoteCommands = Channel<LivingRoomRemoteCommand>(1)

    val dashboard = DashboardState(clock)

    // Only used by the dashboard app, but a wash takes longer than a connection may last.
    val washingMachine = ApplianceCycleTracker.washingMachine()
    val dishwasher = ApplianceCycleTracker.dishwasher()

    fun localTime(zone: ZoneId): LocalTime = clock.now().toJavaInstant().atZone(zone).toLocalTime()

    /** Lowers every balcony blind all the way. */
    suspend fun closeAllBlinds() = blindCommands.send(BlindCommand.GoTo(listOf(0, 1, 2), 3.0))
}

/** Whether this time is in [start, end), where the range may span midnight. */
fun LocalTime.isBetween(start: LocalTime, end: LocalTime): Boolean =
    if (start <= end) this >= start && this < end else this >= start || this < end
