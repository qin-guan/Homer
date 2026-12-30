package io.github.qin_guan.homer

import io.github.qin_guan.hearth.app.AppState
import io.github.qin_guan.hearth.test.runHearthTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HomerAppsTest {
    @Test
    fun `every app starts against an empty home`() = runHearthTest(
        configure = { homerApps(Home(clock, noRain())) },
    ) {
        assertEquals(emptyMap(), hearth.appStates.value.filterValues { it != AppState.Running })
    }
}
