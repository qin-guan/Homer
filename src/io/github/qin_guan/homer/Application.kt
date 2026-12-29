package io.github.qin_guan.homer

import io.github.qin_guan.hearth.fromEnvironment
import io.github.qin_guan.hearth.hearth
import io.ktor.server.application.*
import io.ktor.server.netty.*

fun main(args: Array<String>) {
    val server = EngineMain.createServer(args)
    try {
        server.start(wait = false)
        house.run()
    } finally {
        server.stop(1_000, 5_000)
    }
}

var house = hearth {
    fromEnvironment()

    restartAppsOnReconnect = true
    cleanupOrphanToggles = true
}

fun Application.module() {
    configureRouting()
}
