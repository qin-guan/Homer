package io.github.qin_guan.homer.dashboard.web

import io.github.qin_guan.homer.dashboard.ApplianceKind
import io.github.qin_guan.homer.dashboard.ApplianceStatus
import io.github.qin_guan.homer.dashboard.BathroomInfo
import io.github.qin_guan.homer.dashboard.CardKind
import io.github.qin_guan.homer.dashboard.CardSize
import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DeviceInfo
import io.github.qin_guan.homer.dashboard.EnergyInfo
import io.github.qin_guan.homer.dashboard.Format
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.SmartCard
import io.github.qin_guan.homer.dashboard.WaterHeaterInfo
import io.github.qin_guan.homer.dashboard.minus
import io.github.qin_guan.homer.dashboard.since
import io.github.qin_guan.homer.services.BathroomState
import kotlinx.html.DIV
import kotlinx.html.FlowContent
import kotlinx.html.article
import kotlinx.html.br
import kotlinx.html.div
import kotlinx.html.footer
import kotlinx.html.header
import kotlinx.html.i
import kotlinx.html.id
import kotlinx.html.small
import kotlinx.html.span
import kotlinx.html.unsafe
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.time.Duration.Companion.hours

internal fun FlowContent.card(card: SmartCard, home: HomeSnapshot, now: LocalDateTime) {
    val scope = CardScope(card, home, now)
    with(scope) {
        when (card.kind) {
            CardKind.Rain -> rain()
            CardKind.Bus -> bus()
            CardKind.Bathroom -> bathroom()
            CardKind.WaterHeater -> waterHeater()
            CardKind.Laundry -> appliance(ApplianceKind.WashingMachine)
            CardKind.Dishwasher -> appliance(ApplianceKind.Dishwasher)
            CardKind.LeftOn -> leftOn()
            CardKind.Climate -> climate()
            CardKind.ClimateSuggestion -> climateSuggestion()
            CardKind.FrontDoor -> frontDoor()
            CardKind.Energy -> energy()
            CardKind.Bedtime -> bedtime()
            CardKind.NowPlaying -> nowPlaying()
            CardKind.Maintenance -> maintenance()
            CardKind.Dehumidifier -> dehumidifier()
            CardKind.Arrival -> arrival()
            CardKind.Forecast -> forecast()
        }
    }
}

private class CardScope(val card: SmartCard, val home: HomeSnapshot, val now: LocalDateTime) {
    val small = card.size == CardSize.Small
    val large = card.size == CardSize.Large
    val dismiss = DashboardAction.Dismiss(card.key)

    /** The devices the card is about, in the order it lists them. */
    val devices: List<DeviceInfo> = card.subjects.mapNotNull { id -> home.devices.find { it.entityId == id } }

    fun roomName(id: String): String = home.room(id)?.name ?: when (id) {
        "bedroom2" -> "卧室二"
        "bedroom3" -> "卧室三"
        else -> id
    }
}

/**
 * The shell every card shares: symbol, title, optional dismiss button, body and why it's showing.
 *
 * @param centered Centre the body when large: for status cards that are a glyph and a line or two.
 */
context(scope: CardScope)
private fun FlowContent.widget(
    title: String,
    icon: String,
    accent: String,
    meta: String? = null,
    showReason: Boolean = true,
    centered: Boolean = false,
    opens: Sheet? = null,
    body: DIV.() -> Unit,
) {
    val card = scope.card
    article("widget ${Format.sizeClass(card.size)} ${if (opens != null) "is-tappable pressable" else ""}") {
        id = "card-${card.key}"
        css("--accent" to "var(--$accent)")
        opens?.let { opens(it) }
        header("widget__head") {
            span("widget__icon") { icon(icon) }
            span("widget__title") { +title }
            meta?.let { span("widget__meta num") { +it } }
            if (card.dismissFor != null) {
                actionButton("widget__close", scope.dismiss, "fa-xmark", label = "")
            }
        }
        div("widget__body ${if (centered && scope.large) "is-centered" else ""}") { body() }
        if (showReason && card.reason != null && !scope.small) {
            footer("widget__reason") {
                icon("fa-wand-magic-sparkles")
                +card.reason
            }
        }
    }
}

