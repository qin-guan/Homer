package io.github.qin_guan.homer.dashboard

import io.github.qin_guan.hearth.Hearth
import io.github.qin_guan.hearth.protocol.Target
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import io.github.qin_guan.homer.services.BlindCommand
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.minutes

/**
 * Carries out what a dashboard asks for. Only devices that the dashboard shows can be controlled, and only in the ways
 * it offers, whatever the browser sends.
 */
class DashboardActions(private val hearth: Hearth, private val home: Home) {
    private val entities = Entities(hearth)
    private val snapshot: HomeSnapshot? get() = home.dashboard.view.value?.home

    /**
     * @return Whether the action is allowed and could be carried out right now.
     * @throws Exception if Home Assistant refuses it or cannot be reached.
     */
    suspend fun run(action: DashboardAction): Boolean {
        log.info("Dashboard: {}", action)
        return when (action) {
            is DashboardAction.Toggle -> toggle(action.key)

            is DashboardAction.TurnOnAircon -> turnOnAircon(action.device)

            is DashboardAction.TurnOff -> turnOff(action.devices)

            is DashboardAction.Dismiss -> home.dashboard.dismiss(action.card)

            is DashboardAction.SetLaundryMode -> done {
                entities.inputBoolean.liangYiMoShi.run { if (action.on) turnOn() else turnOff() }
            }

            DashboardAction.MediaPlayPause -> media("media_play_pause")

            DashboardAction.MediaNext -> media("media_next_track")

            is DashboardAction.MoveBlinds -> moveBlinds(action)

            DashboardAction.StopBlinds -> done { home.blindCommands.send(BlindCommand.Stop(ALL_BLINDS)) }

            DashboardAction.CalibrateBlinds -> done { home.blindCommands.send(BlindCommand.Calibrate(ALL_BLINDS)) }

            is DashboardAction.HeatWater -> heatWater(action.minutes)

            DashboardAction.StopWaterHeater -> stopWaterHeater()
        }
    }

    private suspend fun toggle(key: String): Boolean {
        val toggle = snapshot?.quickToggles?.find { it.key == key } ?: return false
        if (toggle.kind != QuickToggleKind.Toggle || !toggle.available) return false
        return call("toggle", toggle.key)
    }

    private suspend fun turnOnAircon(id: String): Boolean {
        val device = snapshot?.devices?.find { it.entityId == id && it.kind == DeviceKind.Aircon } ?: return false
        return call("turn_on", device.entityId)
    }

    private suspend fun turnOff(ids: List<String>): Boolean {
        val devices = snapshot?.devices.orEmpty().filter { it.entityId in ids }
        // A service call takes entities of one domain.
        for ((_, sameDomain) in devices.groupBy { it.entityId.substringBefore('.') }) {
            call("turn_off", *sameDomain.map { it.entityId }.toTypedArray())
        }
        return devices.isNotEmpty()
    }

    private suspend fun media(service: String): Boolean {
        val media = snapshot?.media ?: return false
        return call(service, media.entityId)
    }

    private suspend fun moveBlinds(action: DashboardAction.MoveBlinds): Boolean {
        val blinds = action.blinds.distinct()
        if (blinds.isEmpty() || !ALL_BLINDS.containsAll(blinds)) return false
        return done { home.blindCommands.send(BlindCommand.GoTo(blinds, action.position.coerceIn(0.0, BlindsInfo.CLOSED))) }
    }

    /** Not possible while the controller is disabled: nothing else would turn the heater off again. */
    private suspend fun heatWater(minutes: Int): Boolean {
        val controller = home.waterHeater.controller ?: return false
        if (minutes !in 1..MAX_HEAT_MINUTES) return false
        controller.requestHeating("the dashboard asked for $minutes minutes", minutes.minutes)
        return controller.isHeaterOn // It stays off once the day's budget is used up.
    }

    private suspend fun stopWaterHeater(): Boolean = done {
        val controller = home.waterHeater.controller
        // Releasing does not end a scheduled run, and there is nothing to ask while the controller is disabled.
        if (controller == null || home.waterHeater.runStatus.value.scheduled) {
            entities.switch.waterHeaterSwitch.turnOff()
        } else {
            controller.releaseHeating("it was stopped from the dashboard")
        }
    }

    /** @param entityIds Entities of the same domain. */
    private suspend fun call(service: String, vararg entityIds: String): Boolean = done {
        hearth.callService(entityIds.first().substringBefore('.'), service, target = Target.entities(*entityIds))
    }

    private inline fun done(block: () -> Unit): Boolean {
        block()
        return true
    }

    companion object {
        const val MAX_HEAT_MINUTES = 25

        private val ALL_BLINDS = listOf(0, 1, 2)
        private val log = LoggerFactory.getLogger(DashboardActions::class.java)
    }
}
