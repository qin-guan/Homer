@file:OptIn(FlowPreview::class)

package io.github.qin_guan.homer.apps.livingroom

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
import kotlin.time.Duration.Companion.seconds

suspend fun HearthApp.livingRoomFan() {
    val entities = Entities(hearth)
    val fan = entities.fan.livingRoomKdk
    val laundryMode = entities.inputBoolean.liangYiMoShi
    val temperature = entities.sensor.daikinap16703InsideTemperature
    val presence = listOf(
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor2,
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor3,
    )
    fun present() = presence.any { it.isOn }
    fun tooCold() = temperature.value?.let { it < 26 } == true
    val changes = presence.stateChanges().filter { it.stateValueChanged && !laundryMode.isOn }

    temperature.stateValueChanges()
        .filter { !laundryMode.isOn }
        .onEach { Metrics.automationEvent("living_room_fan") }
        .filter { tooCold() }
        .subscribe { fan.turnOff() }

    changes
        .onEach { Metrics.automationEvent("living_room_fan") }
        .filter { present() }
        .debounce(10.seconds)
        .filter { present() }
        .subscribe { if (!tooCold()) fan.turnOn() }

    changes
        .onEach { Metrics.automationEvent("living_room_fan") }
        .filter { !present() }
        .debounce(60.seconds)
        .filter { !present() }
        .subscribe { fan.turnOff() }

    launch { if (!present()) fan.turnOff() }
}