context(scope: CardScope)
private fun FlowContent.rain() {
    val weather = scope.home.weather ?: return
    val hours = weather.hours.filter { it.time > scope.home.now - 1.hours }.take(if (scope.large) 8 else 6)
    widget(
        title = if (weather.isRaining) "正在下雨" else "快下雨了",
        icon = "fa-cloud-rain",
        accent = "blue",
        meta = "降雨 ${weather.rainChanceWithin(scope.home.now, 2.hours)}%",
        showReason = scope.large,
    ) {
        if (hours.isNotEmpty()) {
            div("pbars") {
                attributes["role"] = "img"
                attributes["aria-label"] = "未来几小时的降雨概率"
                for (hour in hours) {
                    val chance = hour.precipitationProbability ?: 0
                    div("pbar") {
                        if (scope.large) span("pbar__value num") { +"$chance%" }
                        span("pbar__fill ${if (chance < 50) "low" else ""}") { css("--v" to "${maxOf(chance, 4)}") }
                        span("pbar__label num") { +scope.hourLabel(hour.time) }
                    }
                }
            }
        }
        if (scope.home.blinds.anyOpen) {
            div("actions") {
                span("sub grow") { +"阳台窗帘还开着" }
                actionButton("gbtn primary", closeBlinds, "fa-angles-down", "关窗帘")
            }
        } else {
            div("sub") {
                i("fa-solid fa-circle-check") { css("color" to "var(--green)") }
                +" 阳台窗帘已关好"
            }
        }
    }
}

private fun CardScope.hourLabel(time: LocalDateTime) = if (time <= home.now) "现在" else "${time.hour}时"

context(scope: CardScope)
private fun FlowContent.bus() = widget("巴士", "fa-bus", "green") {
    for (bus in scope.home.buses.filter { it.arrivals.isNotEmpty() }) {
        val next = bus.arrivals.first()
        val minutes = Format.minutesUntil(next.at, scope.now)
        val later = bus.arrivals.drop(1).take(2).joinToString(" · ") {
            "${Format.minutesUntil(it.at, scope.now) ?: 0}"
        }
        fun FlowContent.next() = span("bus-next num") {
            if (minutes == null) {
                +"到站"
            } else {
                +"$minutes"
                small { +(if (scope.small) "分" else "分钟") }
            }
        }
        div("bus-row") {
            span("bus-badge") { +bus.service }
            if (scope.large) {
                div("bus-stack") {
                    next()
                    if (later.isNotEmpty()) span("bus-meta num") { +"之后 $later 分钟" }
                }
                when (next.load) {
                    "SEA" -> span("chip crowd SEA") { +"有座位" }
                    "SDA" -> span("chip crowd SDA") { +"有站位" }
                    "LSD" -> span("chip crowd LSD") { +"很拥挤" }
                }
            } else {
                next()
                if (!scope.small && later.isNotEmpty()) span("bus-later num") { +"$later 分" }
            }
        }
    }
}

context(scope: CardScope)
private fun FlowContent.bathroom() {
    val bathrooms = scope.home.bathrooms
    fun FlowContent.chip(bathroom: BathroomInfo) = when (bathroom.state) {
        BathroomState.Showering -> span("chip shower") { +"洗澡中" }
        BathroomState.Occupied -> span("chip busy") { +"有人" }
        BathroomState.Unoccupied -> span("chip free") { +"空闲" }
    }

    val showering = bathrooms.any { it.state == BathroomState.Showering }
    widget(if (showering) "有人在洗澡" else "浴室", "fa-shower", "teal") {
        if (scope.small) {
            for (bathroom in bathrooms) {
                div("hrow") {
                    span("grow sub ellipsis") { +bathroom.name }
                    chip(bathroom)
                }
            }
        } else {
            div("list") {
                for (bathroom in bathrooms) {
                    val since = bathroom.since?.takeIf { bathroom.state != BathroomState.Unoccupied }
                    listRow(
                        if (bathroom.state == BathroomState.Showering) "fa-shower" else "fa-toilet",
                        bathroom.name,
                        since?.let { "已 ${Format.duration(scope.now since it)}" },
                    ) { chip(bathroom) }
                }
            }
        }
    }
}

