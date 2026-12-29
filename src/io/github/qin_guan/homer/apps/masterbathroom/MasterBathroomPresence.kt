package io.github.qin_guan.homer.apps.masterbathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.occupancy
import io.github.qin_guan.homer.codegen.Entities
import kotlin.time.Duration.Companion.seconds

suspend fun HearthApp.masterBathroomPresence(home: Home) {
    val entities = Entities(hearth)
    occupancy(
        home,
        lastPresence = entities.inputDatetime.masterBathroomLastPresence,
        presence = entities.inputBoolean.masterBathroomPresence,
        contactSensors = listOf(entities.binarySensor.masterBathroomDoorContact),
        triggerSensors = listOf(
            entities.binarySensor.masterBathroomSinkMotionOccupancy,
            entities.binarySensor.masterBathroomToiletMotionOccupancy,
        ),
        delay = 12.seconds,
    )
}
