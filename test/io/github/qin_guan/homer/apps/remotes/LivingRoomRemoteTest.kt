package io.github.qin_guan.homer.apps.remotes

import io.github.qin_guan.hearth.protocol.HaCommandException
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.noRain
import io.github.qin_guan.homer.services.LivingRoomRemoteCommand
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class LivingRoomRemoteTest {
    @Test
    fun `commands go out four seconds apart and a failure does not end the loop`() {
        lateinit var home: Home
        runHearthTest(
            configure = {
                home = Home(clock, noRain())
                app("living-room-remote") { livingRoomRemote(home) }
            },
        ) {
            var attempts = 0
            ha.onService("remote", "send_command") { if (attempts++ == 0) throw HaCommandException("failed", "no") else null }
            home.livingRoomRemoteCommands.send(LivingRoomRemoteCommand.Dyson)
            home.livingRoomRemoteCommands.send(LivingRoomRemoteCommand.Dyson)
            runCurrent()
            assertEquals(1, serviceCalls("remote", "send_command").size)

            advanceTimeBy(3.seconds)
            assertEquals(1, serviceCalls("remote", "send_command").size)
            advanceTimeBy(1.seconds)
            val calls = serviceCalls("remote", "send_command")
            assertEquals(2, calls.size)
            assertEquals(JsonPrimitive("Power"), calls.last().data["command"])
            assertEquals(JsonPrimitive("Dyson"), calls.last().data["device"])
            assertEquals(listOf("remote.living_room_remote"), calls.last().entityIds)
        }
    }
}
