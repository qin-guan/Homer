package io.github.qin_guan.homer.apps.waterheater

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.BathroomStatusChange
import io.github.qin_guan.homer.services.WaterHeaterControl
import io.github.qin_guan.homer.services.WaterHeaterInventory
import io.github.qin_guan.homer.services.WaterHeaterInventory.Companion.CapacityMinutes
import io.github.qin_guan.homer.services.WaterHeaterInventory.Companion.RunoutFloorMinutes
import io.github.qin_guan.homer.services.WaterHeaterInventory.Companion.TargetMinutes
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.Instant

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.waterheater.ShowerHeating")

private val Duration.inMinutes: Double get() = toDouble(DurationUnit.MINUTES)

/**
 * Decides when the tank should be heated. Showers come from the shower detection apps; every switch change still
 * goes through [WaterHeaterController]. Heating follows a virtual tank inventory: ride stored heat during a shower,
 * top up only if the tank would run out, then recover the deficit after a cluster of showers.
 */
suspend fun HearthApp.showerHeating(home: Home) {
    val policy = ShowerHeatingPolicy(this, home)

    // Everything that can change the decision goes through the policy's one lock.
    home.bathroomStatus.changes.subscribe { policy.onBathroomStatusChanged(it) }
    home.waterHeater.heaterTurnedOff.subscribe { policy.onHeaterTurnedOff() }
    schedule.every(30.seconds) { policy.reevaluate("periodic inventory tick") }
    // Typical demand windows: only pre-position heat when the tank already looks empty.
    schedule.cron("30 6 * * *") { policy.onPreheatWindow("morning") }
    schedule.cron("30 18 * * *") { policy.onPreheatWindow("evening") }

    // Status changes from before the subscription are missed; this reads the current status.
    try {
        policy.reevaluate("the app started")
    } catch (e: Exception) {
        log.error("The first water heater evaluation failed; the periodic tick will retry", e)
    }
}

private class ShowerHeatingPolicy(private val app: HearthApp, private val home: Home) {
    private val inventory = home.waterHeaterInventory
    private val bathrooms = home.bathroomStatus
    private val clock = home.clock
    private val gate = Mutex()

    // Guarded by gate.
    private var midShowerHeatDelay: Job? = null
    private var clusterRecovery: Job? = null
    private var midShowerHeatAllowedAt: Instant? = null
    private var clusterQuietUntil: Instant? = null
    private var postClusterRecoveryDue = false
    private var policyOwnsRun = false

    suspend fun onBathroomStatusChanged(change: BathroomStatusChange) = gate.withLock {
        if (change.status == BathroomState.Showering) {
            inventory.applyUndetectedShowerDraw()
            log.info(
                "{} shower confirmed. Applied {} minutes of undetected draw; SoC is {}",
                change.bathroom,
                WaterHeaterInventory.UndetectedDrawMinutes,
                inventory.stateOfChargeMinutes,
            )

            clusterRecovery?.cancel()
            clusterQuietUntil = null
            postClusterRecoveryDue = false
            scheduleMidShowerHeatDelay()
        }

        if (change.endedShowerDuration != null) startClusterQuietPeriod()

        reevaluateLocked(change.reason)
    }

    suspend fun onHeaterTurnedOff() = gate.withLock {
        policyOwnsRun = false
        reevaluateLocked("the water heater turned off")
    }

    suspend fun reevaluate(reason: String) = gate.withLock { reevaluateLocked(reason) }

    suspend fun onPreheatWindow(window: String) = gate.withLock {
        reevaluateLocked("$window preheat window opened")

        val controller = home.waterHeater.controller ?: return@withLock
        if (bathrooms.anyShowering || inventory.isNightLockout(localTime())) return@withLock

        if (inventory.stateOfChargeMinutes >= RunoutFloorMinutes) {
            log.info(
                "Skipping {} preheat because SoC is {}, above the runout floor of {}",
                window,
                inventory.stateOfChargeMinutes,
                RunoutFloorMinutes,
            )
            return@withLock
        }
        requestDeficit(controller, TargetMinutes, "$window preheat and the tank inventory is below the runout floor")
    }

    private fun localTime() = home.localTime(app.hearth.timeZone)

    private fun scheduleMidShowerHeatDelay() {
        midShowerHeatDelay?.cancel()
        midShowerHeatAllowedAt = clock.now() + WaterHeaterInventory.MidShowerHeatDelay
        midShowerHeatDelay = app.schedule.runIn(WaterHeaterInventory.MidShowerHeatDelay) {
            gate.withLock {
                midShowerHeatDelay = null
                reevaluateLocked("the mid-shower heat delay elapsed")
            }
        }
    }