/** What the heater is up to, or whether there is enough hot water. */
internal val WaterHeaterInfo.status: String
    get() = when {
        on -> "加热中"
        inventoryFraction >= .55 -> "热水充足"
        inventoryFraction >= .25 -> "热水偏少"
        else -> "热水不足"
    }

context(scope: CardScope)
private fun FlowContent.waterHeater() {
    val heater = scope.home.waterHeater
    val turnOffAt = heater.turnOffAt.takeIf { heater.on }
    widget("热水器", "fa-fire-flame-curved", "orange", heater.status.takeUnless { scope.small }, opens = Sheet.WaterHeater) {
        val layout = if (scope.small) {
            "is-small"
        } else if (scope.large) {
            "is-large"
        } else {
            ""
        }
        div("hrow heater-row $layout") {
            heaterGauge(
                heater,
                if (scope.large) {
                    176
                } else if (scope.small) {
                    92
                } else {
                    100
                },
                "分钟",
            )
            if (!scope.small) {
                div("grow") {
                    if (turnOffAt != null) {
                        countdown("big num", turnOffAt)
                        div("sub") { +"后自动关闭" }
                    } else {
                        div("headline") { +heater.status }
                        div("sub") { +"水箱约有 ${Format.whole(heater.inventoryMinutes)} 分钟热水" }
                        if (scope.large && heater.budgetLeftMinutes != null) {
                            div("sub muted") { +"今天还能加热 ${Format.whole(heater.budgetLeftMinutes)} 分钟" }
                        }
                    }
                }
            }
        }
        when {
            scope.small -> if (turnOffAt != null) {
                countdown("sub num is-center", turnOffAt)
            } else {
                div("sub is-center") { +heater.status }
            }

            heater.on -> if (scope.large) {
                div("actions") {
                    actionButton("gbtn destructive wide", DashboardAction.StopWaterHeater, "fa-stop", "停止加热")
                }
            }

            scope.large -> div("actions") {
                // Three side by side only fit without the symbol.
                for (minutes in listOf(5, 10, 15)) {
                    actionButton("gbtn wide", DashboardAction.HeatWater(minutes), label = "$minutes 分钟")
                }
            }

            heater.inventoryMinutes < 8 -> div("actions") {
                actionButton("gbtn primary wide", DashboardAction.HeatWater(10), "fa-fire-flame-curved", "10 分钟")
            }
        }
    }
}

/** How much hot water is left, as a circle: cyan while idle, orange while heating. */
internal fun FlowContent.heaterGauge(heater: WaterHeaterInfo, size: Int, unit: String) = div("ring ${if (heater.on) "" else "cool"}") {
    css("--size" to "${size}px")
    val circumference = 2 * PI * 42
    val offset = circumference * (1 - heater.inventoryFraction)
    unsafe {
        raw(
            """<svg viewBox="0 0 100 100" aria-hidden="true">""" +
                """<circle class="ring__track" cx="50" cy="50" r="42" stroke-width="10"/>""" +
                """<circle class="ring__value" cx="50" cy="50" r="42" stroke-width="10" """ +
                """stroke-dasharray="${Format.css(circumference)}" stroke-dashoffset="${Format.css(offset)}"/></svg>""",
        )
    }
    div("ring__center") {
        span("ring__value-text num") { +Format.whole(heater.inventoryMinutes) }
        span("ring__unit") { +unit }
    }
}

