package io.github.qin_guan.homer.apps.remotes

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.serialization.json.JsonPrimitive

/** Toggles the Bedroom 4 light through its remote whenever the light helper changes. */
suspend fun HearthApp.bedroom4Light() {
    val entities = Entities(hearth)
    entities.inputBoolean.bedroom4Light.stateChanges().subscribe {
        entities.remote.bedroom4Remote.sendCommand(JsonPrimitive("Light Power"), device = "Bedroom 4 Fanco")
    }
}
