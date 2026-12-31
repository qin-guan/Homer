package io.github.qin_guan.homer.apps.bathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.presenceMetrics
import io.github.qin_guan.homer.codegen.Entities

suspend fun HearthApp.bathroomPresenceMetrics(home: Home) {
    val entities = Entities(hearth)
    presenceMetrics(
        home,
        "bathroom",
        entities.inputBoolean.bathroomPresence,
        listOf(entities.binarySensor.bathroomMotionOccupancy),
    )
}
