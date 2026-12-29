package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.aircon.airconMetrics
import io.github.qin_guan.homer.apps.aircon.allAirconSchedule
import io.github.qin_guan.homer.apps.aircon.bedroom3Schedule
import io.github.qin_guan.homer.apps.aircon.bedroom4Schedule
import io.github.qin_guan.homer.apps.aircon.climateEnforcer
import io.github.qin_guan.homer.apps.balcony.blinds
import io.github.qin_guan.homer.apps.balcony.rainyDayBlindsPrompt
import io.github.qin_guan.homer.apps.balcony.rainyNightCloseBlinds
import io.github.qin_guan.homer.apps.notify.frontDoor
import io.github.qin_guan.homer.apps.notify.offline
import io.github.qin_guan.homer.apps.notify.suspiciousAirconUsage

fun HearthBuilder.climateApps(home: Home) {
    app("aircon-metrics") { airconMetrics() }
    app("all-aircon-schedule") { allAirconSchedule() }
    app("bedroom3-schedule") { bedroom3Schedule() }
    app("bedroom4-schedule") { bedroom4Schedule() }
    app("climate-enforcer") { climateEnforcer() }

    app("blinds") { blinds(home) }
    app("rainy-day-blinds-prompt") { rainyDayBlindsPrompt(home) }
    app("rainy-night-close-blinds") { rainyNightCloseBlinds(home) }

    app("front-door") { frontDoor() }
    app("offline") { offline() }
    app("suspicious-aircon-usage") { suspiciousAirconUsage() }
}