context(scope: CardScope)
private fun FlowContent.appliance(kind: ApplianceKind) {
    val appliance = scope.home.appliances.find { it.kind == kind } ?: return
    val washer = kind == ApplianceKind.WashingMachine
    val icon = if (washer) "fa-shirt" else "fa-utensils"
    val finishedAt = appliance.finishedAt.takeIf { appliance.status == ApplianceStatus.Finished }
    widget(appliance.name, icon, "indigo", showReason = false, centered = finishedAt != null) {
        if (finishedAt == null) {
            val running = appliance.startedAt?.let { (scope.now since it).inWholeMinutes.coerceAtLeast(0) } ?: 0
            div("big num") {
                +"$running"
                small { +"分钟" }
            }
            div("sub") {
                +"运行中"
                if (!scope.small && appliance.watts != null) +" · ${Format.power(appliance.watts)}"
            }
            return@widget
        }

        if (scope.large) glyph(icon)
        div("headline") { +(if (washer) "衣服洗好了" else "碗洗好了") }
        div("sub") {
            +Format.ago(finishedAt, scope.now)
            if (!scope.small && appliance.startedAt != null) {
                +" · 洗了 ${Format.duration(finishedAt since appliance.startedAt)}"
            }
        }
        if (!scope.small) {
            div("actions") {
                if (washer) {
                    val on = scope.home.laundryMode
                    actionButton(
                        "gbtn wide ${if (on) "selected" else ""}",
                        DashboardAction.SetLaundryMode(!on),
                        "fa-wind",
                        if (on) "晾衣模式已开" else "开晾衣模式",
                    )
                }
                actionButton("gbtn ${if (washer) "" else "wide"}", scope.dismiss, label = "知道了")
            }
        }
    }
}

context(scope: CardScope)
private fun FlowContent.leftOn() {
    val devices = scope.devices
    val title = if (scope.home.nobodyHome) "家里没人" else "开着没人用"
    widget(title, "fa-power-off", "orange", "${devices.size} 个", showReason = scope.large) {
        val shown = devices.take(5)
        if (scope.large) {
            div("list") {
                for (device in shown) {
                    val duration = device.onSince?.let { " · 开了 ${Format.duration(scope.now since it)}" }.orEmpty()
                    listRow(Format.deviceIcon(device.kind), device.name, scope.roomName(device.roomId) + duration, on = true) {
                        turnOffButton(device)
                    }
                }
            }
        } else {
            div("headline") { +"${devices.size} 个设备还开着" }
            div("sub ellipsis") { +devices.joinToString("、") { it.name } }
        }
        div("actions") {
            if (scope.large && devices.size > shown.size) span("sub grow") { +"还有 ${devices.size - shown.size} 个" }
            actionButton("gbtn primary wide", turnOff(devices), "fa-power-off", "全部关闭")
        }
    }
}

context(scope: CardScope)
private fun FlowContent.climate() {
    val running = scope.devices
    widget("空调", "fa-snowflake", "cyan", "${running.size} 台运行中".takeUnless { scope.small }) {
        if (scope.small) {
            div("big num") {
                +"${running.size}"
                small { +"台" }
            }
            div("sub") { +"正在运行" }
            return@widget
        }
        val shown = running.take(if (scope.large) 5 else 2)
        div("list") {
            for (aircon in shown) {
                listRow("fa-snowflake", aircon.name, airconState(aircon), on = true) { turnOffButton(aircon) }
            }
        }
        if (running.size > shown.size) div("sub muted") { +"还有 ${running.size - shown.size} 台" }
    }
}

internal fun airconState(aircon: DeviceInfo): String {
    if (!aircon.on) return "已关"
    val room = aircon.temperature?.let { " · 室内 ${Format.temperature(it)}" }.orEmpty()
    val target = aircon.targetTemperature?.let { " → ${Format.temperature(it)}" }.orEmpty()
    return Format.airconMode(aircon.mode) + room + target
}

context(scope: CardScope)
private fun FlowContent.climateSuggestion() = widget("客厅有点热", "fa-temperature-high", "orange", showReason = false) {
    div("hrow") {
        div("big num") { +Format.temperature(scope.home.indoor.temperature) }
        div("sub") {
            +"现在客厅有人"
            scope.home.indoor.humidity?.let {
                br
                +"湿度 ${Format.whole(it)}%"
            }
        }
    }
    div("actions") {
        scope.devices.firstOrNull()?.let {
            actionButton("gbtn primary wide", DashboardAction.TurnOnAircon(it.entityId), "fa-snowflake", "开${it.name}")
        }
        actionButton("gbtn", scope.dismiss, label = "不用")
    }
}

