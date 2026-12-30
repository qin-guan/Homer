package io.github.qin_guan.homer

import io.github.qin_guan.homer.services.OpenMeteoForecast
import io.github.qin_guan.homer.services.WeatherService

/** Weather that always has this WMO code. */
fun weatherOf(code: Int) = WeatherService { OpenMeteoForecast(OpenMeteoForecast.Current(code)) }

fun noRain() = weatherOf(0)
