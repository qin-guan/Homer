package io.github.qin_guan.homer.apps.masterbathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.presenceMetrics
import io.github.qin_guan.homer.codegen.Entities

suspend fun HearthApp.masterBathroomPresenceMetrics(home: Home) {
    val entities = Entities(hearth)
    presenceMetrics(
        home,
        "master_bathroom",
        entities.inputBoolean.masterBathroomPresence,
        listOf(
            entities.binarySensor.masterBathroomSinkMotionOccupancy,
            entities.binarySensor.masterBathroomToiletMotionOccupancy,
        ),
    )
}
