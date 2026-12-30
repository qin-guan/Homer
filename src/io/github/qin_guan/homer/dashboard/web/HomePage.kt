package io.github.qin_guan.homer.dashboard.web

import io.github.qin_guan.homer.dashboard.CardPage
import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DashboardView
import io.github.qin_guan.homer.dashboard.DayPhase
import io.github.qin_guan.homer.dashboard.Format
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.PersonInfo
import io.github.qin_guan.homer.dashboard.QuickToggle
import io.github.qin_guan.homer.dashboard.QuickToggleKind
import io.github.qin_guan.homer.dashboard.WeatherText
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.HTML
import kotlinx.html.HTMLTag
import kotlinx.html.FlowOrPhrasingContent
import kotlinx.html.FlowOrInteractiveOrPhrasingContent
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.head
import kotlinx.html.i
import kotlinx.html.id
import kotlinx.html.lang
import kotlinx.html.link
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.script
import kotlinx.html.section
import kotlinx.html.small
import kotlinx.html.span
import kotlinx.html.stream.createHTML
import kotlinx.html.title
import kotlinx.html.unsafe
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Instant

/** A detail view over the dashboard. Which one is open is up to each screen, so all of them are always rendered. */
internal enum class Sheet(val id: String) { Blinds("blinds"), WaterHeater("water-heater"), Energy("energy") }

/**
 * What the page is rendered from, besides the view.
 *
 * @property now The time relative readings ("in 3 minutes") are measured from.
 * @property clockRuns Whether the browser keeps the clock going, which it doesn't for a demo's made-up time.
 * @property liteGlass Turns off the live blur, for screens that can't keep up with it.
 */
internal data class RenderContext(val now: LocalDateTime, val clockRuns: Boolean, val liteGlass: Boolean)

internal val TIME_OF_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** The page itself. [content] is what [renderHome] returned, and is replaced by later renderings as they come in. */
internal fun HTML.homePage(content: String) {
    lang = "zh-Hans"
    head {
        meta(charset = "utf-8")
        meta("viewport", "width=device-width, initial-scale=1")
        meta("color-scheme", "light dark")
        title("Homer")
        link("https://fonts.googleapis.com/css2?family=Inter:wght@400..800&family=Noto+Sans+SC:wght@100..900&display=swap", "stylesheet")
        link(Assets.url("vendor/fontawesome.min.css"), "stylesheet")
        link(Assets.url("vendor/solid.min.css"), "stylesheet")
        link(Assets.url("home.css"), "stylesheet")
        script(src = Assets.url("vendor/idiomorph.min.js")) { defer = true }
        script(src = Assets.url("dashboard.js")) { defer = true }
    }
    body {
        attributes["data-version"] = Assets.version
        unsafe { +content }
    }
}

/** Everything the server owns, as one element that the browser morphs into place. */
internal fun renderHome(view: DashboardView?, context: RenderContext): String =
    createHTML(prettyPrint = false).div("home ${appearance(view?.home)}") {
        id = "home"
        attributes["data-glass"] = if (context.liteGlass) "lite" else "full"
        if (view == null) {
            div("connecting material") { +"正在连接 Home Assistant…" }
        } else {
            div("home-grid") {
                hero(view.home, context)
                stack(view.pages, view.home, context)
                dock(view.home)
            }
            blindsSheet(view.home.blinds)
            waterHeaterSheet(view.home)
            energySheet(view.home)
        }
        // Filled in by the browser.
        div("notice material") {
            id = "notice"
            attributes["role"] = "status"
        }
    }

/**
 * Light by day and dark from dusk, like the Automatic appearance: the hub has no appearance setting of its own.
 * A browser that prefers dark gets dark regardless, through the stylesheet. Dimmed further after midnight.
 */
private fun appearance(home: HomeSnapshot?): String = when (home?.phase) {
    DayPhase.LateNight -> "dark late-night"
    DayPhase.Dusk, DayPhase.Night -> "dark"
    else -> ""
}

/** Left column: time, weather, who's home and what the house is drawing. */
private fun FlowContent.hero(home: HomeSnapshot, context: RenderContext) = section("hero") {
    div("hero__greeting") { +Format.greeting(context.now) }
    div("hero__clock") {
        if (context.clockRuns) attributes["data-clock"] = ""
        +TIME_OF_DAY.format(context.now)
    }
    div("hero__date") { +Format.date(context.now) }

    home.weather?.let { weather ->
        div("hero__weather") {
            weatherIcon(weather.code, weather.isDay)
            div("hero__temp num") { +"${Format.whole(weather.temperature)}°" }
            div("hero__condition") {
                +WeatherText.describe(weather.code)
                weather.feelsLike?.let { +" · 体感 ${Format.whole(it)}°" }
            }
        }
    }

    div("hero__facts") {
        home.indoor.temperature?.let { fact("fa-house", "室内 ${Format.temperature(it)}") }
        (home.indoor.humidity ?: home.weather?.humidity)?.let { fact("fa-droplet", "湿度 ${Format.whole(it)}%") }
        if (home.laundryMode) fact("fa-wind", "晾衣模式")
    }

    div("hero__footer") {
        val present = home.people.filter { it.home }
        div("people") {
            if (present.isNotEmpty()) {
                faces(present)
                span("people__label") { +"${present.size} 人在家" }
            } else if (home.nobodyHome) {
                span("people__label") {
                    icon("fa-house-chimney")
                    +" 家里没人"
                }
            }
        }
        div("energy-pill") {
            icon("fa-bolt")
            span("num") { +Format.power(home.energy.totalWatts) }
            small { +"实时用电" }
        }
    }
}

