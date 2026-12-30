package io.github.qin_guan.homer.apps.remotes

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.LivingRoomRemoteCommand
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.seconds

/** Sends the queued commands to the living room remote, a few seconds apart so that it can keep up. */
suspend fun HearthApp.livingRoomRemote(home: Home) {
    val remote = Entities(hearth).remote.livingRoomRemote

    home.livingRoomRemoteCommands.receiveAsFlow().subscribe { command ->
        try {
            when (command) {
                LivingRoomRemoteCommand.Dyson -> remote.sendCommand(JsonPrimitive("Power"), device = "Dyson")
            }
        } finally {
            delay(4.seconds)
        }
    }
}
