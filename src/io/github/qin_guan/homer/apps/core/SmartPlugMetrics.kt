package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.closeOnStop
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.recordFor
import io.github.qin_guan.homer.watts

/** Power and energy readings for each smart plug, read from the cached state only when the exporter collects. */
suspend fun HearthApp.smartPlugMetrics() {
    val sensors = Entities(hearth).sensor
    val power = listOf(
        sensors.bedroom2IkeaPlugPower,
        sensors.bedroom3IkeaPlugPower,
        sensors.bedroom4IkeaPlugPower,
        sensors.livingRoomIkeaPlugPower,
        sensors.masterBedroomIkeaPlugPower,
        sensors.smartWiFiPlugPower,
    )
    val energy = listOf(
        sensors.bedroom2IkeaPlugEnergy,
        sensors.bedroom3IkeaPlugEnergy,
        sensors.bedroom4IkeaPlugEnergy,
        sensors.livingRoomIkeaPlugEnergy,
        sensors.masterBedroomIkeaPlugEnergy,
        sensors.smartWiFiPlugEnergy,
    )

    closeOnStop(
        Metrics.meter.gaugeBuilder("homer.plug.power").setUnit("W")
            .setDescription("Current power draw of each smart plug")
            .buildWithCallback { m -> power.forEach { m.recordFor(it.entityId, it.watts) } },
    )
    closeOnStop(
        Metrics.meter.counterBuilder("homer.plug.energy").ofDoubles().setUnit("kWh")
            .setDescription("Cumulative energy used through each smart plug")
            .buildWithCallback { m -> energy.forEach { m.recordFor(it.entityId, it.value) } },
    )
}
