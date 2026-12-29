package io.github.qin_guan.homer.apps.diningtable

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.flow.whenStateIsFor
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.LivingRoomRemoteCommand
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

suspend fun HearthApp.dysonFan(home: Home) {
    val entities = Entities(hearth)
    val plug = entities.switch.livingRoomIkeaPlug
    val presence = listOf(
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor5,
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor4,
    )
    fun absent() = presence.all { it.state.isOff }
    val changes = presence.stateChanges().filter { it.stateValueChanged }

    changes
        .onEach { Metrics.automationEvent("dyson_fan") }
        .whenStateIsFor(45.seconds) { it.isOn }
        .subscribe {
            launch { plug.turnOn() }
            home.livingRoomRemoteCommands.send(LivingRoomRemoteCommand.Dyson)
        }

    changes
        .onEach { Metrics.automationEvent("dyson_fan") }
        .whenStateIsFor(30.seconds) { it.isOff }
        .subscribe {
            if (absent()) {
                // Power cycling the plug resets the Dyson, so the plug must always come back on.
                try {
                    plug.turnOff()
                } finally {
                    delay(10.seconds)
                    plug.turnOn()
                }
            }
        }

    launch { if (absent()) plug.turnOff() }
}
