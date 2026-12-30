package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.protocol.EntityState
import io.github.qin_guan.hearth.protocol.isAvailable
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.homer.codegen.ClimateEntity
import io.github.qin_guan.homer.codegen.Entities

/**
 * The six Daikins. `climate.all` also lists the test water heater and `climate.water_heater_2`, an obsolete MQTT
 * entity that another app deletes, so it is not used for anything that acts on aircons.
 */
val Entities.aircons: List<ClimateEntity>
    get() = with(climate) { listOf(daikinap16703, daikinap25067, daikinap35095, daikinap59921, daikinap79207, daikinap97235) }

/** Climate states are modes (cool, dry, ...), never `on`: running means available and not off. */
val EntityState?.isRunning: Boolean get() = isAvailable && !isOff
