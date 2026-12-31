package io.github.qin_guan.homer.apps.bedroom4

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.homer.codegen.Entities
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private const val FAN_STEP = 16.0

/** Boosts the Bedroom 4 fan briefly when the aircon starts, and raises it again a while after the aircon stops. */
suspend fun HearthApp.bedroom4AirconFanSpeed() {
    val entities = Entities(hearth)
    val presence = entities.inputBoolean.bedroom4Presence
    val fanSpeed = entities.inputNumber.bedroom4FanSpeed

    entities.climate.daikinap97235.stateValueChanges().subscribe { change ->
        if (presence.state.isOff) return@subscribe
        when {
            change.old.isOff -> {
                fanSpeed.setValue(FAN_STEP * 5)
                schedule.runIn(5.minutes) { fanSpeed.setValue(FAN_STEP) }
            }

            change.new.isOff -> schedule.runIn(2.hours) { fanSpeed.setValue(FAN_STEP * 2) }
        }
    }
}
