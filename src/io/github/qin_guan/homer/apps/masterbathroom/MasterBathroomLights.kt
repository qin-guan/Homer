package io.github.qin_guan.homer.apps.masterbathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.LightPlan
import io.github.qin_guan.homer.apps.core.presenceLights
import io.github.qin_guan.homer.codegen.Entities

suspend fun HearthApp.masterBathroomLights(home: Home) {
    val entities = Entities(hearth)
    val switches = entities.switch
    presenceLights(
        home,
        entities.inputBoolean.masterBathroomPresence,
        listOf(entities.sensor.masterBathroomSinkMotionIlluminance, entities.sensor.masterBathroomToiletMotionIlluminance),
        brightAbove = 100.0,
        LightPlan(
            night = listOf(switches.masterBathroomLightsCenter),
            day = listOf(switches.masterBathroomLightsLeft),
            evening = listOf(switches.masterBathroomLightsLeft, switches.masterBathroomLightsRight),
            lastMinute = listOf(switches.masterBathroomLightsLeft),
        ),
    )
}
