package io.github.qin_guan.homer.apps.notify

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.notifyQin

fun HearthApp.frontDoor() {
    Entities(hearth).binarySensor.frontDoorContact.stateChanges().subscribe {
        notifyQin("Front door was ${if (it.new.isOn) "opened" else "closed"}")
    }
}
