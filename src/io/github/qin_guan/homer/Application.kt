package io.github.qin_guan.homer

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.hearth.fromEnvironment
import io.github.qin_guan.hearth.hearth
import io.github.qin_guan.homer.apps.climateApps
import io.github.qin_guan.homer.apps.dashboardApps
import io.github.qin_guan.homer.apps.livingAreaApps
import io.github.qin_guan.homer.apps.roomApps
import io.github.qin_guan.homer.apps.waterHeaterApps
import io.github.qin_guan.homer.dashboard.DashboardActions
import io.github.qin_guan.homer.dashboard.web.DashboardSource
import io.github.qin_guan.homer.dashboard.web.dashboard
import io.github.qin_guan.homer.services.BusService
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.Application")

private fun setting(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

fun main() {
    Metrics.start()
    val port = setting("PORT")?.toInt() ?: 8080
    // Sample homes, without Home Assistant.
    if (setting("HOMER_DEMO").toBoolean()) {
        log.info("Demo dashboard at http://localhost:{}/?secret=demo&demo=evening", port)
        embeddedServer(Netty, port) { dashboard("demo", DashboardSource.demo()) }.start(wait = true)
        return
    }

    lateinit var home: Home
    val house = hearth {
        fromEnvironment()

        restartAppsOnReconnect = true
        cleanupOrphanToggles = true

        home = Home(clock, buses = setting("DATAMALL_ACCOUNT_KEY")?.let(::BusService))
        homerApps(home)
    }

    val secret = setting("HOMER_DASHBOARD_SECRET")
    if (secret == null) log.warn("The dashboard is off: it needs a HOMER_DASHBOARD_SECRET")
    val server = secret?.let {
        val actions = DashboardActions(house, home)
        embeddedServer(Netty, port) { dashboard(it, DashboardSource.live(home.clock, home.dashboard, actions::run)) }
    }
    try {
        server?.start(wait = false)
        house.run()
    } finally {
        server?.stop(1_000, 5_000)
    }
}

/** Registers every app. */
fun HearthBuilder.homerApps(home: Home) {
    climateApps(home)
    roomApps(home)
    livingAreaApps(home)
    waterHeaterApps(home)
    dashboardApps(home)
}
