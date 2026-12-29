package io.github.qin_guan.homer.apps.balcony

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.isBetween
import kotlinx.coroutines.flow.filter
import java.time.LocalTime

/** Closes the balcony blinds without asking when rain is forecast overnight. */
fun HearthApp.rainyNightCloseBlinds(home: Home) {
    home.weather.rain()
        .filter { home.localTime(hearth.timeZone).isBetween(LocalTime.of(21, 0), LocalTime.of(9, 0)) }
        .subscribe { home.closeAllBlinds() }
}
