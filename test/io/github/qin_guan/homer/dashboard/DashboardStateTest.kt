@file:OptIn(ExperimentalCoroutinesApi::class)

package io.github.qin_guan.homer.dashboard

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class DashboardStateTest {
    private var now = Instant.parse("2026-01-01T12:00:00Z")
    private val state = DashboardState(object : Clock {
        override fun now() = now
    })

    private fun scenario(name: String) = DemoScenarios.create(name, now)

    private fun shown(kind: CardKind) = state.view.value?.pages.orEmpty().flatMap { it.cards }.find { it.kind == kind }

    @Test
    fun `republishing an identical snapshot does not emit`() = runTest(UnconfinedTestDispatcher()) {
        val views = mutableListOf<DashboardView?>()
        backgroundScope.launch { state.view.toList(views) }

        state.publish(scenario("evening"))
        state.publish(scenario("evening"))

        assertEquals(2, views.size) // The initial null and one view.
    }

    @Test
    fun `dismissing a card hides it for as long as it asked`() {
        state.publish(scenario("rain"))
        val laundry = assertNotNull(shown(CardKind.Laundry))

        assertTrue(state.dismiss(laundry.key))
        assertEquals(null, shown(CardKind.Laundry))

        now += 3.hours
        state.publish(scenario("rain"))
        assertEquals(null, shown(CardKind.Laundry))

        now += 1.hours
        state.publish(scenario("rain"))
        assertNotNull(shown(CardKind.Laundry))
    }

    @Test
    fun `only a dismissible card that is showing can be dismissed`() {
        assertFalse(state.dismiss("rain"))

        state.publish(scenario("rain"))
        val before = state.view.value

        assertFalse(state.dismiss("rain"))
        assertFalse(state.dismiss("nonsense"))
        assertEquals(before, state.view.value)
    }

    @Test
    fun `there are viewers until the last dashboard closes`() = runTest(UnconfinedTestDispatcher()) {
        val watching = mutableListOf<Boolean>()
        backgroundScope.launch { state.hasViewers.toList(watching) }

        val hub = launch { state.view.collect {} }
        val phone = launch { state.view.collect {} }
        hub.cancel()
        phone.cancel()

        assertEquals(listOf(false, true, false), watching)
    }
}
