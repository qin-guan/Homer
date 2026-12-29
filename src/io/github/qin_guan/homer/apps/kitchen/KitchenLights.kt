@file:OptIn(FlowPreview::class)

package io.github.qin_guan.homer.apps.kitchen

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.codegen.turnOff
import io.github.qin_guan.homer.codegen.turnOn
import io.github.qin_guan.homer.isBetween
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.time.Duration.Companion.minutes

internal enum class KitchenLightingPreference { All, NightLight, Disabled }

internal fun lightingPreference(now: LocalTime): KitchenLightingPreference = when {
    now.isBetween(LocalTime.of(21, 30), LocalTime.of(2, 0)) -> KitchenLightingPreference.NightLight
    now.isBetween(LocalTime.of(2, 0), LocalTime.of(5, 30)) -> KitchenLightingPreference.Disabled
    else -> KitchenLightingPreference.All
}

suspend fun HearthApp.kitchenLights(home: Home) {
    val entities = Entities(hearth)
    val presence = listOf(
        entities.binarySensor.presenceSensorFp2B4c4PresenceSensor6,
        entities.binarySensor.humanSensor2a872668Zone1Presence,
    )
    val lights = listOf(entities.switch.kitchenLightsRight)
    val nightLights = listOf(entities.switch.kitchenLightsLeft)
    fun present() = presence.any { it.isOn }
    val changes = presence.stateChanges().filter { it.stateValueChanged }

    // Each half of the swap is independent: one failing must not leave the other undone.
    schedule.cron("30 21 * * *") {
        if (lights.none { it.isOn }) return@cron
        launch { nightLights.turnOn() }
        launch { lights.turnOff() }
    }
    schedule.cron("20 6 * * *") {
        if (nightLights.none { it.isOn }) return@cron
        launch { lights.turnOn() }
        launch { nightLights.turnOff() }
    }

    changes
        .onEach { Metrics.automationEvent("kitchen_lights") }
        .filter { present() }
        .subscribe {
            when (lightingPreference(home.localTime(hearth.timeZone))) {
                KitchenLightingPreference.All -> lights.turnOn()
                KitchenLightingPreference.NightLight -> nightLights.turnOn()
                KitchenLightingPreference.Disabled -> Unit
            }
        }

    changes
        .onEach { Metrics.automationEvent("kitchen_lights") }
        .filter { !present() }
        .debounce(1.minutes)
        .filter { !present() }
        .subscribe { (lights + nightLights).turnOff() }

    launch { if (!present()) (lights + nightLights).turnOff() }
}
