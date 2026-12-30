package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.dashboard.smartDashboard

fun HearthBuilder.dashboardApps(home: Home) {
    app("smart-dashboard") { smartDashboard(home) }
}
