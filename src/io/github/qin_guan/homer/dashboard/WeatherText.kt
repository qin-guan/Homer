package io.github.qin_guan.homer.dashboard

import io.github.qin_guan.homer.services.WeatherService

/** Dashboard wording and icons for WMO weather codes, as reported by Open-Meteo. */
object WeatherText {
    /** @property name Font Awesome icon. */
    data class Icon(val name: String, val tone: String)

    fun isRainy(code: Int): Boolean = WeatherService.isRainy(code)

    fun describe(code: Int): String = when (code) {
        0 -> "晴"
        1 -> "晴间多云"
        2 -> "多云"
        3 -> "阴"
        45, 48 -> "雾"
        51, 53, 55 -> "毛毛雨"
        56, 57 -> "冻毛毛雨"
        61 -> "小雨"
        63 -> "中雨"
        65 -> "大雨"
        66, 67 -> "冻雨"
        71, 73, 75, 77 -> "雪"
        80 -> "阵雨"
        81 -> "中阵雨"
        82 -> "强阵雨"
        85, 86 -> "阵雪"
        95 -> "雷阵雨"
        96, 99 -> "雷暴"
        else -> "—"
    }

    fun icon(code: Int, isDay: Boolean): Icon = when (code) {
        0 -> if (isDay) Icon("fa-sun", "wx-sun") else Icon("fa-moon", "wx-moon")
        1, 2 -> if (isDay) Icon("fa-cloud-sun", "wx-sun") else Icon("fa-cloud-moon", "wx-moon")
        3 -> Icon("fa-cloud", "wx-cloud")
        45, 48 -> Icon("fa-smog", "wx-cloud")
        65, 82 -> Icon("fa-cloud-showers-heavy", "wx-rain")
        80, 81 -> Icon(if (isDay) "fa-cloud-sun-rain" else "fa-cloud-moon-rain", "wx-rain")
        in 51..67 -> Icon("fa-cloud-rain", "wx-rain")
        in 71..77, 85, 86 -> Icon("fa-snowflake", "wx-cloud")
        in 95..99 -> Icon("fa-cloud-bolt", "wx-bolt")
        else -> Icon("fa-cloud", "wx-cloud")
    }

    /** Maps a Home Assistant weather condition to the closest WMO code, for when Open-Meteo is unreachable. */
    fun fromHomeAssistantCondition(condition: String?): Int = when (condition) {
        "sunny", "clear-night" -> 0
        "partlycloudy" -> 2
        "fog" -> 45
        "rainy" -> 61
        "pouring" -> 65
        "snowy", "snowy-rainy", "hail" -> 71
        "lightning", "lightning-rainy" -> 95
        else -> 3
    }
}