private fun FlowContent.stack(pages: List<CardPage>, home: HomeSnapshot, context: RenderContext) = div("stack-wrap") {
    section("stack") {
        id = "stack"
        attributes["aria-label"] = "智能卡片"
        for (page in pages) {
            div("stack__page") {
                for (card in page.cards) card(card, home, context.now)
            }
        }
    }
    if (pages.size > 1) {
        div("stack__dots") {
            attributes["aria-hidden"] = "true"
            repeat(pages.size) { span("dot") {} }
        }
    }
}

/** Living room controls, always within reach along the bottom of the screen. */
private fun FlowContent.dock(home: HomeSnapshot) = nav("dock material") {
    attributes["aria-label"] = "快捷控制"
    for (toggle in home.quickToggles) tile(toggle, home)
}

private fun FlowContent.tile(toggle: QuickToggle, home: HomeSnapshot) {
    val state = listOfNotNull("lit".takeIf { toggle.on }, "is-unavailable".takeUnless { toggle.available })
    val classes = "tile pressable tint-${toggle.tint.name.lowercase()} ${state.joinToString(" ")}"
    button(classes = classes, type = ButtonType.button) {
        id = "tile-${toggle.key}"
        disabled = !toggle.available
        when (toggle.kind) {
            QuickToggleKind.Toggle -> {
                attributes["aria-pressed"] = toggle.on.toString()
                action(DashboardAction.Toggle(toggle.key))
            }
            QuickToggleKind.Blinds -> opens(Sheet.Blinds)
            QuickToggleKind.WaterHeater -> opens(Sheet.WaterHeater)
        }
        span("tile__icon") { if (toggle.icon == "blinds") blindsIcon() else icon(toggle.icon) }
        span("tile__text") {
            span("tile__label") { +toggle.label }
            val turnOffAt = home.waterHeater.turnOffAt
            if (toggle.kind == QuickToggleKind.WaterHeater && toggle.on && turnOffAt != null) {
                span("tile__detail num") {
                    attributes["data-countdown"] = turnOffAt.toString()
                    +"加热中"
                }
            } else {
                span("tile__detail") { +(toggle.detail ?: if (toggle.on) "已开" else "已关") }
            }
        }
    }
}

// ---------------------------------------------------------------- shared pieces

/** Clicking this element performs [action]. */
internal fun HTMLTag.action(action: DashboardAction) {
    attributes["data-action"] = action.encode()
}

/** Clicking this element opens [sheet]. */
internal fun HTMLTag.opens(sheet: Sheet) {
    attributes["data-open"] = sheet.id
}

internal fun FlowOrInteractiveOrPhrasingContent.actionButton(
    classes: String, action: DashboardAction, icon: String? = null, label: String,
) = button(classes = "$classes pressable", type = ButtonType.button) {
    action(action)
    icon?.let { icon(it) }
    +label
}

internal fun FlowOrPhrasingContent.icon(name: String) = i("fa-solid $name") {}

internal fun FlowContent.weatherIcon(code: Int, isDay: Boolean) {
    val icon = WeatherText.icon(code, isDay)
    i("wx fa-solid ${icon.name} ${icon.tone}") {}
}

private fun FlowContent.fact(icon: String, text: String) = span("fact") {
    icon(icon)
    +text
}

internal fun FlowContent.faces(people: List<PersonInfo>) = div("faces") {
    for (person in people) {
        span("face") {
            css("--c" to Format.personColor(person.id))
            title = person.name
            +person.initials
        }
    }
}

/** Sets inline CSS properties. Values must not come from outside. */
internal fun HTMLTag.css(vararg properties: Pair<String, String>) {
    attributes["style"] = properties.joinToString("; ") { (name, value) -> "$name: $value" }
}

/** Time left until [until], kept up to date by the browser. */
internal fun FlowContent.countdown(classes: String, until: Instant) = div(classes) {
    attributes["data-countdown"] = until.toString()
    +"--:--"
}

internal fun HTMLTag.blindsIcon() = unsafe {
    raw(
        """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M3 3.5h18"/><path d="M5 3.5V15h14V3.5"/><path d="M5 7.5h14M5 11.25h14"/><path d="M12 15v3.5"/><circle cx="12" cy="20.25" r="1.25" fill="currentColor" stroke="none"/></svg>""",
    )
}
