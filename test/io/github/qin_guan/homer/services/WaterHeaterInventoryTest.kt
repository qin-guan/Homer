package io.github.qin_guan.homer.services

import io.github.qin_guan.homer.services.WaterHeaterInventory.Companion.CapacityMinutes
import io.github.qin_guan.homer.services.WaterHeaterInventory.Companion.TargetMinutes
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class WaterHeaterInventoryTest {
    private var now = Instant.parse("2026-01-01T12:00:00Z")
    private val inventory = WaterHeaterInventory(object : Clock {
        override fun now() = now
    })

    private fun tick(after: Duration, heaterOn: Boolean = false, showering: Boolean = false) {
        now += after
        inventory.tick(heaterOn, showering)
    }

    @Test
    fun `heating fills the tank up to capacity`() {
        tick(5.minutes, heaterOn = true)
        assertEquals(TargetMinutes + 5, inventory.stateOfChargeMinutes, 1e-9)
        tick(20.minutes, heaterOn = true)
        assertEquals(CapacityMinutes, inventory.stateOfChargeMinutes, 1e-9)
    }

    @Test
    fun `showers drain the tank and an idle tank leaks`() {
        tick(10.minutes, showering = true)
        assertEquals(TargetMinutes - 10 - 0.08, inventory.stateOfChargeMinutes, 1e-9)
        tick(20.minutes)
        assertEquals(TargetMinutes - 10 - 0.08 - 0.16, inventory.stateOfChargeMinutes, 1e-9)
    }

    @Test
    fun `a long pause counts as at most half an hour`() {
        tick(5.hours, heaterOn = true)
        assertEquals(CapacityMinutes, inventory.stateOfChargeMinutes, 1e-9)
        // Five hours of shower would drain 300 minutes; only half an hour counts, which is enough to empty it.
        tick(5.hours, showering = true)
        assertEquals(0.0, inventory.stateOfChargeMinutes, 1e-9)
        inventory.applyDelta(CapacityMinutes)
        tick(5.hours, showering = true, heaterOn = true)
        assertEquals(CapacityMinutes - 30 * 1.0 + 30, inventory.stateOfChargeMinutes, 1e-9)
    }

    @Test
    fun `the tank never goes below empty`() {
        inventory.applyDelta(-100.0)
        assertEquals(0.0, inventory.stateOfChargeMinutes)
    }

    @Test
    fun `the night lockout runs from half past midnight to half past five`() {
        assertFalse(inventory.isNightLockout(LocalTime.of(0, 29)))
        assertTrue(inventory.isNightLockout(LocalTime.of(0, 30)))
        assertTrue(inventory.isNightLockout(LocalTime.of(5, 29)))
        assertFalse(inventory.isNightLockout(LocalTime.of(5, 30)))
    }
}
