package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.waterheater.WaterHeaterController
import io.github.qin_guan.homer.apps.waterheater.showerHeating
import io.github.qin_guan.homer.apps.waterheater.waterHeaterKeepAlive
import io.github.qin_guan.homer.apps.waterheater.waterHeaterMetrics
import io.github.qin_guan.homer.apps.waterheater.waterHeaterSchedule
import io.github.qin_guan.homer.apps.waterheater.waterHeaterWeeklyHeating

fun HearthBuilder.waterHeaterApps(home: Home) {
    app("water-heater-controller") { WaterHeaterController.start(this, home) }
    app("shower-heating") { showerHeating(home) }
    app("water-heater-schedule") { waterHeaterSchedule(home) }
    app("water-heater-weekly-heating") { waterHeaterWeeklyHeating(home) }
    app("water-heater-keep-alive") { waterHeaterKeepAlive() }
    app("water-heater-metrics") { waterHeaterMetrics(home) }
}
