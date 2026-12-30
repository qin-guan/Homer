package io.github.qin_guan.homer.apps

import io.github.qin_guan.hearth.HearthBuilder
import io.github.qin_guan.hearth.protocol.isAvailable
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.apps.diningtable.diningTableLight
import io.github.qin_guan.homer.apps.diningtable.dysonFan
import io.github.qin_guan.homer.apps.kitchen.kitchenFan
import io.github.qin_guan.homer.apps.kitchen.kitchenLightSwitch
import io.github.qin_guan.homer.apps.kitchen.kitchenLights
import io.github.qin_guan.homer.apps.livingroom.livingRoomFan
import io.github.qin_guan.homer.apps.livingroom.livingRoomGoogleHome
import io.github.qin_guan.homer.apps.livingroom.livingRoomLight
import io.github.qin_guan.homer.apps.livingroom.livingRoomLightSwitch
import io.github.qin_guan.homer.apps.remotes.livingRoomRemote
import io.github.qin_guan.homer.codegen.EventEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

fun HearthBuilder.livingAreaApps(home: Home) {
    app("kitchen-fan") { kitchenFan() }
    app("kitchen-light-switch") { kitchenLightSwitch() }
    app("kitchen-lights") { kitchenLights(home) }
    app("living-room-fan") { livingRoomFan() }
    app("living-room-google-home") { livingRoomGoogleHome(home) }
    app("living-room-light") { livingRoomLight() }
    app("living-room-light-switch") { livingRoomLightSwitch() }
    app("dining-table-light") { diningTableLight() }
    app("dyson-fan") { dysonFan(home) }
    app("living-room-remote") { livingRoomRemote(home) }
}

/**
 * The `event_type` of each button press. An event entity restores its last press when it comes back from
 * unavailable, which must not run the action again, so that and the drop to unavailable are skipped.
 */
internal fun EventEntity.presses(): Flow<String?> = stateValueChanges()
    .filter { it.new.isAvailable && it.old?.state != "unavailable" }
    .map { attributesOf(it.new)?.eventType }
