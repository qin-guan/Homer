package io.github.qin_guan.homer.services

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * How apps turn the water heater on: every run is paid for from the daily budget and paired with a scheduled
 * turn-off. Implemented by the water heater controller app and reached through [WaterHeaterTimerService.controller].
 * Both calls throw if Home Assistant refuses the switch change, leaving no run behind.
 */
interface WaterHeaterControl {
    val isHeaterOn: Boolean

    /**
     * Turns the heater on for up to [duration], or moves the current run's turn-off to match it,
     * within the remaining budget and the maximum run duration.
     */
    suspend fun requestHeating(reason: String, duration: Duration)

    /**
     * Keeps the heater on until [until], outside of the budget and the maximum run duration. Until then
     * [requestHeating] and [releaseHeating] have no effect. Switching the heater off by hand ends it.
     */
    suspend fun heatUntil(reason: String, until: Instant)

    /** Turns the heater off, once the current run has lasted the minimum run duration. */
    suspend fun releaseHeating(reason: String)
}

/**
 * What the controller is doing with the heater, for display.
 *
 * @property turnOffAt When the current run ends, or null if there is none.
 * @property scheduled Whether the current run was asked for with [WaterHeaterControl.heatUntil].
 * @property lastTurnedOnAt When the controller last turned the heater on, since Homer started.
 */
data class WaterHeaterRunStatus(
    val turnOffAt: Instant? = null,
    val scheduled: Boolean = false,
    val lastTurnedOnAt: Instant? = null,
)

/** Connects the water heater controller to the apps that ask it for heat. */
class WaterHeaterTimerService {
    private val _heaterTurnedOff =
        MutableSharedFlow<Unit>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val _runStatus = MutableStateFlow(WaterHeaterRunStatus())

    val runStatus: StateFlow<WaterHeaterRunStatus> = _runStatus.asStateFlow()

    /** For the controller to report what it is doing. */
    fun updateRunStatus(change: (WaterHeaterRunStatus) -> WaterHeaterRunStatus) = _runStatus.update(change)

    @Volatile
    var controller: WaterHeaterControl? = null
        private set

    /** Emits after the controller has handled the heater turning off, outside of the controller's lock. */
    val heaterTurnedOff: SharedFlow<Unit> = _heaterTurnedOff.asSharedFlow()

    @Synchronized
    fun attach(controller: WaterHeaterControl) {
        this.controller = controller
    }

    /** Does nothing if another controller has been attached since. */
    @Synchronized
    fun detach(controller: WaterHeaterControl) {
        if (this.controller === controller) this.controller = null
    }

    fun notifyHeaterTurnedOff() {
        _heaterTurnedOff.tryEmit(Unit)
    }
}