context(scope: CardScope)
private fun FlowContent.frontDoor() {
    val door = scope.home.frontDoor
    val icon = if (door.open) "fa-door-open" else "fa-door-closed"
    widget("前门", icon, if (door.open) "red" else "pink", centered = true) {
        if (scope.large) glyph(icon)
        div("headline") { +(if (door.open) "门开着" else "刚开过") }
        door.lastChanged?.let {
            div("sub") {
                +(if (door.open) "已经 ${Format.duration(scope.now since it)}" else "${Format.ago(it, scope.now)}关上了")
            }
        }
    }
}

context(scope: CardScope)
private fun FlowContent.energy() = widget("用电", "fa-bolt", "yellow", opens = Sheet.Energy) {
    val energy = scope.home.energy
    totalPower(energy)
    if (scope.small || energy.parts.isEmpty()) {
        if (scope.small) div("sub") { +"实时用电" }
        return@widget
    }
    energyMeter(energy)
    if (scope.large) {
        div("list") {
            for (part in energy.parts) {
                div("list__row is-compact") {
                    span("status-dot") { css("color" to Format.energyColor(part.name)) }
                    span("list__title grow") { +part.name }
                    span("sub num") { +Format.power(part.watts) }
                }
            }
        }
    } else {
        div("meter-legend") {
            for (part in energy.parts.take(4)) {
                span {
                    css("--c" to Format.energyColor(part.name))
                    +part.name
                }
            }
        }
    }
}

internal fun FlowContent.totalPower(energy: EnergyInfo) = div("big num") {
    val (value, unit) = Format.power(energy.totalWatts).split(' ')
    +value
    small { +unit }
}

/** What each part draws, as one bar. */
internal fun FlowContent.energyMeter(energy: EnergyInfo) = div("meter") {
    attributes["role"] = "img"
    attributes["aria-label"] = "用电构成"
    for (part in energy.parts) {
        span {
            css("width" to cssShare(part.watts, energy), "--c" to Format.energyColor(part.name))
        }
    }
}

internal fun cssShare(watts: Double, energy: EnergyInfo): String = "${Format.css(watts / energy.totalWatts.coerceAtLeast(1.0) * 100)}%"

context(scope: CardScope)
private fun FlowContent.bedtime() {
    val devices = scope.devices
    widget("准备睡觉了？", "fa-moon", "indigo", showReason = scope.large) {
        div("sub") { +"将关闭" }
        if (scope.large) {
            div("list") {
                for (device in devices.take(5)) {
                    listRow(Format.deviceIcon(device.kind), device.name, scope.roomName(device.roomId), on = true)
                }
            }
        } else {
            div("hrow is-wrapping") {
                for (device in devices.take(3)) {
                    span("chip") {
                        icon(Format.deviceIcon(device.kind))
                        +device.name
                    }
                }
                if (devices.size > 3) span("chip") { +"+${devices.size - 3}" }
            }
        }
        div("actions") {
            actionButton("gbtn primary wide", turnOff(devices), "fa-moon", "一键关闭")
            actionButton("gbtn", scope.dismiss, label = "稍后")
        }
    }
}

context(scope: CardScope)
private fun FlowContent.nowPlaying() {
    val media = scope.home.media ?: return
    widget(media.app ?: "正在播放", "fa-music", "pink") {
        div("hrow media ${if (scope.large) "is-large" else ""}") {
            div("artwork") { icon("fa-music") }
            div("grow") {
                div("headline ellipsis") { +media.title.orEmpty() }
                media.artist?.let { div("sub ellipsis") { +it } }
            }
        }
        div("actions is-middle") {
            actionButton(
                "rbtn primary",
                DashboardAction.MediaPlayPause,
                if (media.isPlaying) "fa-pause" else "fa-play",
                label = "",
            )
            actionButton("rbtn", DashboardAction.MediaNext, "fa-forward", label = "")
        }
    }
}

