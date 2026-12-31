package io.github.qin_guan.homer.apps.kitchen

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.apps.presses
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.flow.filter

suspend fun HearthApp.kitchenLightSwitch() {
    val entities = Entities(hearth)
    val presses = entities.event.kitchenLightsAction.presses()

    presses
        .filter {
            Metrics.automationEvent("kitchen_light_switch")
            it == "double_left"
        }
        .subscribe { entities.switch.diningTableLights.toggle() }

    presses
        .filter {
            Metrics.automationEvent("kitchen_light_switch")
            it == "single_left"
        }
        .subscribe { entities.switch.kitchenLightsLeft.toggle() }
}
