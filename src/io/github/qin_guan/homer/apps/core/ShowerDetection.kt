package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.BinarySensorEntity
import io.github.qin_guan.homer.codegen.InputBooleanEntity
import io.github.qin_guan.homer.services.BathroomId
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.BathroomStatusChange
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val log = LoggerFactory.getLogger("ShowerDetection")
private val CONFIRMATION_DELAY = 4.minutes

/**
 * Detects showers in a bathroom and publishes its status to [Home.bathroomStatus], which shower heating reads.
 * Presence without motion for a while means someone is standing still in the shower.
 */
suspend fun HearthApp.showerDetection(
    home: Home,
    bathroom: BathroomId,
    presence: InputBooleanEntity,
    motionSensors: List<BinarySensorEntity>,
) {
    val detector = ShowerDetector(this, home, bathroom, presence, motionSensors)
    // Don't leave a stale "showering" status behind, or shower heating would keep reheating for it.
    onStop { detector.stop() }
    detector.start()
}

private class ShowerDetector(
    private val app: HearthApp,
    private val home: Home,
    private val bathroom: BathroomId,
    private val presence: InputBooleanEntity,
    private val motionSensors: List<BinarySensorEntity>,
) {
    /** Motion, presence and the confirmation timer all mutate the state below, one at a time. */
    private val lock = Mutex()
    private var confirmation: Job? = null
    private var showerStart: Instant? = null

    private val showering get() = showerStart != null

    suspend fun start() {
        motionSensors.stateChanges().filter { it.stateValueChanged }.subscribe(app) { change ->
            lock.withLock {
                if (showering && change.new.isOn) {
                    endShower("$bathroom motion was detected after the shower started")
                } else {
                    evaluate()
                }
            }
        }
        presence.stateChanges().filter { it.stateValueChanged }.subscribe(app) {
            lock.withLock {
                if (presence.state.isOff) {
                    cancelConfirmation()
                    if (showering) endShower("$bathroom became unoccupied") else publish("$bathroom became unoccupied")
                } else {
                    evaluate()
                    publish("$bathroom became occupied")
                }
            }
        }
        lock.withLock {
            evaluate()
            publish("$bathroom shower detection started")
        }
    }

    suspend fun stop() = lock.withLock {
        cancelConfirmation()
        showerStart = null
        publish("$bathroom shower detection stopped")
    }

    private fun evaluate() {
        if (showering) return
        // Presence without motion can mean the person is standing still in the shower.
        if (!(presence.state.isOn && motionSensors.all { it.state.isOff })) return cancelConfirmation()
        if (confirmation != null) return

        log.info("{} has presence with no shower motion. Confirming shower state in {}", bathroom, CONFIRMATION_DELAY)
        confirmation = app.launch {
            delay(CONFIRMATION_DELAY)
            lock.withLock {
                ensureActive()
                confirmation = null
                if (showering || presence.state.isOff || motionSensors.any { it.state.isOn }) {
                    publish("$bathroom shower confirmation was cancelled")
                } else {
                    log.info("{} shower confirmed after {}", bathroom, CONFIRMATION_DELAY)
                    showerStart = home.clock.now()
                    publish("$bathroom showering was detected")
                }
            }
        }
    }

    private fun endShower(reason: String) {
        val duration = showerStart?.let { home.clock.now() - it } ?: Duration.ZERO
        log.info("{} shower ended after {}. Reason: {}", bathroom, duration, reason)
        cancelConfirmation()
        showerStart = null
        publish("$bathroom shower ended", duration)
    }

    private fun publish(reason: String, endedShowerDuration: Duration? = null) {
        val status = when {
            showering -> BathroomState.Showering
            presence.state.isOn -> BathroomState.Occupied
            else -> BathroomState.Unoccupied
        }
        home.bathroomStatus.set(BathroomStatusChange(bathroom, status, reason, endedShowerDuration))
    }

    private fun cancelConfirmation() {
        confirmation?.cancel()
        confirmation = null
    }
}
