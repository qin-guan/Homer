package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.test.HearthTestScope
import io.github.qin_guan.hearth.test.runHearthTest
import io.github.qin_guan.hearth.protocol.HaCommandException
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.balcony.rainyDayBlindsPrompt
import io.github.qin_guan.homer.apps.balcony.rainyNightCloseBlinds
import io.github.qin_guan.homer.services.BlindCommand
import io.github.qin_guan.homer.services.WeatherService
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val PHONES = listOf(
    "mobile_app_qins_iphone_18_pro_max",
    "mobile_app_guan_xiuji_s_iphone",
    "mobile_app_qin_bos_iphone_16_pro_max",
)

private fun HearthTestScope.messages(phone: String) =
    serviceCalls("notify", phone).map { it.data.getValue("message").jsonPrimitive.content }

private fun action(actionName: String) = buildJsonObject { put("actionName", actionName) }

private val NOON = Instant.parse("2026-01-01T12:00:00Z")
private val MIDNIGHT = Instant.parse("2026-01-01T23:30:00Z")

class RainyBlindsTest {
    private lateinit var home: Home

    private fun promptTest(start: Instant = NOON, block: suspend HearthTestScope.() -> Unit) = runHearthTest(
        configure = {
            home = Home(clock, WeatherService { 61 })
            app("prompt") { rainyDayBlindsPrompt(home) }
        },
        start = start,
        block = block,
    )

    @Test
    fun `asks every phone during the day and clears stale prompts first`() = promptTest {
        PHONES.forEach { assertEquals(listOf("clear_notification", "快要下雨了！ (Slight rain)"), messages(it)) }
        val prompt = serviceCalls("notify", PHONES[1]).last().data
        assertEquals("主人想关阳台窗帘吗？", prompt.getValue("title").jsonPrimitive.content)
        val actions = prompt.getValue("data").jsonObject.getValue("actions").jsonArray.map { it.jsonObject }
        assertEquals(listOf("现在", "等30分钟", "等60分钟", "不关"), actions.map { it.getValue("title").jsonPrimitive.content })
        assertNull(actions.last()["action"])
    }

    @Test
    fun `a phone that cannot be notified does not stop the others`() = runHearthTest(
        configure = {
            home = Home(clock, WeatherService { 61 })
            app("prompt") { rainyDayBlindsPrompt(home) }
        },
        given = { onService("notify", PHONES[0]) { throw HaCommandException("failed", "phone is off") } },
    ) {
        assertEquals(2, messages(PHONES[1]).size)
        assertEquals(2, messages(PHONES[2]).size)
    }

    @Test
    fun `does not ask at night`() = promptTest(MIDNIGHT) {
        PHONES.forEach { assertEquals(listOf("clear_notification"), messages(it)) }
    }

    private fun HearthTestScope.answer(choice: String): String =
        serviceCalls("notify", PHONES[1]).last().data.getValue("data").jsonObject.getValue("actions").jsonArray
            .first { it.jsonObject.getValue("title").jsonPrimitive.content == choice }
            .jsonObject.getValue("action").jsonPrimitive.content

    @Test
    fun `now closes the blinds straight away and says when`() = promptTest {
        ha.fireEvent("mobile_app_notification_action", action(answer("现在")))
        runCurrent()
        assertEquals(BlindCommand.GoTo(listOf(0, 1, 2), 3.0), home.blindCommands.tryReceive().getOrNull())
        assertEquals("我将在 12:00 关阳台窗帘", messages(PHONES[2]).last())
    }

    @Test
    fun `a delayed answer closes the blinds later`() = promptTest {
        ha.fireEvent("mobile_app_notification_action", action(answer("等30分钟")))
        advanceTimeBy(29.minutes)
        assertNull(home.blindCommands.tryReceive().getOrNull())
        assertEquals("我将在 12:30 关阳台窗帘", messages(PHONES[0]).last())
        advanceTimeBy(1.minutes)
        assertNotNull(home.blindCommands.tryReceive().getOrNull())
    }

    @Test
    fun `other events and actions that do not parse are ignored`() = promptTest {
        val before = serviceCalls("notify", PHONES[0]).size
        ha.fireEvent("mobile_app_notification_action", action("reply"))
        ha.fireEvent("mobile_app_notification_action", action("{not json"))
        ha.fireEvent("mobile_app_notification_action", action("""{"action":"close_blinds","time":"Never"}"""))
        ha.fireEvent("mobile_app_notification_action", action("""{"action":"other","time":"Now"}"""))
        ha.fireEvent("something_else", JsonObject(emptyMap()))
        advanceTimeBy(61.minutes)
        assertNull(home.blindCommands.tryReceive().getOrNull())
        assertEquals(before, serviceCalls("notify", PHONES[0]).size)
    }

    @Test
    fun `rain overnight closes the blinds without asking`() {
        for ((start, closes) in listOf(MIDNIGHT to true, NOON to false)) {
            runHearthTest(
                configure = {
                    home = Home(clock, WeatherService { 61 })
                    app("night") { rainyNightCloseBlinds(home) }
                },
                start = start,
            ) {
                runCurrent()
                assertEquals(closes, home.blindCommands.tryReceive().getOrNull() != null)
            }
        }
    }
}
