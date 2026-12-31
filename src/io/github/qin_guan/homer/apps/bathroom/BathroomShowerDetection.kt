package io.github.qin_guan.homer.apps.bathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.showerDetection
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.BathroomId

suspend fun HearthApp.bathroomShowerDetection(home: Home) {
    val entities = Entities(hearth)
    showerDetection(
        home,
        BathroomId.Bathroom,
        entities.inputBoolean.bathroomPresence,
        listOf(entities.binarySensor.bathroomMotionOccupancy),
    )
}
