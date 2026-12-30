package io.github.qin_guan.homer.dashboard

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.floor
import kotlin.math.round
import kotlin.time.Duration
import kotlin.time.DurationUnit

/** Chinese wording for times, durations and readings on the dashboard. */
object Format {
    private const val WEEKDAYS = "一二三四五六日"

    private val PERSON_COLORS = listOf("blue", "orange", "green", "purple", "teal", "pink", "indigo")

    fun date(date: LocalDateTime): String =
        "${date.monthValue}月${date.dayOfMonth}日 星期${WEEKDAYS[date.dayOfWeek.ordinal]}"

    fun greeting(now: LocalDateTime): String = when (now.hour) {
        in 5..10 -> "早上好"
        in 11..12 -> "中午好"
        in 13..17 -> "下午好"
        in 18..22 -> "晚上好"
        else -> "夜深了"
    }

    fun ago(then: LocalDateTime, now: LocalDateTime): String {
        val minutes = (now since then).inWholeMinutes
        return when {
            minutes < 1 -> "刚刚"
            minutes < 60 -> "$minutes 分钟前"
            else -> "${minutes / 60} 小时前"
        }
    }

    fun duration(duration: Duration): String {
        val minutes = duration.inWholeMinutes
        return when {
            minutes < 1 -> "不到 1 分钟"
            minutes < 60 -> "$minutes 分钟"
            minutes % 60 == 0L -> "${minutes / 60} 小时"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分"
        }
    }

    /** Whole minutes until [at], or null when it's due now. */
    fun minutesUntil(at: LocalDateTime, now: LocalDateTime): Int? =
        floor((at since now).toDouble(DurationUnit.MINUTES)).toInt().takeIf { it > 0 }

    fun power(watts: Double): String =
        if (watts >= 1000) "${number(watts / 1000, "0.00")} kW" else "${number(watts, "0")} W"

    fun temperature(temperature: Double?): String = "${temperature?.let { number(it, "0.#") } ?: "--"}°"

    /** Without decimals, such as the outdoor temperature or a percentage. */
    fun whole(value: Double?): String = value?.let { number(it, "0") } ?: "--"

    /** A number for use in CSS and SVG. */
    fun css(value: Double): String = number(value, "0.###")

    fun airconMode(mode: String?): String = when (mode) {
        "cool" -> "制冷"
        "dry" -> "除湿"
        "fan_only" -> "送风"
        "heat" -> "制热"
        "auto", "heat_cool" -> "自动"
        else -> "运行中"
    }

    fun deviceIcon(kind: DeviceKind): String = when (kind) {
        DeviceKind.Aircon -> "fa-snowflake"
        DeviceKind.Fan -> "fa-fan"
        DeviceKind.Light -> "fa-lightbulb"
    }

    /** A system colour per part of the electricity breakdown, the same on the card and its sheet. */
    fun energyColor(part: String): String = when (part) {
        EnergyPart.AIRCONS -> "var(--cyan)"
        "热水器" -> "var(--orange)"
        "洗衣机" -> "var(--indigo)"
        "洗碗机" -> "var(--teal)"
        else -> "var(--yellow)"
    }

    fun energyIcon(part: String): String = when (part) {
        EnergyPart.AIRCONS -> "fa-snowflake"
        "热水器" -> "fa-fire-flame-curved"
        "洗衣机" -> "fa-shirt"
        "洗碗机" -> "fa-utensils"
        else -> "fa-plug"
    }

    /** A share of the total draw as a whole percentage, without claiming 0% for something that draws power. */
    fun share(watts: Double, total: Double): String {
        val percent = if (total <= 0) 0.0 else watts / total * 100
        return if (percent > 0 && percent < 1) "<1%" else "${round(percent).toInt()}%"
    }

    /** @param fractionClosed 0 (fully up) to 1 (fully down). */
    fun blindsState(fractionClosed: Double): String {
        val percent = round(fractionClosed * 100).toInt()
        return when {
            percent <= 2 -> "全开"
            percent >= 98 -> "全关"
            else -> "关 $percent%"
        }
    }

    /** A system colour per person that stays the same across restarts, for their monogram. */
    fun personColor(id: String): String {
        val hash = id.fold(17) { hash, c -> (hash * 31 + c.code) % 7919 }
        return "var(--${PERSON_COLORS[hash % PERSON_COLORS.size]})"
    }

    fun sizeClass(size: CardSize): String = when (size) {
        CardSize.Large -> "sz-l"
        CardSize.Medium -> "sz-m"
        CardSize.Small -> "sz-s"
    }

    // A new DecimalFormat every time, because they are not thread-safe.
    private fun number(value: Double, pattern: String): String =
        DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ROOT))
            .apply { roundingMode = RoundingMode.HALF_UP }
            .format(value)
}
