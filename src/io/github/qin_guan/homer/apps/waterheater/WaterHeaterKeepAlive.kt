package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.Entities
import kotlin.time.Duration.Companion.minutes

suspend fun HearthApp.waterHeaterKeepAlive() {
    val led = Entities(hearth).switch.waterHeaterSwitchLedDisabledNight
    schedule.every(1.minutes) { led.toggle() }
}
