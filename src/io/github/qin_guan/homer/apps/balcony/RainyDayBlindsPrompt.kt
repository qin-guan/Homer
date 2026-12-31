package io.github.qin_guan.homer.apps.balcony

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.NotifyServices
import io.github.qin_guan.homer.isBetween
import io.github.qin_guan.homer.notifyQin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.balcony.RainyDayBlindsPrompt")

private const val CLOSE_BLINDS = "close_blinds"

@Serializable
private enum class CloseAfter(val delay: Duration) {
    Now(Duration.ZERO),
    ThirtyMinutes(30.minutes),
    SixtyMinutes(60.minutes),
}

/** What a button of the prompt sends back, as JSON in the `actionName` of the notification action event. */
@Serializable
private data class ActionData(val action: String, val time: CloseAfter)

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Asks everyone whether to close the balcony blinds when rain is forecast during the day, then closes them now or
 * later depending on the answer.
 */
suspend fun HearthApp.rainyDayBlindsPrompt(home: Home) {
    val tag = buildJsonObject { put("tag", CLOSE_BLINDS) }

    notifyEveryone("clear_notification", data = tag)

    home.weather.rain()
        .filter { home.localTime(hearth.timeZone).isBetween(LocalTime.of(9, 0), LocalTime.of(21, 0)) }
        .subscribe { forecast ->
            val prompt = buildJsonObject {
                put("tag", CLOSE_BLINDS)
                put(
                    "actions",
                    buildJsonArray {
                        add(button("现在", ActionData(CLOSE_BLINDS, CloseAfter.Now)))
                        add(button("等30分钟", ActionData(CLOSE_BLINDS, CloseAfter.ThirtyMinutes)))
                        add(button("等60分钟", ActionData(CLOSE_BLINDS, CloseAfter.SixtyMinutes)))
                        add(buildJsonObject { put("title", "不关") })
                    },
                )
            }
            notifyEveryone("快要下雨了！ ($forecast)", "主人想关阳台窗帘吗？", prompt)
        }

    events()
        .mapNotNull { (it.data["actionName"] as? JsonPrimitive)?.contentOrNull }
        .mapNotNull(::parseAction)
        .filter { it.action == CLOSE_BLINDS }
        .subscribe { answer ->
            schedule.runIn(answer.time.delay) { home.closeAllBlinds() }
            notifyEveryone("clear_notification", data = tag)
            val at = home.localTime(hearth.timeZone).plus(answer.time.delay.toJavaDuration())
            notifyEveryone("我将在 ${CLOCK.format(at)} 关阳台窗帘")
        }
}

private fun button(title: String, action: ActionData): JsonElement = buildJsonObject {
    put("title", title)
    put("action", Json.encodeToString(action))
}

/** Other actions, and anything not written by this app, are not for us. */
private fun parseAction(actionName: String): ActionData? = if (!actionName.startsWith('{')) {
    null
} else {
    try {
        Json.decodeFromString<ActionData>(actionName)
    } catch (_: SerializationException) {
        null
    }
}

/** Every phone gets the message, whether or not another one failed. */
private suspend fun HearthApp.notifyEveryone(message: String, title: String? = null, data: JsonElement? = null) {
    val notify = NotifyServices(hearth)
    val phones = mapOf<String, suspend () -> Unit>(
        "Qin's phone" to { notifyQin(message, title, data) },
        "Guan Xiuji's iPhone" to { notify.mobileAppGuanXiujiSIphone(message, title, data = data) },
        "Qin Bo's iPhone" to { notify.mobileAppQinBosIphone16ProMax(message, title, data = data) },
    )
    for ((name, send) in phones) {
        try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Could not notify {}", name, e)
        }
    }
}