context(scope: CardScope)
private fun FlowContent.maintenance() = widget("需要换电池", "fa-battery-quarter", "gray") {
    val batteries = scope.home.lowBatteries
    if (scope.small) {
        div("big num") {
            +"${batteries.size}"
            small { +"个" }
        }
        div("sub ellipsis") { +(batteries.first().name + if (batteries.size > 1) " 等" else "") }
    } else {
        div("list") {
            for (battery in batteries.take(if (scope.large) 6 else 2)) {
                div("hrow") {
                    span("grow sub ellipsis") { +battery.name }
                    span("chip warn num") { +"${Format.whole(battery.percent)}%" }
                }
            }
        }
    }
}

context(scope: CardScope)
private fun FlowContent.dehumidifier() = widget("除湿机", "fa-droplet", "cyan", centered = true) {
    if (scope.large) glyph("fa-droplet")
    div("headline") { +"水箱满了" }
    div("sub") {
        +"倒水后重新开机"
        scope.home.dehumidifierTankFullAt?.takeUnless { scope.small }?.let { +" · ${Format.ago(it, scope.now)}" }
    }
}

context(scope: CardScope)
private fun FlowContent.arrival() = widget("欢迎回家", "fa-house-chimney", "green", centered = true) {
    val arrivals = scope.card.subjects.mapNotNull { id -> scope.home.people.find { it.id == id } }
    div("hrow") { faces(arrivals) }
    div("headline ellipsis") { +arrivals.joinToString("、") { it.name } }
    arrivals.firstOrNull()?.since?.let { div("sub") { +"${Format.ago(it, scope.now)}到家" } }
}

context(scope: CardScope)
private fun FlowContent.forecast() {
    val weather = scope.home.weather ?: return
    val hours = weather.hours.filter { it.time > scope.home.now - 1.hours }.take(6)
    val temperatures = hours.mapNotNull { it.temperature }
    val range = temperatures.minOrNull()?.let { "${Format.whole(it)}° – ${Format.whole(temperatures.max())}°" }
    widget("接下来几小时", "fa-cloud-sun", "blue", range) {
        div("fhours") {
            for (hour in hours) {
                div("fhour") {
                    span("fhour__time num") { +scope.hourLabel(hour.time) }
                    weatherIcon(hour.code ?: weather.code, isDay = hour.time.hour in 7..18)
                    span("fhour__temp num") { +"${Format.whole(hour.temperature)}°" }
                    if (scope.large) span("fhour__rain num") { +"${hour.precipitationProbability ?: 0}%" }
                }
            }
        }
        if (scope.large) {
            div("hero__facts is-centered") {
                weather.feelsLike?.let {
                    span("fact") {
                        icon("fa-temperature-half")
                        +"体感 ${Format.whole(it)}°"
                    }
                }
                weather.humidity?.let {
                    span("fact") {
                        icon("fa-droplet")
                        +"湿度 ${Format.whole(it)}%"
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- pieces of cards

private val closeBlinds = DashboardAction.MoveBlinds(listOf(0, 1, 2), 3.0)

private fun turnOff(devices: List<DeviceInfo>) = DashboardAction.TurnOff(devices.map { it.entityId })

internal fun FlowContent.turnOffButton(device: DeviceInfo) = actionButton("mini", turnOff(listOf(device)), label = "关")

private fun FlowContent.glyph(icon: String) = i("glyph fa-solid $icon") {}

private fun FlowContent.listRow(
    icon: String,
    title: String,
    sub: String?,
    on: Boolean = false,
    trailing: DIV.() -> Unit = {},
) = div("list__row") {
    span("list__icon ${if (on) "on" else ""}") { icon(icon) }
    span("list__text") {
        span("list__title") { +title }
        sub?.let { span("list__sub") { +it } }
    }
    trailing()
}
