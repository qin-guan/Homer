package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.Metrics
import io.github.qin_guan.homer.codegen.BinarySensorEntity
import io.github.qin_guan.homer.codegen.InputBooleanEntity
import kotlinx.coroutines.flow.filter
import org.slf4j.LoggerFactory
import kotlin.time.Instant

private val log = LoggerFactory.getLogger("PresenceMetrics")

/**
 * Times showers: the clock starts when the room has presence but none of its [motionSensors] sees motion, and stops
 * when the presence ends. Records the duration for [room].
 */
suspend fun HearthApp.presenceMetrics(
    home: Home,
    room: String,
    presence: InputBooleanEntity,
    motionSensors: List<BinarySensorEntity>,
) {
    var timing: Instant? = null

    // One subscriber, since both kinds of change update [timing].
    (motionSensors + presence).stateChanges().filter { it.stateValueChanged }.subscribe { change ->
        if (change.entityId == presence.entityId) {
            val start = timing
            if (change.new.isOff && start != null) {
                Metrics.recordShower(home.clock.now() - start, room)
                timing = null
            }
        } else if (motionSensors.all { it.state.isOff } && presence.state.isOn && timing == null) {
            timing = home.clock.now()
            log.info(
                "Presence in {} shower was detected {} {}",
                room,
                motionSensors.map { "${it.entityId}=${it.state?.state}" },
                presence.state?.state,
            )
        }
    }
}
