package io.github.qin_guan.homer.apps.notify

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.apps.aircon.aircons
import io.github.qin_guan.homer.apps.aircon.isRunning
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.notifyQin
import kotlinx.coroutines.flow.filter

fun HearthApp.suspiciousAirconUsage() {
    val aircons = Entities(hearth).aircons

    aircons.stateChanges()
        .filter { it.stateValueChanged && !it.old.isRunning && it.new.isRunning }
        .subscribe {
            if (aircons.all { it.state.isRunning }) {
                notifyQin("All aircons are on! Is this a mistake?", "Check aircon usage!")
            }
        }
}
