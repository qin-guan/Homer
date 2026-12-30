@file:OptIn(ExperimentalCoroutinesApi::class)

package io.github.qin_guan.hearth.test

import io.github.qin_guan.hearth.Hearth
import io.github.qin_guan.hearth.protocol.EntityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The receiver of [runHearthTest]. Coroutines launched in it run in virtual time. */
public class HearthTestScope internal constructor(
    private val testScope: TestScope,
    /** The fake Home Assistant: change states and inspect service calls here. */
    public val ha: FakeHomeAssistant,
    /** The started Hearth instance. */
    public val hearth: Hearth,
    private val clock: Clock,
) : CoroutineScope by testScope {

    /** The current virtual wall-clock time. */
    public val now: Instant get() = clock.now()

    /** Advances virtual time by [duration], running everything due up to and including then. */
    public fun advanceTimeBy(duration: Duration) {
        testScope.advanceTimeBy(duration)
        testScope.runCurrent()
    }

    /** Runs everything due now, such as reactions to a state that was just set. */
    public fun runCurrent() {
        testScope.runCurrent()
    }

    /**
     * Runs until nothing is scheduled. Never returns if an app has a repeating schedule;
     * use [advanceTimeBy] then.
     */
    public fun advanceUntilIdle() {
        testScope.advanceUntilIdle()
    }

    /**
     * Suspends, advancing virtual time as needed, until Hearth sees [entityId] in [state].
     *
     * @throws AssertionError if that does not happen within [timeout] of virtual time.
     */
    public suspend fun awaitState(entityId: String, state: String, timeout: Duration = 1.days): EntityState =
        withTimeoutOrNull(timeout) { hearth.states.stateFlow(entityId).first { it?.state == state } }
            ?: throw AssertionError(
                "$entityId did not become '$state' within $timeout; it is '${ha.state(entityId)?.state}'",
            )

    /** The calls of one service, oldest first. */
    public fun serviceCalls(domain: String, service: String): List<ServiceCall> =
        ha.serviceCalls.filter { it.domain == domain && it.service == service }

    /**
     * Asserts that the service was called, on [entityId] if given.
     *
     * @return The latest matching call, for further assertions on its data.
     */
    public fun assertServiceCalled(domain: String, service: String, entityId: String? = null): ServiceCall =
        matching(domain, service, entityId).lastOrNull() ?: throw AssertionError(
            "Expected a call of ${describe(domain, service, entityId)}, but the calls were " +
                ha.serviceCalls.map { describe(it.domain, it.service, it.entityIds.joinToString().ifEmpty { null }) },
        )

    /** Asserts that the service was not called, on [entityId] if given. */
    public fun assertServiceNotCalled(domain: String, service: String, entityId: String? = null) {
        val calls = matching(domain, service, entityId)
        if (calls.isNotEmpty()) {
            throw AssertionError("Expected no call of ${describe(domain, service, entityId)}, but got $calls")
        }
    }

    private fun matching(domain: String, service: String, entityId: String?): List<ServiceCall> =
        serviceCalls(domain, service).filter { entityId == null || entityId in it.entityIds }

    private fun describe(domain: String, service: String, entityId: String?): String =
        "$domain.$service" + if (entityId != null) " on $entityId" else ""
}
