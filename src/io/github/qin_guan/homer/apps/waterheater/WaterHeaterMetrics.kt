package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.closeOnStop
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.flow.filter
import org.slf4j.LoggerFactory
import kotlin.time.DurationUnit

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.waterheater.WaterHeaterMetrics")

/** Records each water heater run, plus pull-based gauges for whether it is heating, the budget left, and the tank inventory. */
suspend fun HearthApp.waterHeaterMetrics(home: Home) {
    val entities = Entities(hearth)
    val heater = entities.switch.waterHeaterSwitch
    val minutesLeft = entities.inputNumber.waterHeaterMinutesLeft

    heater.stateValueChanges()
        .filter { it.old.isOn && it.new.isOff }
        .subscribe { change ->
            val duration = change.new?.lastChanged?.minus(change.old?.lastChanged ?: return@subscribe)
            if (duration == null || !duration.isPositive()) return@subscribe
            // Seconds, not truncated whole minutes: short cycles used to be recorded as 0.
            Metrics.recordWaterHeaterRun(duration)
            log.info("Recorded water heater run of {} minutes", duration.toDouble(DurationUnit.MINUTES))
        }

    gauge("homer.water_heater.on", "1", "1 while the water heater is heating") { if (heater.isOn) 1.0 else 0.0 }
    gauge("homer.water_heater.budget.remaining", "min", "Heating minutes left in today's water heater budget") {
        minutesLeft.value ?: 0.0
    }
    gauge("homer.water_heater.soc", "min", "Estimated tank heat inventory in heater-minutes") {
        home.waterHeaterInventory.stateOfChargeMinutes
    }
}

private fun HearthApp.gauge(name: String, unit: String, description: String, reading: () -> Double) =
    closeOnStop(
        Metrics.meter.gaugeBuilder(name).setUnit(unit).setDescription(description)
            .buildWithCallback { it.record(reading()) },
    )
