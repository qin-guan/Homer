package io.github.qin_guan.homer.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.future.await
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration.ofSeconds
import kotlin.time.Duration.Companion.minutes

/** Current weather at home. [fetchWeatherCode] returns a WMO code and is replaceable for tests. */
class WeatherService(private val fetchWeatherCode: suspend () -> Int = OpenMeteo()::currentWeatherCode) {
    private val log = LoggerFactory.getLogger(WeatherService::class.java)

    /** Descriptions of rainy current weather, emitted whenever the kind of rain changes. */
    fun rain(): Flow<String> = weatherCodes()
        .filter { it in RAINY }
        .map { DESCRIPTIONS.getValue(it) }
        .distinctUntilChanged()

    private fun weatherCodes(): Flow<Int> = flow {
        while (true) {
            val code = try {
                fetchWeatherCode()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed to fetch the weather; retrying on the next poll", e)
                null
            }
            if (code != null) emit(code)
            delay(5.minutes)
        }
    }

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

private class OpenMeteo {
    @Serializable
    private data class Forecast(val current: Current)

    @Serializable
    private data class Current(@SerialName("weather_code") val weatherCode: Int)

    private val json = Json { ignoreUnknownKeys = true }
    private val client = HttpClient.newBuilder().connectTimeout(ofSeconds(10)).build()
    private val request = HttpRequest.newBuilder(
        URI("https://api.open-meteo.com/v1/forecast?latitude=1.3508&longitude=103.8480&current=weather_code&timezone=auto"),
    ).timeout(ofSeconds(30)).build()

    suspend fun currentWeatherCode(): Int {
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        check(response.statusCode() == 200) { "Open-Meteo answered ${response.statusCode()}" }
        return json.decodeFromString<Forecast>(response.body()).current.weatherCode
    }
}
