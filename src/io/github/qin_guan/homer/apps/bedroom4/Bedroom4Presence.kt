package io.github.qin_guan.homer.apps.bedroom4

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.occupancy
import io.github.qin_guan.homer.codegen.BinarySensorEntity
import io.github.qin_guan.homer.codegen.Entities
import kotlin.time.Duration.Companion.seconds

suspend fun HearthApp.bedroom4Presence(home: Home) {
    val entities = Entities(hearth)
    occupancy(
        home,
        lastPresence = entities.inputDatetime.bedroom4LastPresence,
        presence = entities.inputBoolean.bedroom4Presence,
        // Not in the generated entities any more; without it the door never counts as closed.
        contactSensors = listOf(BinarySensorEntity("binary_sensor.bedroom_4_door_contact", hearth)),
        triggerSensors = listOf(entities.binarySensor.humanSensor2a06ead0Zone1Presence),
        delay = 2.seconds,
    )
}
