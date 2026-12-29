package io.github.qin_guan.homer.apps.bedroom4

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.flow.turnedOn
import io.github.qin_guan.hearth.flow.whenStateIsFor
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.isBetween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Turns the Bedroom 4 ceiling fan and its light on with presence and off once the room is empty. */
suspend fun HearthApp.bedroom4Lights(home: Home) {
    val entities = Entities(hearth)
    val presence = entities.inputBoolean.bedroom4Presence
    val light = entities.inputBoolean.bedroom4Light
    val fan = entities.inputBoolean.bedroom4Fan
    val switch = entities.switch.bedroom4Lights
    val illuminance = entities.sensor.humanSensor2a06ead0Illuminance

    presence.stateValueChanges().turnedOn().subscribe {
        switch.turnOn()
        delay(1.seconds)

        val tooBright = illuminance.value?.let { it > 0 } == true
        val midnight = home.localTime(hearth.timeZone).isBetween(LocalTime.of(2, 0), LocalTime.of(6, 0))
        if (!tooBright && !midnight) light.turnOn()
        fan.turnOn()
    }

    presence.stateValueChanges().whenStateIsFor(3.minutes) { it.isOff }.subscribe {
        // Launched, so that one failing does not leave the others on.
        launch { light.turnOff() }
        launch { fan.turnOff() }
        delay(3.seconds)
        switch.turnOff()
    }
}
