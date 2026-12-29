package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

private const val TARGET_TEMPERATURE = 26.0
private const val TARGET_FAN_MODE = "auto"
private const val TARGET_PRESET_MODE = "eco"

/** Whenever an aircon is switched on, puts it back on the preferred settings. */
fun HearthApp.climateEnforcer() {
    val aircons = Entities(hearth).aircons
    val byId = aircons.associateBy { it.entityId }

    aircons.stateChanges()
        .filter { it.stateValueChanged && it.old.isOff && !it.new.isOff }
        .subscribe { change ->
            val aircon = byId.getValue(change.entityId)
            // Independent calls: one failing must not skip the others.
            launch { aircon.setTemperature(TARGET_TEMPERATURE) }
            launch { aircon.setFanMode(TARGET_FAN_MODE) }
            launch { aircon.setPresetMode(TARGET_PRESET_MODE) }
        }
}
