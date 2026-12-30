package io.github.qin_guan.homer

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.NotifyServices
import kotlinx.serialization.json.JsonElement

/** Notifies Qin's phone, which replaced the S26 Ultra that the NetDaemon apps used. */
suspend fun HearthApp.notifyQin(message: String, title: String? = null, data: JsonElement? = null): Unit =
    NotifyServices(hearth).mobileAppQinsIphone18ProMax(message, title, data = data)
