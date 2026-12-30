package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.Entities

fun HearthApp.bedroom4Schedule() {
    val aircon = Entities(hearth).climate.daikinap97235
    schedule.cron("0 5 * * *") { aircon.turnOff() }
}
