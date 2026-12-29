package io.github.qin_guan.homer

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.hearth.fromEnvironment
import io.github.qin_guan.hearth.hearth
import io.github.qin_guan.homer.apps.climateApps
import io.github.qin_guan.homer.apps.livingAreaApps
import io.github.qin_guan.homer.apps.roomApps
import io.github.qin_guan.homer.apps.waterHeaterApps
import io.ktor.server.application.*
import io.ktor.server.netty.*

fun main(args: Array<String>) {
    Metrics.start()
    val house = hearth {
        fromEnvironment()

        restartAppsOnReconnect = true
        cleanupOrphanToggles = true

        homerApps(Home(clock))
    }

    val server = EngineMain.createServer(args)
    try {
        server.start(wait = false)
        house.run()
    } finally {
        server.stop(1_000, 5_000)
    }
}

/** Registers every app. */
fun HearthBuilder.homerApps(home: Home) {
    climateApps(home)
    roomApps(home)
    livingAreaApps(home)
    waterHeaterApps(home)
}

fun Application.module() {
    configureRouting()
}
