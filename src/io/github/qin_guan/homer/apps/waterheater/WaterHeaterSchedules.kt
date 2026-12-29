package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.waterheater.WaterHeaterSchedules")

/** Temporary: heats the water at fixed times every day. To end it, remove it and its registration. */
suspend fun HearthApp.waterHeaterSchedule(home: Home) =
    heatForAnHour(home, listOf(9, 17, 20, 22).map { HeatingHour(it) })

/** Heats the water from midnight to 01:00 every Monday. */
suspend fun HearthApp.waterHeaterWeeklyHeating(home: Home) =
    heatForAnHour(home, listOf(HeatingHour(0, DayOfWeek.MONDAY)))

/** The hour of the day starting at [hour], every day or only on [day]. */
private class HeatingHour(val hour: Int, val day: DayOfWeek? = null) {
    val cron = "0 $hour * * ${day?.value ?: "*"}"
}

/** Keeps the heater on during [hours]. An app that starts in the middle of one, e.g. after a reconnect, heats for the rest. */
private suspend fun HearthApp.heatForAnHour(home: Home, hours: List<HeatingHour>) {
    fun currentEnd(): Instant? {
        val now = home.clock.now().toJavaInstant().atZone(hearth.timeZone)
        if (hours.none { it.hour == now.hour && (it.day == null || it.day == now.dayOfWeek) }) return null
        return now.with(LocalTime.of(now.hour, 0)).plusHours(1).toInstant().toKotlinInstant()
    }

    // Retries only until the heater is on, so that switching it off by hand is respected.
    suspend fun heat() {
        while (true) {
            val end = currentEnd() ?: return
            try {
                val controller = checkNotNull(home.waterHeater.controller) { "The water heater controller is not running" }
                controller.heatUntil("it is a scheduled heating hour", end)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Could not start scheduled heating; retrying: {}", e.message)
                delay(10.seconds)
            }
        }
    }

    hours.forEach { schedule.cron(it.cron) { heat() } }
    launch { heat() }
}
