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
import kotlin.time.Duration.Companion.minutes

suspend fun HearthApp.livingRoomLight() {
    val entities = Entities(hearth)
    val sensors = entities.binarySensor
    val light = entities.light.livingRoomKdk
    val laundryMode = entities.inputBoolean.liangYiMoShi
    val lightSensor = entities.sensor.presenceSensorFp2B4c4LightSensorLightLevel
    val triggers = listOf(
        sensors.presenceSensorFp2B4c4PresenceSensor2,
        sensors.presenceSensorFp2B4c4PresenceSensor3,
        sensors.presenceSensorFp2B4c4PresenceSensor4,
        sensors.presenceSensorFp2B4c4PresenceSensor5,
        sensors.presenceSensorFp2B4c4PresenceSensor7,
        sensors.presenceSensorFp2B4c4PresenceSensor8,
    )
    val presence = listOf(sensors.humanSensor2a872668AnyPresence) + triggers
    fun present() = presence.any { it.isOn }
    fun tooDark() = lightSensor.value?.let { it < 5 } == true

    lightSensor.stateValueChanges()
        .filter { !laundryMode.isOn }
        .onEach { Metrics.automationEvent("living_room_light") }
        .filter { tooDark() && present() }
        .debounce(5.minutes)
        .filter { tooDark() && present() }
        .subscribe { light.turnOn() }

    triggers.stateChanges()
        .filter { it.stateValueChanged && !laundryMode.isOn }
        .onEach { Metrics.automationEvent("living_room_light") }
        .filter { present() }
        .subscribe { if (tooDark()) light.turnOn() }

    presence.stateChanges()
        .filter { it.stateValueChanged && !laundryMode.isOn }
        .onEach { Metrics.automationEvent("living_room_light") }
        .filter { !present() }
        .debounce(3.minutes)
        .filter { !present() }
        .subscribe { light.turnOff() }

    launch { if (!present()) light.turnOff() }
}
