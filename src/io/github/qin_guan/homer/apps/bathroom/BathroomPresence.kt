package io.github.qin_guan.homer.apps.bathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.occupancy
import io.github.qin_guan.homer.codegen.Entities
import kotlin.time.Duration.Companion.seconds

suspend fun HearthApp.bathroomPresence(home: Home) {
    val entities = Entities(hearth)
    occupancy(
        home,
        lastPresence = entities.inputDatetime.bathroomLastPresence,
        presence = entities.inputBoolean.bathroomPresence,
        contactSensors = listOf(entities.binarySensor.bathroomDoorContact),
        triggerSensors = listOf(entities.binarySensor.bathroomMotionOccupancy),
        delay = 30.seconds,
    )
}
