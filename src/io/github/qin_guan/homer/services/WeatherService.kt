package io.github.qin_guan.homer.services

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.minutes

/** Weather at home. [fetch] is replaceable for tests. */
class WeatherService(private val fetch: suspend () -> OpenMeteoForecast = ::fetchOpenMeteoForecast) {
    private val log = LoggerFactory.getLogger(WeatherService::class.java)

    /** The current weather and the coming hours, refreshed every few minutes. */
    fun forecasts(): Flow<OpenMeteoForecast> = polling(5.minutes, log, "the weather", fetch)

    /** Descriptions of rainy current weather, emitted whenever the kind of rain changes. */
    fun rain(): Flow<String> = forecasts()
        .map { it.current.weatherCode }
        .filter { it in RAINY }
        .map { DESCRIPTIONS.getValue(it) }
        .distinctUntilChanged()

    companion object {
        /** Whether a WMO weather code means rain, including drizzle and thunderstorms. */
        fun isRainy(code: Int): Boolean = code in RAINY

        private val DESCRIPTIONS = mapOf(
            51 to "Light drizzle",
            53 to "Moderate drizzle",
            55 to "Dense drizzle",
            56 to "Light freezing drizzle",
            57 to "Dense freezing drizzle",
            61 to "Slight rain",
            63 to "Moderate rain",
            65 to "Heavy rain",
            66 to "Light freezing rain",
            67 to "Heavy freezing rain",
            80 to "Slight rain showers",
            81 to "Moderate rain showers",
            82 to "Violent rain showers",
            95 to "Slight or moderate thunderstorm",
            96 to "Thunderstorm with slight hail",
            99 to "Thunderstorm with heavy hail",
        )
        private val RAINY = DESCRIPTIONS.keys
    }
}

@Serializable
data class OpenMeteoForecast(
    val current: Current,
    val hourly: Hourly = Hourly(),
    /** Offset of the forecast's local times from UTC. */
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
) {
    @Serializable
    data class Current(
        /** WMO weather code. */
        @SerialName("weather_code") val weatherCode: Int,
        @SerialName("temperature_2m") val temperature: Double? = null,
        @SerialName("apparent_temperature") val apparentTemperature: Double? = null,
        @SerialName("relative_humidity_2m") val relativeHumidity: Double? = null,
        @SerialName("is_day") val isDay: Int? = null,
    )

    /** Parallel lists, one element per hour. Times are local to the forecast's location, without an offset. */
    @Serializable
    data class Hourly(
        val time: List<String> = emptyList(),
        @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
        @SerialName("precipitation_probability") val precipitationProbability: List<Int?> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
    )
}

private const val OPEN_METEO_URL = "https://api.open-meteo.com/v1/forecast?latitude=1.3508&longitude=103.8480" +
    "&current=weather_code,temperature_2m,apparent_temperature,relative_humidity_2m,is_day" +
    "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_hours=8&timezone=auto"

private suspend fun fetchOpenMeteoForecast(): OpenMeteoForecast = apiJson.decodeFromString(httpGet(OPEN_METEO_URL))
