package io.github.qin_guan.homer.apps.masterbathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.showerDetection
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.BathroomId

suspend fun HearthApp.masterBathroomShowerDetection(home: Home) {
    val entities = Entities(hearth)
    showerDetection(
        home,
        BathroomId.MasterBathroom,
        entities.inputBoolean.masterBathroomPresence,
        listOf(
            entities.binarySensor.masterBathroomSinkMotionOccupancy,
            entities.binarySensor.masterBathroomToiletMotionOccupancy,
        ),
    )
}
