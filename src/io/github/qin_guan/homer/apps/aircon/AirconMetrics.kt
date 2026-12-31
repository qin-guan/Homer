package io.github.qin_guan.homer.apps.aircon

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.closeOnStop
import io.github.qin_guan.homer.codegen.ClimateEntity
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.codegen.NumericSensorEntity
import io.github.qin_guan.homer.recordFor
import io.github.qin_guan.homer.watts

/**
 * Pull-based gauges for each aircon (running state, temperatures, power, energy). Values are read from Hearth's
 * cached entity state only when the exporter collects, so there is no per-event work and no polling loop.
 */
fun HearthApp.airconMetrics() {
    class Aircon(
        val climate: ClimateEntity,
        val inside: NumericSensorEntity,
        val outside: NumericSensorEntity,
        val power: NumericSensorEntity,
        val energy: NumericSensorEntity,
    ) {
        // Unlike isRunning, this counts an `unknown` aircon as running.
        val active: Boolean get() = climate.state?.state.let { it != null && it != "off" && it != "unavailable" }
    }

    val entities = Entities(hearth)
    val aircons = with(entities.sensor) {
        listOf(
            Aircon(
                entities.climate.daikinap16703,
                daikinap16703InsideTemperature,
                daikinap16703OutsideTemperature,
                daikinap16703CompressorEstimatedPowerConsumption,
                daikinap16703EnergyConsumption,
            ),
            Aircon(
                entities.climate.daikinap25067,
                daikinap25067InsideTemperature,
                daikinap25067OutsideTemperature,
                daikinap25067CompressorEstimatedPowerConsumption,
                daikinap25067EnergyConsumption,
            ),
            Aircon(
                entities.climate.daikinap35095,
                daikinap35095InsideTemperature,
                daikinap35095OutsideTemperature,
                daikinap35095CompressorEstimatedPowerConsumption,
                daikinap35095EnergyConsumption,
            ),
            Aircon(
                entities.climate.daikinap59921,
                daikinap59921InsideTemperature,
                daikinap59921OutsideTemperature,
                daikinap59921CompressorEstimatedPowerConsumption,
                daikinap59921EnergyConsumption,
            ),
            Aircon(
                entities.climate.daikinap79207,
                daikinap79207InsideTemperature,
                daikinap79207OutsideTemperature,
                daikinap79207CompressorEstimatedPowerConsumption,
                daikinap79207EnergyConsumption,
            ),
            Aircon(
                entities.climate.daikinap97235,
                daikinap97235InsideTemperature,
                daikinap97235OutsideTemperature,
                daikinap97235CompressorEstimatedPowerConsumption,
                daikinap97235EnergyConsumption,
            ),
        )
    }
    val meter = Metrics.meter

    closeOnStop(
        meter.gaugeBuilder("homer.aircon.active").setUnit("{aircon}")
            .setDescription("1 when the aircon is running, 0 when off")
            .buildWithCallback { gauge ->
                aircons.forEach { gauge.recordFor(it.climate.entityId, if (it.active) 1.0 else 0.0) }
            },
    )
    closeOnStop(
        meter.gaugeBuilder("homer.aircon.units_on").ofLongs().setUnit("{aircon}")
            .setDescription("Number of aircons currently running")
            .buildWithCallback { gauge -> gauge.record(aircons.count { it.active }.toLong()) },
    )

    // Tagged by the aircon's climate entity rather than the sensor, so every aircon series lines up.
    fun readings(name: String, unit: String, description: String, reading: (Aircon) -> Double?) = closeOnStop(
        meter.gaugeBuilder(name).setUnit(unit).setDescription(description).buildWithCallback { gauge ->
            aircons.forEach { gauge.recordFor(it.climate.entityId, reading(it)) }
        },
    )
    readings("homer.aircon.temperature.indoor", "Cel", "Indoor temperature reported by each aircon") { it.inside.value }
    readings("homer.aircon.temperature.outdoor", "Cel", "Outdoor unit temperature reported by each aircon") {
        it.outside.value
    }
    readings("homer.aircon.compressor.power", "W", "Estimated compressor power draw of each aircon") { it.power.watts }

    // Lifetime energy totals from HA are monotonic, so export them as counters (use rate() / increase() for kWh per day).
    closeOnStop(
        meter.counterBuilder("homer.aircon.energy").ofDoubles().setUnit("kWh")
            .setDescription("Cumulative energy used by each aircon")
            .buildWithCallback { counter -> aircons.forEach { counter.recordFor(it.climate.entityId, it.energy.value) } },
    )
}
