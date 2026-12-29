@file:OptIn(HearthInternalApi::class, ExperimentalCoroutinesApi::class)

package io.github.qin_guan.hearth.test

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.hearth.HearthInternalApi
import io.github.qin_guan.hearth.hearth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Runs automations against a [FakeHomeAssistant] in virtual time: delays, schedules and
 * `for:`-style Flow operators complete instantly when time is advanced.
 *
 * ```kotlin
 * @Test
 * fun `motion turns the light on`() = runHearthTest(
 *     configure = { app("motion") { motionLights() } },
 *     given = { setState("binary_sensor.motion", "off") },
 * ) {
 *     ha.setState("binary_sensor.motion", "on")
 *     runCurrent()
 *     assertServiceCalled("light", "turn_on", "light.hallway")
 * }
 * ```
 *
 * @param configure Registers the apps under test. Connection settings are preset.
 * @param given Sets up Home Assistant before any app starts.
 * @param start The wall-clock time at which the test begins.
 * @param timeZone Overrides the zone in which schedules interpret times of day. By default
 *   it is the `time_zone` of the fake's [FakeHomeAssistant.config], which is UTC.
 *   it is the `time_zone` of the fake's [FakeHomeAssistant.config], which is UTC.
 * @param timeout Real-time limit of the whole test.
 * @param block The test. Hearth is started and apps have run until their first suspension.
 */
public fun runHearthTest(
    configure: HearthBuilder.() -> Unit = {},
    given: FakeHomeAssistant.() -> Unit = {},
    start: Instant = Instant.parse("2026-01-01T12:00:00Z"),
    timeZone: ZoneId? = null,
    timeout: Duration = 60.seconds,
    block: suspend HearthTestScope.() -> Unit,
): Unit {
    runTest(timeout = timeout) {
        val clock = virtualClock(start)
        val ha = FakeHomeAssistant(clock).apply(given)
        val hearth = hearth {
            transport = ha
            dispatcher = StandardTestDispatcher(testScheduler)
            this.clock = clock
            this.timeZone = timeZone
            configure()
        }
        try {
            hearth.start()
            runCurrent()
            HearthTestScope(this, ha, hearth, clock).block()
        } finally {
            hearth.stop()
        }
    }
}

/** A wall clock that follows the test's virtual time. */
private fun TestScope.virtualClock(start: Instant): Clock = object : Clock {
    override fun now(): Instant = start + currentTime.milliseconds
}
