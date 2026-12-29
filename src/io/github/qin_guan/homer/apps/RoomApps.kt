package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.bathroom.bathroomLights
import io.github.qin_guan.homer.apps.bathroom.bathroomPresence
import io.github.qin_guan.homer.apps.bathroom.bathroomPresenceMetrics
import io.github.qin_guan.homer.apps.bathroom.bathroomShowerDetection
import io.github.qin_guan.homer.apps.bedroom4.bedroom4AirconFanSpeed
import io.github.qin_guan.homer.apps.bedroom4.bedroom4Lights
import io.github.qin_guan.homer.apps.bedroom4.bedroom4Presence
import io.github.qin_guan.homer.apps.core.homeAssistantEventMetrics
import io.github.qin_guan.homer.apps.core.mqttEntityCleanup
import io.github.qin_guan.homer.apps.core.smartPlugMetrics
import io.github.qin_guan.homer.apps.masterbathroom.masterBathroomLights
import io.github.qin_guan.homer.apps.masterbathroom.masterBathroomPresence
import io.github.qin_guan.homer.apps.masterbathroom.masterBathroomPresenceMetrics
import io.github.qin_guan.homer.apps.masterbathroom.masterBathroomShowerDetection
import io.github.qin_guan.homer.apps.remotes.bedroom4Fan
import io.github.qin_guan.homer.apps.remotes.bedroom4Light

fun HearthBuilder.roomApps(home: Home) {
    app("home-assistant-event-metrics") { homeAssistantEventMetrics() }
    app("mqtt-entity-cleanup") { mqttEntityCleanup() }
    app("smart-plug-metrics") { smartPlugMetrics() }

    app("bathroom-lights") { bathroomLights(home) }
    app("bathroom-presence") { bathroomPresence(home) }
    app("bathroom-presence-metrics") { bathroomPresenceMetrics(home) }
    app("bathroom-shower-detection") { bathroomShowerDetection(home) }

    app("master-bathroom-lights") { masterBathroomLights(home) }
    app("master-bathroom-presence") { masterBathroomPresence(home) }
    app("master-bathroom-presence-metrics") { masterBathroomPresenceMetrics(home) }
    app("master-bathroom-shower-detection") { masterBathroomShowerDetection(home) }

    app("bedroom4-aircon-fan-speed") { bedroom4AirconFanSpeed() }
    app("bedroom4-lights") { bedroom4Lights(home) }
    app("bedroom4-presence") { bedroom4Presence(home) }

    app("bedroom4-fan") { bedroom4Fan() }
    app("bedroom4-light") { bedroom4Light() }
}
