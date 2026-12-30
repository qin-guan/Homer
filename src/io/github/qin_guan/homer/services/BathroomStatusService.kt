package io.github.qin_guan.homer.services

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

enum class BathroomState { Unoccupied, Occupied, Showering }

enum class BathroomId { Bathroom, MasterBathroom }

/**
 * @property reason Why the status changed, for logging.
 * @property endedShowerDuration How long the shower lasted, when this change ends one.
 */
data class BathroomStatusChange(
    val bathroom: BathroomId,
    val status: BathroomState,
    val reason: String,
    val endedShowerDuration: Duration? = null,
)

/** Bathroom status published by the shower detection apps and read by shower heating and the dashboard. */
class BathroomStatusService(private val clock: Clock = Clock.System) {
    private val lock = Any()
    private val statuses = mutableMapOf<BathroomId, BathroomState>()
    private val changedAt = mutableMapOf<BathroomId, Instant>()
    private val _changes = MutableSharedFlow<BathroomStatusChange>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Status changes from now on. */
    val changes: SharedFlow<BathroomStatusChange> = _changes.asSharedFlow()

    val anyShowering: Boolean
        get() = synchronized(lock) { BathroomState.Showering in statuses.values }

    fun status(bathroom: BathroomId): BathroomState =
        synchronized(lock) { statuses[bathroom] ?: BathroomState.Unoccupied }

    /** When the bathroom got its current status, or null if it never changed. */
    fun since(bathroom: BathroomId): Instant? = synchronized(lock) { changedAt[bathroom] }

    /** Publishes [change], unless the bathroom already has that status. */
    fun set(change: BathroomStatusChange): Unit = synchronized(lock) {
        if (status(change.bathroom) == change.status) return
        statuses[change.bathroom] = change.status
        changedAt[change.bathroom] = clock.now()
        _changes.tryEmit(change)
    }
}
