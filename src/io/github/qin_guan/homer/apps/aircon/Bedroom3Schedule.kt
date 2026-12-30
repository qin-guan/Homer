package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.Entities

fun HearthApp.bedroom3Schedule() {
    val aircon = Entities(hearth).climate.daikinap25067
    schedule.cron("0 6 * * *") { aircon.turnOff() }
}
