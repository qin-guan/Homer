package io.github.qin_guan.homer.services

import io.github.qin_guan.homer.isBetween
import java.time.LocalTime
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.Instant

/**
 * Estimated tank heat inventory in heater-minutes. There is no tank temperature sensor, so this is a first-order
 * model: heating fills it, showers drain it, and standing loss leaks it. Policy in `ShowerHeating` heats a deficit,
 * not "someone is in the bathroom."
 */
class WaterHeaterInventory(private val clock: Clock) {
    private val lock = Any()
    private var lastTick: Instant = clock.now()
    private var charge = TargetMinutes

    /** Estimated usable heat left in the tank, in minutes of element time. */
    val stateOfChargeMinutes: Double get() = synchronized(lock) { charge }

    fun tick(heaterOn: Boolean, showering: Boolean): Unit = synchronized(lock) {
        val now = clock.now()
        // Skip absurd jumps after a clock step or a long pause so one tick cannot empty or fill the tank.
        val elapsed = (now - lastTick).toDouble(DurationUnit.MINUTES).coerceIn(0.0, 30.0)
        lastTick = now
        var next = charge + if (heaterOn) elapsed else -StandingLossPerMinute * elapsed
        if (showering) next -= DrawPerShowerMinute * elapsed
        charge = next.coerceIn(0.0, CapacityMinutes)
    }

    /** Applies the draw that happened before shower detection confirmed the visit. */
    fun applyUndetectedShowerDraw(): Unit = applyDelta(-UndetectedDrawMinutes * DrawPerShowerMinute)

    fun applyDelta(heatMinutes: Double): Unit = synchronized(lock) {
        charge = (charge + heatMinutes).coerceIn(0.0, CapacityMinutes)
    }

    fun isNightLockout(localTime: LocalTime): Boolean = localTime.isBetween(NightLockoutStart, NightLockoutEnd)

    companion object {
        /** Element time that takes the tank from incoming mains to a usable setpoint. */
        const val CapacityMinutes = 20.0

        /** Inventory to hold after a shower cluster or before a typical demand window. */
        const val TargetMinutes = 12.0

        /** Below this, a confirmed shower is allowed to turn the element on so the tank does not run out. */
        const val RunoutFloorMinutes = 4.0

        /** Heat-minutes lost per real minute while the element is off. ~15-20% of capacity over 8 hours in a warm flat. */
        const val StandingLossPerMinute = 0.008

        /** Heat-minutes drained per minute of a confirmed shower. */
        const val DrawPerShowerMinute = 1.0

        /** Shower detection only confirms after several minutes of presence without motion. That water already left. */
        const val UndetectedDrawMinutes = 4.0

        val ClusterGap: Duration = 25.minutes
        val MidShowerHeatDelay: Duration = 90.seconds

        val NightLockoutStart: LocalTime = LocalTime.of(0, 30)
        val NightLockoutEnd: LocalTime = LocalTime.of(5, 30)

        fun recoveryDuration(stateOfChargeMinutes: Double, targetMinutes: Double = TargetMinutes): Duration =
            (targetMinutes - stateOfChargeMinutes).coerceAtLeast(0.0).minutes
    }
}
