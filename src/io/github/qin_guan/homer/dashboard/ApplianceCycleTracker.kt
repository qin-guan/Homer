package io.github.qin_guan.homer.dashboard

import java.time.LocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Follows an appliance's wash cycle from its smart plug's power draw. A cycle starts once the draw stays above
 * [runningWatts] for [startAfter], and finishes once it stays below [idleWatts] for [finishAfter], which has to
 * outlast soaking and drying pauses. "Cycles" shorter than [minimumCycle] are dropped. Not thread-safe.
 */
class ApplianceCycleTracker(
    private val runningWatts: Double,
    private val idleWatts: Double,
    private val startAfter: Duration,
    private val finishAfter: Duration,
    private val minimumCycle: Duration,
) {
    private var aboveSince: LocalDateTime? = null
    private var belowSince: LocalDateTime? = null

    var status = ApplianceStatus.Idle
        private set

    var startedAt: LocalDateTime? = null
        private set

    var finishedAt: LocalDateTime? = null
        private set

    /** @param watts Current draw, or null while the plug is unavailable, which leaves the cycle as it was. */
    fun update(now: LocalDateTime, watts: Double?) {
        when {
            watts == null -> return

            watts >= runningWatts -> {
                belowSince = null
                val since = aboveSince ?: now.also { aboveSince = it }
                if (status != ApplianceStatus.Running && now since since >= startAfter) {
                    status = ApplianceStatus.Running
                    startedAt = since
                    finishedAt = null
                }
            }

            // Standby-ish draw between the thresholds, as in a soak: neither starting nor finishing.
            watts >= idleWatts -> {
                aboveSince = null
                belowSince = null
            }

            else -> {
                aboveSince = null
                val since = belowSince ?: now.also { belowSince = it }
                if (status == ApplianceStatus.Running && now since since >= finishAfter) finish(since)
            }
        }
    }

    private fun finish(at: LocalDateTime) {
        val started = startedAt
        if (started != null && at since started >= minimumCycle) {
            status = ApplianceStatus.Finished
            finishedAt = at
        } else {
            status = ApplianceStatus.Idle
            startedAt = null
        }
    }

    companion object {
        fun washingMachine() = ApplianceCycleTracker(15.0, 4.0, 1.minutes, 5.minutes, 10.minutes)

        fun dishwasher() = ApplianceCycleTracker(15.0, 4.0, 1.minutes, 30.minutes, 20.minutes)
    }
}
