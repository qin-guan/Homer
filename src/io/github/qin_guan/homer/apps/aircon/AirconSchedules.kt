package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.codegen.turnOff

/** Turns off every aircon but the two bedrooms that have their own schedules, at 03:30. */
fun HearthApp.allAirconSchedule() {
    val entities = Entities(hearth)
    val skipped = setOf(entities.climate.daikinap97235.entityId, entities.climate.daikinap25067.entityId)
    schedule.cron("30 3 * * *") { entities.aircons.filter { it.entityId !in skipped }.turnOff() }
}
