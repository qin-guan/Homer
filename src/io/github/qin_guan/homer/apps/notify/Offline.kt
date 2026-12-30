package io.github.qin_guan.homer.apps.notify

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.EntityState
import io.github.qin_guan.hearth.registry.device
import io.github.qin_guan.homer.notifyQin
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes

private val OFFLINE_DELAY = 1.minutes

private val EntityState?.isOffline: Boolean
    get() = this == null || state.lowercase().let { it == "unknown" || it == "unavailable" }

private class TrackedDevice(val name: String?, val entityIds: List<String>) {
    var reportedOffline = false
    var pendingReport: Job? = null
}

/** Reports devices all of whose entities stay offline for a minute, and when they come back. */
fun HearthApp.offline() {
    val devices = states.entityIds()
        .filter { "brother_dcp" !in it }
        .mapNotNull { id -> entity(id).device?.let { it to id } }
        .groupBy({ it.first.id }, { it.second })
        .map { (id, entityIds) -> TrackedDevice(hearth.registry.device(id)?.name, entityIds) }
    val devicesByEntityId = devices.flatMap { d -> d.entityIds.map { it to d } }.toMap()

    fun TrackedDevice.isOffline() = entityIds.all { states.current(it).isOffline }

    // Guards every device's fields: they change from the subscriber and from the delayed reports.
    val gate = Mutex()

    suspend fun reportOffline(device: TrackedDevice) {
        val self = currentCoroutineContext()[Job]
        val report = gate.withLock {
            // Cancelled or replaced while waiting for the lock.
            if (device.pendingReport !== self) return
            device.pendingReport = null
            if (!device.isOffline()) return
            device.reportedOffline = true
            "Device ${device.name} is offline"
        }
        notifyQin(report)
    }

    suspend fun onDeviceStateChanged(device: TrackedDevice): String? = gate.withLock {
        if (!device.isOffline()) {
            device.pendingReport?.cancel()
            device.pendingReport = null
            if (!device.reportedOffline) return null
            device.reportedOffline = false
            return "Device ${device.name} is back online"
        }
        if (!device.reportedOffline && device.pendingReport == null) {
            device.pendingReport = schedule.runIn(OFFLINE_DELAY) { reportOffline(device) }
        }
        null
    }

    // One subscription for all devices: Hearth fans out every change once per subscription, so one per entity is costly.
    states.changes.subscribe { change ->
        val device = devicesByEntityId[change.entityId] ?: return@subscribe
        // Not awaited, so a slow notification does not hold up the next state changes.
        onDeviceStateChanged(device)?.let { launch { notifyQin(it) } }
    }

    // Launched, so that a failure to notify does not fail the start of the app.
    launch { notifyQin("Registered ${devices.size} devices for offline detection.") }
}
