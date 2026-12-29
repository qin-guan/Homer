package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.flow.whenStateIsFor
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.InputBooleanEntity
import io.github.qin_guan.homer.codegen.NumericSensorEntity
import io.github.qin_guan.homer.codegen.SwitchEntity
import io.github.qin_guan.homer.codegen.turnOff
import io.github.qin_guan.homer.codegen.turnOn
import kotlinx.coroutines.flow.filter
import org.slf4j.LoggerFactory
import java.time.LocalTime
import kotlin.time.Duration.Companion.seconds

private val log = LoggerFactory.getLogger("PresenceLights")

/** The switches to turn on at each time of day. */
class LightPlan(
    val night: List<SwitchEntity>,
    val day: List<SwitchEntity>,
    val evening: List<SwitchEntity>,
    /** From 23:59 to midnight, which the NetDaemon app's ranges left to its fallback. */
    val lastMinute: List<SwitchEntity>,
) {
    val all: List<SwitchEntity> = (night + day + evening + lastMinute).distinctBy { it.entityId }

    fun at(time: LocalTime): List<SwitchEntity> = when {
        time < LocalTime.of(6, 0) -> night
        time < LocalTime.of(18, 0) -> day
        time < LocalTime.of(23, 59) -> evening
        else -> lastMinute
    }
}

/**
 * Turns a bathroom's lights on with its presence, unless the room's [illuminance] sensors all read above [brightAbove],
 * and off again 1.5 minutes after the room empties.
 */
suspend fun HearthApp.presenceLights(
    home: Home,
    presence: InputBooleanEntity,
    illuminance: List<NumericSensorEntity>,
    brightAbove: Double,
    plan: LightPlan,
) {
    presence.stateChanges().filter { it.stateValueChanged && presence.state.isOn }.subscribe {
        // The darkest sensor decides. Sensors without a reading are ignored.
        if (illuminance.mapNotNull { it.value }.minOrNull()?.let { it > brightAbove } == true) {
            log.info("Too bright, therefore skipping turning on lights")
            return@subscribe
        }
        val lights = plan.at(home.localTime(hearth.timeZone))
        log.info("Turning on lights {}", lights.map { it.entityId })
        lights.turnOn()
    }

    presence.stateChanges()
        .filter { it.stateValueChanged }
        .whenStateIsFor(90.seconds) { it.isOff }
        .subscribe {
            log.info("Turning off lights")
            plan.all.turnOff()
        }
}
