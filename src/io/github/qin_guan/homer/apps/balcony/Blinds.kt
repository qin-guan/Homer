package io.github.qin_guan.homer.apps.balcony

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.BlindCommand
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.math.round
import kotlin.time.Clock
import kotlin.time.DurationUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.balcony.Blinds")

private val BLIND_NAMES = listOf("One", "Two", "Three")
private const val REMOTE_DEVICE = "Balcony Blinds"

// Positions run from 0 (fully up) to 3 (fully down), in 30 seconds.
private const val DOWN = 3.0
private const val SPEED = DOWN / 30.0
private val FULL_TRAVEL = 30.seconds
private val TICK = 100.milliseconds
private val SAVE_EVERY = 1.seconds

/**
 * Drives the three balcony blinds from [Home.blindCommands]. The blinds have no position feedback, so each position
 * is estimated from how long the motor has been running and kept in an `input_text` to survive restarts.
 * A new command for a blind cancels what that blind was doing; the other blinds keep moving.
 */
fun HearthApp.blinds(home: Home) {
    val blinds = BalconyBlinds(this, home.clock, Entities(hearth))
    blinds.restorePositions()

    launch {
        // Only this loop touches the map.
        val movements = mutableMapOf<Int, Job>()
        for (command in home.blindCommands) {
            for (blind in command.blinds) {
                if (blind !in BLIND_NAMES.indices) {
                    log.warn("Ignoring {}: there is no blind {}", command, blind)
                    continue
                }
                movements.remove(blind)?.cancel()
                when (command) {
                    // The movement was cancelled above.
                    is BlindCommand.Stop -> launch { blinds.send(blind, "Stop") }
                    is BlindCommand.Up -> movements[blind] = launch { blinds.move(blind, -1, 0.0, stopAtTarget = false) }
                    is BlindCommand.Down -> movements[blind] = launch { blinds.move(blind, 1, DOWN, stopAtTarget = false) }
                    is BlindCommand.GoTo -> movements[blind] = launch { blinds.goTo(blind, command.position) }
                    is BlindCommand.Calibrate -> movements[blind] = launch { blinds.calibrate(blind) }
                }
            }
        }
    }
}

private class BalconyBlinds(private val app: HearthApp, private val clock: Clock, entities: Entities) {
    private val remote = entities.remote.balconyRemote
    private val stateEntity = entities.inputText.balconyBlindsState
    private val midContacts = with(entities.binarySensor) {
        listOf(balconyBlind1MidContactContact, balconyBlind2MidContactContact, balconyBlind3MidContactContact)
    }

    // Shared by up to three movements. Never held across a suspension.
    private val positions = DoubleArray(BLIND_NAMES.size)
    private val saveLock = Mutex()

    fun restorePositions() {
        val saved = try {
            Json.decodeFromString<List<Double>>(stateEntity.state?.state ?: "[]")
        } catch (e: IllegalArgumentException) {
            log.warn("Starting from fully up: cannot read the saved blind positions", e)
            return
        }
        synchronized(positions) { saved.take(positions.size).forEachIndexed { i, p -> positions[i] = p } }
    }

    private fun position(blind: Int) = synchronized(positions) { positions[blind] }

    private fun setPosition(blind: Int, value: Double) = synchronized(positions) { positions[blind] = value }

    suspend fun send(blind: Int, action: String) =
        remote.sendCommand(JsonPrimitive("${BLIND_NAMES[blind]} $action"), REMOTE_DEVICE)

    /** Saves are serialized and snapshot inside the lock, so the last one to write always holds the latest positions. */
    private suspend fun save() = saveLock.withLock {
        val rounded = synchronized(positions) { positions.map { round(it * 10) / 10 } }
        stateEntity.setValue(Json.encodeToString(rounded))
    }

    suspend fun goTo(blind: Int, requested: Double) {
        val target = requested.coerceIn(0.0, DOWN)
        val diff = position(blind) - target
        if (abs(diff) < 0.1) return
        // The remote has no "go to": run the motor, then stop it ourselves.
        move(blind, if (diff > 0) -1 else 1, target, stopAtTarget = true)
    }

    /**
     * Runs the motor in [direction] (-1 is up) until [target] is reached by the clock. Up and Down run into the end
     * stop, where the motor's own limit stops it, so they send no Stop. The position follows the elapsed time, not
     * the count of ticks, so slow ticks do not drift.
     */
    suspend fun move(blind: Int, direction: Int, target: Double, stopAtTarget: Boolean) {
        val from = position(blind)
        send(blind, if (direction < 0) "Up" else "Down")
        val startedAt = clock.now()
        var lastSave = startedAt
        var periodicSave: Job? = null
        try {
            while (true) {
                delay(TICK)
                val now = clock.now()
                val position = from + direction * SPEED * (now - startedAt).toDouble(DurationUnit.SECONDS)
                if ((position - target) * direction >= 0) {
                    setPosition(blind, target)
                    if (stopAtTarget) send(blind, "Stop")
                    return
                }
                setPosition(blind, position)
                if (now - lastSave >= SAVE_EVERY && periodicSave?.isActive != true) {
                    lastSave = now
                    // Saving calls Home Assistant: it must not delay the ticks, nor the Stop at the target.
                    periodicSave = app.launch { save() }
                }
            }
        } finally {
            withContext(NonCancellable) { save() }
        }
    }

    /** Finds the top by running up for longer than a full travel, then the middle by waiting for the contact sensor. */
    suspend fun calibrate(blind: Int) {
        send(blind, "Up")
        delay(FULL_TRAVEL + 5.seconds)
        setPosition(blind, 0.0)
        save()

        val reachedMiddle = withTimeoutOrNull(FULL_TRAVEL) {
            coroutineScope {
                // Subscribed before Down goes out, so a quick contact is not missed.
                val contact = async(start = CoroutineStart.UNDISPATCHED) { midContacts[blind].stateValueChanges().first() }
                send(blind, "Down")
                contact.await()
            }
        } != null

        // Stop wherever it is, also when the contact never came.
        send(blind, "Stop")
        if (reachedMiddle) {
            setPosition(blind, 1.5)
            save()
        }
    }
}
