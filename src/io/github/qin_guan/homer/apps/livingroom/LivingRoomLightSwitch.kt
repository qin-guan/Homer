package io.github.qin_guan.homer.apps.livingroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.apps.presses
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.flow.filter

suspend fun HearthApp.livingRoomLightSwitch() {
    val entities = Entities(hearth)
    val presses = entities.event.livingRoomLightsAction.presses()

    presses
        .filter {
            Metrics.automationEvent("living_room_light_switch")
            it == "single_center"
        }
        .subscribe { entities.light.livingRoomKdk.toggle() }

    presses
        .filter {
            Metrics.automationEvent("living_room_light_switch")
            it == "double_center"
        }
        .subscribe { entities.switch.diningTableLights.toggle() }
}
