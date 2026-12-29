package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.BinarySensorEntity
import io.github.qin_guan.homer.codegen.InputBooleanEntity
import io.github.qin_guan.homer.codegen.InputDatetimeEntity
import kotlinx.coroutines.flow.filter
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Keeps the [presence] boolean of a room: a trigger sensor turning on sets it, and it is cleared when a motion sensor
 * clears, unless someone has been around since the door last changed.
 *
 * [delay] is how soon before the last motion the door may have changed for that to still count as someone leaving.
 */
suspend fun HearthApp.occupancy(
    home: Home,
    lastPresence: InputDatetimeEntity,
    presence: InputBooleanEntity,
    contactSensors: List<BinarySensorEntity>,
    triggerSensors: List<BinarySensorEntity>,
    delay: Duration,
    motionSensors: List<BinarySensorEntity> = triggerSensors,
) {
    val triggerIds = triggerSensors.map { it.entityId }.toSet()
    val motionIds = motionSensors.map { it.entityId }.toSet()

    // A missing contact sensor counts as a door that is not closed.
    fun lastChanged(sensors: List<BinarySensorEntity>) =
        sensors.maxOfOrNull { it.state?.lastChanged ?: Instant.DISTANT_PAST } ?: Instant.DISTANT_PAST

    fun lastPresenceTime() = lastPresence.attributes?.timestamp?.let { Instant.fromEpochSeconds(it.toLong()) }
        ?: Instant.DISTANT_PAST

    fun someoneLeft(): Boolean {
        val doorClosed = contactSensors.all { it.state.isOff }
        val contactChanged = lastChanged(contactSensors)
        return !doorClosed || (lastPresenceTime() < contactChanged && lastChanged(motionSensors) - delay <= contactChanged)
    }

    // One subscriber, so that a trigger's timestamp is written before the motion that follows it is evaluated.
    (triggerSensors + motionSensors).distinct().stateChanges().filter { it.stateValueChanged }.subscribe { change ->
        val triggered = change.entityId in triggerIds && change.new.isOn
        val motion = change.entityId in motionIds
        try {
            if (triggered && presence.state.isOff) presence.turnOn()
        } finally {
            if (triggered || (motion && (change.new.isOn || change.new?.state == "Home"))) {
                lastPresence.setDatetime(timestamp = home.clock.now().epochSeconds)
            }
        }
        if (motion && change.new.isOff && presence.state.isOn && someoneLeft()) presence.turnOff()
    }
}
