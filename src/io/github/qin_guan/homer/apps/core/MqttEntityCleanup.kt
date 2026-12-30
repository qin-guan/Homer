package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.mqtt.MqttEntityManager
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("MqttEntityCleanup")

private val OBSOLETE_ENTITIES = listOf(
    "climate.water_heater_2",
    "climate.10",
    "binary_sensor.daikin",
    "button.daikin",
    "switch.daikin",
    "water_heater.daikin",
    "water_heater.daikin2",
    "water_heater.10",
    "sensor.water_heater",
    "sensor.10",
    "switch.10",
)

/** Removes MQTT entities that earlier versions of Homer created and no longer use. */
suspend fun HearthApp.mqttEntityCleanup() {
    val mqtt = MqttEntityManager(hearth)
    for (id in OBSOLETE_ENTITIES) {
        try {
            mqtt.remove(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to remove MQTT entity {}", id, e)
        }
    }
}
