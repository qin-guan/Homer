package io.github.qin_guan.homer.dashboard.web

import io.github.qin_guan.homer.dashboard.BlindsInfo
import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DashboardActions
import io.github.qin_guan.homer.dashboard.DeviceInfo
import io.github.qin_guan.homer.dashboard.DeviceKind
import io.github.qin_guan.homer.dashboard.EnergyPart
import io.github.qin_guan.homer.dashboard.Format
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.toLocal
import kotlinx.html.ButtonType
import kotlinx.html.DIV
import kotlinx.html.FlowContent
import kotlinx.html.SPAN
import kotlinx.html.b
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.header
import kotlinx.html.id
import kotlinx.html.section
import kotlinx.html.small
import kotlinx.html.span

/** Hidden until the browser opens it, and closed by a tap next to it. */
private fun FlowContent.sheet(
    sheet: Sheet, title: String, subtitle: String, accent: String, icon: SPAN.() -> Unit, body: DIV.() -> Unit,
) = div("sheet-backdrop") {
    id = "sheet-${sheet.id}"
    attributes["data-close"] = ""
    section("sheet material") {
        css("--accent" to "var(--$accent)")
        attributes["role"] = "dialog"
        attributes["aria-label"] = title
        header("sheet__head") {
            span("widget__icon") { icon() }
            div("sheet__title") {
                +title
                small { +subtitle }
            }
            button(classes = "sheet__close pressable", type = ButtonType.button) {
                attributes["data-close"] = ""
                attributes["aria-label"] = "关闭"
                icon("fa-xmark")
            }
        }
        div("sheet__body") { body() }
    }
}

/** Three blinds side by side: drag each window down to lower its blind. */
internal fun FlowContent.blindsSheet(blinds: BlindsInfo) =
    sheet(Sheet.Blinds, "阳台窗帘", "上下拖动每一片窗帘", "blue", { blindsIcon() }) {
        div("blinds") {
            blinds.positions.take(3).forEachIndexed { index, position ->
                val value = position / BlindsInfo.CLOSED
                div("blind") {
                    attributes["data-blind"] = "$index"
                    attributes["data-value"] = Format.css(value)
                    css("--value" to Format.css(value))
                    div("blind__label") {
                        +"${index + 1}"
                        small { +Format.blindsState(value) }
                    }
                    // The browser marks where the blind was sent, and moves it along with a finger.
                    div("blind__track") {
                        div("blind__ghost") {}
                        div("blind__fabric") {}
                        div("blind__target") {}
                    }
                }
            }
        }
        div("sheet__side") {
            actionButton("gbtn", DashboardAction.MoveBlinds(listOf(0, 1, 2), 0.0), "fa-angles-up", "全部打开")
            actionButton("gbtn", DashboardAction.MoveBlinds(listOf(0, 1, 2), 3.0), "fa-angles-down", "全部关闭")
            actionButton("gbtn", DashboardAction.StopBlinds, "fa-stop", "停止")
            actionButton("gbtn is-minor", DashboardAction.CalibrateBlinds, "fa-ruler-vertical", "校准位置")
        }
    }

/** The water heater up close: how much hot water is left, and buttons to heat for a set time. */
internal fun FlowContent.waterHeaterSheet(home: HomeSnapshot) {
    val heater = home.waterHeater
    val budget = heater.budgetLeftMinutes
    val turnOffAt = heater.turnOffAt.takeIf { heater.on }
    sheet(Sheet.WaterHeater, "热水器", heater.status, "orange", { icon("fa-fire-flame-curved") }) {
        div("heater") {
            heaterGauge(heater, 200, "分钟热水")
            div("headline") {
                if (turnOffAt == null) {
                    +heater.status
                } else {
                    +"还要加热 "
                    span("num") {
                        attributes["data-countdown"] = turnOffAt.toString()
                        +"--:--"
                    }
                }
            }
            div("sub muted") { +"水箱估算库存，满箱约 ${Format.whole(heater.capacityMinutes)} 分钟" }
        }
        div("sheet__side is-wide") {
            div("sub") { +"加热多久" }
            div("durations") {
                for (minutes in listOf(5, 10, 15, 20, DashboardActions.MAX_HEAT_MINUTES)) {
                    button(classes = "gbtn pressable", type = ButtonType.button) {
                        disabled = budget != null && budget < 1
                        action(DashboardAction.HeatWater(minutes))
                        +"$minutes"
                        small { +"分钟" }
                    }
                }
                if (heater.on) {
                    button(classes = "gbtn destructive pressable", type = ButtonType.button) {
                        action(DashboardAction.StopWaterHeater)
                        +"停止"
                        small { +"加热" }
                    }
                }
            }
            div("facts") {
                budget?.let { fact("今天还能加热", "${Format.whole(it)} 分钟") }
                heater.lastOnAt?.let { fact("上次开启", TIME_OF_DAY.format(it.toLocal(home.zone))) }
            }
        }
    }
}

private fun FlowContent.fact(name: String, value: String) = div {
    span { +name }
    b("num") { +value }
}

private class EnergyRow(val part: String, val name: String, val watts: Double, val aircon: DeviceInfo?)

/**
 * Where the power goes: the meter by part, then every device drawing power, highest first. Every aircon is listed,
 * running or not, with a button to turn off the ones that are on.
 */
internal fun FlowContent.energySheet(home: HomeSnapshot) {
    val energy = home.energy
    val aircons = home.devices.filter { it.kind == DeviceKind.Aircon }
    val running = aircons.count { it.on }

    val drawing = energy.parts
        .flatMap { part ->
            part.devices.map { device ->
                EnergyRow(part.name, device.name, device.watts, aircons.find { it.entityId == device.entityId })
            }
        }
        .sortedByDescending { it.watts }
    // Running aircons whose estimate hasn't caught up come before the ones that are off.
    val idle = aircons.filter { aircon -> drawing.none { it.aircon == aircon } }.sortedByDescending { it.on }
        .map { EnergyRow(EnergyPart.AIRCONS, it.name, 0.0, it) }

    val subtitle = if (running > 0) "$running 台空调运行中" else "空调都关着"
    sheet(Sheet.Energy, "用电", subtitle, "yellow", { icon("fa-bolt") }) {
        div("energy-summary") {
            totalPower(energy)
            div("sub") { +"实时用电" }
            if (energy.parts.isNotEmpty()) {
                energyMeter(energy)
                div("facts") {
                    for (part in energy.parts) {
                        div {
                            span("energy-part") {
                                css("--c" to Format.energyColor(part.name))
                                +part.name
                            }
                            b("num") {
                                +Format.power(part.watts)
                                small { +Format.share(part.watts, energy.totalWatts) }
                            }
                        }
                    }
                }
            }
        }
        div("energy-list list") {
            for (row in drawing + idle) {
                val active = row.watts > 0 || row.aircon?.on == true
                div("list__row energy-row ${if (active) "" else "is-idle"}") {
                    css("--c" to Format.energyColor(row.part), "--share" to cssShare(row.watts, energy))
                    span("list__icon") { icon(Format.energyIcon(row.part)) }
                    span("list__text") {
                        span("list__title") { +row.name }
                        row.aircon?.let { span("list__sub") { +airconState(it) } }
                    }
                    if (row.watts > 0) {
                        span("energy-row__value num") {
                            +Format.power(row.watts)
                            small { +Format.share(row.watts, energy.totalWatts) }
                        }
                    }
                    if (row.aircon?.on == true) turnOffButton(row.aircon)
                }
            }
        }
    }
}
