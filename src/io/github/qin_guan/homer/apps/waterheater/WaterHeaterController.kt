package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.StateChange
import io.github.qin_guan.hearth.protocol.isOff
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.hearth.protocol.newValue
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.WaterHeaterControl
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.math.min
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.Instant

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.waterheater.WaterHeaterController")

/**
 * Owns the water heater switch: every run is paired with a scheduled turn-off and, unless it was asked for with
 * [heatUntil], deducted from a daily budget, and
 * any turn-on that bypasses this is reverted. Other apps request heating through [io.github.qin_guan.homer.services.WaterHeaterTimerService];
 * while this app is not running those requests are ignored.
 *
 * All state is guarded by [mutex], which is not reentrant: only the `...Locked` functions may be called with it
 * held. Switch changes are Home Assistant's to confirm, and its events arrive on their own coroutines, possibly
 * late, so none of them is taken at face value (see [onSwitchChanged]). Operations that change the heater run
 * to completion even if their caller is cancelled, so that a run never ends up half set up.
 */
class WaterHeaterController private constructor(
    private val app: HearthApp,
    private val home: Home,
) : WaterHeaterControl {
    /** The constraint paired with a run: the heater has to be off by [deadline]. */
    private class Run(
        val startedAt: Instant,
        var deadline: Instant,
        /** Not paid for from the budget, and not to be changed by [requestHeating] or [releaseHeating]. */
        val scheduled: Boolean = false,
    ) {
        var turnOff: Job? = null
    }

    private val clock = home.clock
    private val entities = Entities(app.hearth)
    private val heater = entities.switch.waterHeaterSwitch
    private val budgetHelper = entities.inputNumber.waterHeaterMinutesLeft
    private val mutex = Mutex()

    private var run: Run? = null
    private var minutesLeftOverride: Double? = null
    private var budgetWrittenAt: Instant? = null

    /** Set while a failed turn-off is being retried: the heater is on, but no longer budgeted. */
    private var turnOffPending = false

    private var turnedOffAt = Instant.DISTANT_PAST

    /** What we believe the switch is doing, ahead of Home Assistant's confirmation. Only written under [mutex]. */
    @Volatile
    private var heaterOnOverride: Boolean? = null

    override val isHeaterOn: Boolean get() = heaterOnOverride ?: heater.isOn

    override suspend fun requestHeating(reason: String, duration: Duration) = locked { ensureOnLocked(reason, duration) }

    override suspend fun heatUntil(reason: String, until: Instant) = locked {
        val now = clock.now()
        if (until <= now) return@locked
        check(!turnOffPending) { "A failed water heater turn-off is still being retried" }

        val current = run
        if (current != null && current.scheduled && isHeaterOn) {
            if (until > current.deadline) scheduleTurnOffLocked(current, until, reason)
            return@locked
        }

        // Takes over from a budgeted run, which gets back what it did not use.
        val unused = unusedAllocationLocked()
        clearRunLocked()
        refundBudgetLocked(unused)
        log.info("Turning on water heater until {} because {}, outside of the budget", until, reason)
        turnOnLocked(Run(now, until, scheduled = true), reason)
    }

    override suspend fun releaseHeating(reason: String) = locked {
        if (isHeaterOn && run?.scheduled != true) turnOffAfterMinimumRunLocked(reason)
    }

    private suspend fun start() {
        // Mirror Home Assistant's helper locally so budget checks are immediate after service calls.
        budgetHelper.stateChanges().subscribe(app) { mirrorBudget(it) }
        heater.stateValueChanges().subscribe(app) { onSwitchChanged(it) }
        // The daily allowance starts over at midnight.
        app.schedule.cron("0 0 * * *") { resetDailyBudget() }
        // Backstop for switch events that were lost.
        app.schedule.every(ReconcileInterval) { reconcile() }
        app.onStop { stop() }

        locked {
            if (isHeaterOn) {
                log.warn("The water heater was already on when the app started. Turning it off.")
                turnOffLocked("it was already on when the app started without a budgeted turn-off", refund = false)
            }
        }
        home.waterHeater.attach(this)
    }

    /** Turns the heater off, so that it is never left running unbounded, and refunds what it did not use. */
    private suspend fun stop() {
        home.waterHeater.detach(this)
        locked {
            // The retries were cancelled with the app, so this is the last attempt.
            turnOffPending = false
            turnOffLocked("the controller app is stopping", refund = true)
        }
    }

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(NonCancellable) { mutex.withLock { block() } }

    /**
     * Fails a call that Home Assistant does not answer. It is made with the lock held, so waiting forever would also
     * hold up the turn-off. Not a timeout exception, which would pass for the caller being cancelled.
     */
    private suspend fun answered(call: suspend () -> Unit) {
        withTimeoutOrNull(CallTimeout) { call() } ?: throw IOException("Home Assistant did not answer within $CallTimeout")
    }

    private suspend fun onSwitchChanged(change: StateChange) {
        val turnedOff = locked {
            when {
                // Judge by the live state: this event may be older than a turn-off of ours.
                change.new.isOn && heater.state.isOn -> {
                    heaterOnOverride = true
                    revertBypassLocked()
                    false
                }

                change.new.isOff -> {
                    val current = run
                    val changedAt = change.new?.lastChanged
                    if (current != null && changedAt != null && changedAt <= current.startedAt) {
                        log.info("Ignoring a water heater off event from before the current run started")
                        false
                    } else {
                        heaterOnOverride = false
                        turnOffPending = false
                        if (current != null) {
                            val unused = unusedAllocationLocked()
                            clearRunLocked()
                            refundBudgetLocked(unused)
                        }
                        true
                    }
                }

                else -> false
            }
        }
        // Outside the lock: listeners such as shower heating request heating again from this controller.
        if (turnedOff) home.waterHeater.notifyHeaterTurnedOff()
    }

    /** Turns off a heater that is on without a run, once the switch has had time to confirm our last turn-off. */
    private suspend fun reconcile() = locked {
        if (heater.isOn && run == null && clock.now() - turnedOffAt >= CallTimeout) revertBypassLocked()
    }

    /** Any external or manual turn-on must still have a budgeted off constraint. */
    private suspend fun revertBypassLocked() {
        if (turnOffPending || hasActiveConstraint(clock.now())) return
        log.warn("The water heater was turned on without a budgeted turn-off constraint. Turning it off.")
        heaterOnOverride = true
        turnOffLocked("it was turned on without checking the water heater budget", refund = false)
    }

    private suspend fun turnOffAfterMinimumRunLocked(reason: String) {
        val now = clock.now()
        val current = run
        if (current != null && hasActiveConstraint(now)) {
            val minimumTurnOff = current.startedAt + MinimumRunDuration
            if (minimumTurnOff > now) {
                ensureOnLocked("$reason; waiting for the minimum heater run duration", minimumTurnOff - now)
                return
            }
        }
        turnOffLocked(reason, refund = true)
    }

    private suspend fun ensureOnLocked(reason: String, requested: Duration) {
        if (!requested.isPositive()) return
        if (turnOffPending) {
            log.warn("Not heating for {}: a failed turn-off is still being retried", reason)
            return
        }
        if (isHeaterOn && run?.scheduled == true) return

        val now = clock.now()
        if (!isHeaterOn) {
            startRunLocked(reason, requested, now)
            return
        }

        val current = run
        if (current == null || !hasActiveConstraint(now)) {
            turnOffLocked(
                "$reason, but the water heater was already on without a valid budgeted turn-off constraint",
                refund = false,
            )
            if (!isHeaterOn) startRunLocked(reason, requested, clock.now())
            return
        }

        val maxDeadline = current.startedAt + MaxRunDuration
        val desired = applyMinimumRunFloor(current, now, minOf(now + requested, maxDeadline))
        when {
            desired <= now -> turnOffLocked("$reason, but the constrained run has no time left", refund = true)

            desired < current.deadline -> {
                val unused = current.deadline - desired
                scheduleTurnOffLocked(current, desired, "$reason; shortened to match the requested heater duration")
                // Return time to the budget when a newer constraint shortens this run.
                refundBudgetLocked(unused)
            }

            desired > current.deadline -> {
                val extension = allocateBudgetLocked(desired - current.deadline)
                if (extension.isPositive()) {
                    scheduleTurnOffLocked(
                        current,
                        current.deadline + extension,
                        "$reason; extended within the remaining water heater budget",
                    )
                } else {
                    log.info(
                        "Water heater is already on, but no budget remains to extend it for {}. Turn-off stays at {}",
                        reason,
                        current.deadline,
                    )
                }
            }
        }
    }

    private fun applyMinimumRunFloor(current: Run, now: Instant, desired: Instant): Instant {
        val minimum = current.startedAt + MinimumRunDuration
        return if (minimum > now && desired < minimum) minimum else desired
    }

    private suspend fun startRunLocked(reason: String, requested: Duration, now: Instant) {
        // Budget is deducted before the switch is turned on.
        val allocated = allocateBudgetLocked(minOf(requested, MaxRunDuration))
        if (!allocated.isPositive()) {
            log.info("Skipping water heater turn-on for {} because Water Heater Minutes Left is {}", reason, budgetLeft())
            return
        }

        log.info(
            "Turning on water heater for {} minutes because {}. Water Heater Minutes Left is now {}",
            allocated.toDouble(DurationUnit.MINUTES),
            reason,
            budgetLeft(),
        )
        try {
            turnOnLocked(Run(now, now + allocated), reason)
        } catch (e: Exception) {
            refundBudgetLocked(allocated)
            throw e
        }
    }

    /** Turns the heater on with [started] as its constraint, which is dropped again if that fails. */
    private suspend fun turnOnLocked(started: Run, reason: String) {
        run = started
        scheduleTurnOffLocked(started, started.deadline, reason)

        val previous = heaterOnOverride
        heaterOnOverride = true
        try {
            answered { heater.turnOn() }
            home.waterHeater.updateRunStatus { it.copy(lastTurnedOnAt = started.startedAt) }
        } catch (e: Exception) {
            log.error("Turning on the water heater failed. Rolling back the run.", e)
            clearRunLocked()
            heaterOnOverride = previous
            // If the switch did turn on after all, its event finds no constraint and reverts it.
            throw e
        }
    }

    /**
     * Ends the run and turns the heater off. A failed turn-off is retried until it works, and costs the unused
     * allocation: the heater is still drawing power.
     */
    private suspend fun turnOffLocked(reason: String, refund: Boolean) {
        val unused = if (refund) unusedAllocationLocked() else Duration.ZERO
        clearRunLocked()

        if (!isHeaterOn) {
            refundBudgetLocked(unused)
            return
        }
        if (turnOffPending) return

        log.info("Turning off water heater because {}", reason)
        try {
            answered { heater.turnOff() }
            heaterOnOverride = false
            turnedOffAt = clock.now()
            refundBudgetLocked(unused)
        } catch (e: Exception) {
            log.error("Turning off the water heater failed. Retrying every {}.", TurnOffRetryInterval, e)
            turnOffPending = true
            app.launch { retryTurnOff() }
        }
    }

    private suspend fun retryTurnOff() {
        do delay(TurnOffRetryInterval) while (!locked { retryTurnOffLocked() })
    }

    /** Returns whether the retrying is over. */
    private suspend fun retryTurnOffLocked(): Boolean {
        if (!turnOffPending) return true
        if (heater.state.isOff) {
            turnOffPending = false
            heaterOnOverride = false
            return true
        }
        return try {
            answered { heater.turnOff() }
            turnOffPending = false
            heaterOnOverride = false
            true
        } catch (e: Exception) {
            log.warn("Turning off the water heater failed again. Retrying in {}.", TurnOffRetryInterval, e)
            false
        }
    }

    private fun scheduleTurnOffLocked(current: Run, deadline: Instant, reason: String) {
        current.turnOff?.cancel()
        current.deadline = deadline
        home.waterHeater.updateRunStatus { it.copy(turnOffAt = deadline, scheduled = current.scheduled) }
        log.info("Scheduled water heater turn-off at {}. Reason: {}", deadline, reason)
        // This scheduled action is the hard constraint paired with every allowed run. It waits for elapsed time, so
        // that setting the clock back cannot prolong a run.
        current.turnOff = app.schedule.runIn(deadline - clock.now()) { onDeadline(current, deadline) }
    }

    private suspend fun onDeadline(elapsed: Run, deadline: Instant) = locked {
        if (run !== elapsed || elapsed.deadline != deadline) return@locked
        // This job is the one running: forget it, so that ending the run does not cancel it half way.
        elapsed.turnOff = null
        turnOffLocked("the budgeted turn-off constraint elapsed at $deadline", refund = false)
    }

    private fun clearRunLocked() {
        run?.turnOff?.cancel()
        run = null
        home.waterHeater.updateRunStatus { it.copy(turnOffAt = null, scheduled = false) }
    }

    private fun hasActiveConstraint(now: Instant): Boolean = run?.let { it.deadline > now } == true

    private fun unusedAllocationLocked(): Duration =
        run?.takeUnless { it.scheduled }?.let { (it.deadline - clock.now()).coerceAtLeast(Duration.ZERO) } ?: Duration.ZERO

    private suspend fun mirrorBudget(change: StateChange) {
        val minutes = change.newValue ?: return
        locked {
            // Not an echo of a write of ours that was overtaken by a later one.
            val writtenAt = budgetWrittenAt
            if (writtenAt == null || (change.new?.lastUpdated ?: clock.now()) > writtenAt) {
                minutesLeftOverride = minutes.coerceIn(0.0, DailyBudgetMinutes)
            }
        }
    }

    private suspend fun resetDailyBudget() = locked {
        try {
            writeBudgetLocked(DailyBudgetMinutes)
            log.info("Reset Water Heater Minutes Left to {}", DailyBudgetMinutes)
        } catch (e: Exception) {
            log.error("Could not reset Water Heater Minutes Left", e)
        }
    }

    private fun budgetLeft(): Double =
        (minutesLeftOverride ?: budgetHelper.value)?.takeIf { it.isFinite() }?.coerceIn(0.0, DailyBudgetMinutes) ?: 0.0

    /** Records the new budget locally, and in Home Assistant. */
    private suspend fun writeBudgetLocked(minutes: Double) {
        val rounded = Math.round(minutes.coerceIn(0.0, DailyBudgetMinutes) * 100) / 100.0
        minutesLeftOverride = rounded
        budgetWrittenAt = clock.now()
        answered { budgetHelper.setValue(rounded) }
    }

    /** Deducts up to [requested] from the budget. Throws, deducting nothing, if that cannot be recorded. */
    private suspend fun allocateBudgetLocked(requested: Duration): Duration {
        val left = budgetLeft()
        val minutes = min(requested.toDouble(DurationUnit.MINUTES), left)
        if (minutes <= 0) return Duration.ZERO
        val before = minutesLeftOverride
        try {
            writeBudgetLocked(left - minutes)
        } catch (e: Exception) {
            minutesLeftOverride = before
            throw e
        }
        return minutes.minutes
    }

    /** Best effort: a budget that could not be refunded in Home Assistant is still correct locally. */
    private suspend fun refundBudgetLocked(unused: Duration) {
        if (!unused.isPositive()) return
        try {
            writeBudgetLocked(budgetLeft() + unused.toDouble(DurationUnit.MINUTES))
        } catch (e: Exception) {
            log.error("Could not refund {} to Water Heater Minutes Left", unused, e)
        }
    }

    companion object {
        const val DailyBudgetMinutes = 120.0

        /** Anti-short-cycle floor; budget and max runtime still take priority. */
        val MinimumRunDuration: Duration = 7.minutes
        val MaxRunDuration: Duration = 25.minutes

        private val CallTimeout = 10.seconds
        private val TurnOffRetryInterval = 10.seconds
        private val ReconcileInterval = 1.minutes

        suspend fun start(app: HearthApp, home: Home) {
            WaterHeaterController(app, home).start()
        }
    }
}
