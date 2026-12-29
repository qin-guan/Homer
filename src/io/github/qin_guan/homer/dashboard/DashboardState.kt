package io.github.qin_guan.homer.dashboard

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Instant

data class DashboardView(val home: HomeSnapshot, val pages: List<CardPage>)

/**
 * The dashboard's current view, read by every open dashboard. Also holds dismissed cards, so dismissing one on the
 * living room screen hides it everywhere.
 */
class DashboardState(private val clock: Clock) {
    private val lock = Any()
    private val dismissedUntil = mutableMapOf<String, Instant>()
    private val _view = MutableStateFlow<DashboardView?>(null)

    /** The latest view, or null until Home Assistant has been read once. Open dashboards collect this. */
    val view: StateFlow<DashboardView?> = _view.asStateFlow()

    /** Whether any dashboard is open, so feeds that poll external APIs only run while someone can see them. */
    val hasViewers: Flow<Boolean> = _view.subscriptionCount.map { it > 0 }.distinctUntilChanged()

    fun publish(home: HomeSnapshot): Unit = synchronized(lock) { rebuild(home) }

    /**
     * Hides a card that is showing for as long as it asks to be. The key comes from a browser, so anything that is
     * not a dismissible card right now is ignored.
     *
     * @return Whether there was such a card.
     */
    fun dismiss(key: String): Boolean = synchronized(lock) {
        val current = _view.value ?: return false
        val card = current.pages.flatMap { it.cards }.find { it.key == key } ?: return false
        dismissedUntil[key] = clock.now() + (card.dismissFor ?: return false)
        rebuild(current.home)
        true
    }

    private fun rebuild(home: HomeSnapshot) {
        val now = clock.now()
        dismissedUntil.values.removeIf { it <= now }
        // A StateFlow does not emit a view equal to the last one.
        _view.value = DashboardView(home, SmartStack.build(home, dismissedUntil.keys))
    }
}
