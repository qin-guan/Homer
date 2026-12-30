@file:OptIn(FlowPreview::class)

package io.github.qin_guan.homer.apps.kitchen

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

suspend fun HearthApp.kitchenFan() {
    val entities = Entities(hearth)
    val fan = entities.fan.dmakerSg4682300181cS2Fan
    val presence = listOf(
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor6,
        entities.binarySensor.humanSensor2a872668Zone1Presence,
    )
    fun present() = presence.any { it.isOn }
    val changes = presence.stateChanges().filter { it.stateValueChanged }

    changes
        .onEach { Metrics.automationEvent("kitchen_fan") }
        .filter { present() }
        .subscribe { fan.turnOn() }

    changes
        .onEach { Metrics.automationEvent("kitchen_fan") }
        .filter { !present() }
        .debounce(1.minutes)
        .filter { !present() }
        .subscribe { fan.turnOff() }

    launch { if (!present()) fan.turnOff() }
}
