package io.github.qin_guan.homer.apps.diningtable

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.flow.whenStateIsFor
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.flow.onEach
import kotlin.time.Duration.Companion.minutes

suspend fun HearthApp.diningTableLight() {
    val entities = Entities(hearth)

    entities.binarySensor.presenceSensorFp2B4c4PresenceSensor5.stateValueChanges()
        .onEach { Metrics.automationEvent("dining_table_light") }
        .whenStateIsFor(1.minutes) { it.isOff }
        .subscribe { entities.switch.diningTableLights.turnOff() }
}