    private fun startClusterQuietPeriod() {
        clusterRecovery?.cancel()
        clusterQuietUntil = clock.now() + WaterHeaterInventory.ClusterGap
        clusterRecovery = app.schedule.runIn(WaterHeaterInventory.ClusterGap) {
            gate.withLock {
                clusterRecovery = null
                reevaluateLocked("the shower cluster quiet period elapsed")
            }
        }
    }

    private suspend fun reevaluateLocked(reason: String) {
        val controller = home.waterHeater.controller ?: return
        val now = clock.now()
        val showering = bathrooms.anyShowering
        inventory.tick(controller.isHeaterOn, showering)

        if (showering) {
            handleActiveShower(controller, now, reason)
            return
        }

        midShowerHeatAllowedAt = null

        clusterQuietUntil?.let {
            if (it <= now) {
                clusterQuietUntil = null
                postClusterRecoveryDue = true
            }
        }

        if (clusterQuietUntil != null) {
            // Another shower may still arrive. Only heat if the tank would run out before then.
            if (inventory.stateOfChargeMinutes < RunoutFloorMinutes) {
                requestDeficit(
                    controller,
                    RunoutFloorMinutes + WaterHeaterController.MinimumRunDuration.inMinutes,
                    "$reason and SoC is below the runout floor during the cluster quiet period",
                )
                return
            }
            releaseIfPolicyRunReachedTarget(controller, reason)
            return
        }

        if (inventory.isNightLockout(localTime())) {
            postClusterRecoveryDue = false
            if (policyOwnsRun && controller.isHeaterOn) controller.releaseHeating("$reason and night lockout is active")
            return
        }

        if (postClusterRecoveryDue) {
            postClusterRecoveryDue = false
            if (inventory.stateOfChargeMinutes < TargetMinutes &&
                WaterHeaterInventory.recoveryDuration(inventory.stateOfChargeMinutes) >=
                WaterHeaterController.MinimumRunDuration
            ) {
                requestDeficit(controller, TargetMinutes, "$reason and post-cluster recovery is due")
                return
            }
        }

        releaseIfPolicyRunReachedTarget(controller, reason)
    }

    private suspend fun handleActiveShower(controller: WaterHeaterControl, now: Instant, reason: String) {
        if (policyOwnsRun && inventory.stateOfChargeMinutes >= CapacityMinutes && controller.isHeaterOn) {
            controller.releaseHeating("$reason and the estimated tank inventory is full")
            return
        }

        val delayElapsed = midShowerHeatAllowedAt?.let { now >= it } ?: true
        if (inventory.stateOfChargeMinutes < RunoutFloorMinutes && delayElapsed) {
            requestDeficit(
                controller,
                RunoutFloorMinutes + WaterHeaterController.MinimumRunDuration.inMinutes,
                "$reason and a shower is active with SoC below the runout floor",
            )
            return
        }

        releaseIfPolicyRunReachedTarget(controller, reason)
    }

    private suspend fun releaseIfPolicyRunReachedTarget(controller: WaterHeaterControl, reason: String) {
        if (policyOwnsRun && controller.isHeaterOn && inventory.stateOfChargeMinutes >= TargetMinutes) {
            controller.releaseHeating("$reason and the tank is already at the target inventory")
        }
    }

    private suspend fun requestDeficit(controller: WaterHeaterControl, targetMinutes: Double, reason: String) {
        val duration: Duration = WaterHeaterInventory.recoveryDuration(inventory.stateOfChargeMinutes, targetMinutes)
        if (!duration.isPositive()) return

        if (duration < WaterHeaterController.MinimumRunDuration && inventory.stateOfChargeMinutes >= RunoutFloorMinutes) {
            log.info(
                "Skipping heat for {} because the deficit is only {} minutes (SoC {})",
                reason,
                duration.inMinutes,
                inventory.stateOfChargeMinutes,
            )
            return
        }

        log.info(
            "Requesting {} minutes of heat because {}. SoC is {}",
            duration.inMinutes,
            reason,
            inventory.stateOfChargeMinutes,
        )
        controller.requestHeating(reason, duration)
        // Only once the controller took the request: a refused one leaves the run to whoever owned it.
        policyOwnsRun = true
    }
}
