package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.homer.apps.notify.frontDoor
import io.github.qin_guan.homer.apps.notify.offline
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

private const val NOTIFY = "mobile_app_qins_iphone_18_pro_max"

private fun HearthTestScope.messages() = serviceCalls("notify", NOTIFY).map { it.data.getValue("message").jsonPrimitive.content }

private fun entity(id: String, device: String?) = """{"entity_id":"$id","id":"r-$id","device_id":${device?.let { "\"$it\"" }}}"""

class NotifyTest {
    @Test
    fun `front door reports opening and closing`() = runHearthTest(
        configure = { app("front-door") { frontDoor() } },
        given = { setState("binary_sensor.front_door_contact", "off") },
    ) {
        ha.setState("binary_sensor.front_door_contact", "on")
        runCurrent()
        ha.setState("binary_sensor.front_door_contact", "off")
        runCurrent()
        assertEquals(listOf("Front door was opened", "Front door was closed"), messages())
    }

    private fun offlineTest(block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = { app("offline") { offline() } },
        given = {
            registries["device"] = Json.parseToJsonElement(
                """[{"id":"hub","name":"Hub"},{"id":"printer","name":"Printer"}]""",
            ) as JsonArray
            registries["entity"] = Json.parseToJsonElement(
                listOf(
                    entity("sensor.hub_temp", "hub"),
                    entity("switch.hub_relay", "hub"),
                    entity("sensor.brother_dcp_ink", "printer"),
                    entity("sensor.loose", null),
                ).joinToString(prefix = "[", postfix = "]"),
            ) as JsonArray
            setState("sensor.hub_temp", "21")
            setState("switch.hub_relay", "on")
            setState("sensor.brother_dcp_ink", "50")
            setState("sensor.loose", "1")
        },
        block = block,
    )

    @Test
    fun `reports a device once all its entities stayed offline for a minute`() = offlineTest {
        assertEquals(listOf("Registered 1 devices for offline detection."), messages())

        ha.setState("sensor.hub_temp", "unavailable")
        advanceTimeBy(120.seconds)
        assertEquals(1, messages().size, "the relay is still online")

        ha.setState("switch.hub_relay", "unknown")
        advanceTimeBy(59.seconds)
        assertEquals(1, messages().size)
        advanceTimeBy(1.seconds)
        assertEquals("Device Hub is offline", messages().last())

        // Reported once, and again only after it was back.
        ha.setState("sensor.hub_temp", "unknown")
        advanceTimeBy(120.seconds)
        assertEquals(2, messages().size)

        ha.setState("sensor.hub_temp", "22")
        runCurrent()
        assertEquals("Device Hub is back online", messages().last())
    }

    @Test
    fun `a device that recovers within the minute is not reported`() = offlineTest {
        ha.setState("sensor.hub_temp", "unavailable")
        ha.setState("switch.hub_relay", "unavailable")
        advanceTimeBy(30.seconds)
        ha.setState("switch.hub_relay", "on")
        advanceTimeBy(120.seconds)
        assertEquals(1, messages().size)
    }

    @Test
    fun `a device that went offline unreported does not announce coming back, and printers are ignored`() = offlineTest {
        ha.setState("sensor.brother_dcp_ink", "unavailable")
        advanceTimeBy(120.seconds)
        ha.setState("sensor.brother_dcp_ink", "50")
        runCurrent()
        assertEquals(1, messages().size)
    }
}
