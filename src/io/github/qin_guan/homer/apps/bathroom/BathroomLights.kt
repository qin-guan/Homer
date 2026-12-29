package io.github.qin_guan.homer.apps.bathroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.core.LightPlan
import io.github.qin_guan.homer.apps.core.presenceLights
import io.github.qin_guan.homer.codegen.Entities

suspend fun HearthApp.bathroomLights(home: Home) {
    val entities = Entities(hearth)
    val switches = entities.switch
    presenceLights(
        home,
        entities.inputBoolean.bathroomPresence,
        listOf(entities.sensor.bathroomMotionIlluminance),
        brightAbove = 25.0,
        LightPlan(
            night = listOf(switches.bathroomLightsRight),
            day = listOf(switches.bathroomLightsCenter),
            evening = listOf(switches.bathroomLightsCenter, switches.bathroomLightsLeft),
            lastMinute = listOf(switches.bathroomLightsRight),
        ),
    )
}
