package io.github.qin_guan.homer.apps.remotes

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.hearth.protocol.newValue
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.serialization.json.JsonPrimitive

private const val DEVICE = "Bedroom 4 Fanco"

private fun fanSpeed(percent: Double?): Int = when {
    percent == null -> 0
    percent <= 16 -> 1
    percent <= 33 -> 2
    percent <= 50 -> 3
    percent <= 66 -> 4
    percent <= 83 -> 5
    percent <= 100 -> 6
    else -> 0
}

/** Drives the Bedroom 4 ceiling fan's remote from the fan switch and speed helpers. */
suspend fun HearthApp.bedroom4Fan() {
    val entities = Entities(hearth)
    val fan = entities.inputBoolean.bedroom4Fan
    val speed = entities.inputNumber.bedroom4FanSpeed
    val remote = entities.remote.bedroom4Remote

    suspend fun send(command: String) = remote.sendCommand(JsonPrimitive(command), device = DEVICE)

    speed.stateChanges().subscribe { change ->
        if (fan.state.isOn) send("Fan ${fanSpeed(change.newValue)}")
    }

    fan.stateChanges().subscribe {
        when {
            fan.state.isOn -> send("Fan ${fanSpeed(speed.value)}")
            fan.state.isOff -> send("Power")
        }
    }
}
