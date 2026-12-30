package io.github.qin_guan.homer.dashboard

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a dashboard can ask for. The page carries these as JSON on its buttons and posts them back, so a value here is
 * whatever a browser sent: [DashboardActions] decides what of it is allowed.
 */
@Serializable
sealed interface DashboardAction {
    /** Flips one of the dock's toggles. */
    @Serializable
    @SerialName("toggle")
    data class Toggle(val key: String) : DashboardAction

    @Serializable
    @SerialName("turn-on-aircon")
    data class TurnOnAircon(val device: String) : DashboardAction

    @Serializable
    @SerialName("turn-off")
    data class TurnOff(val devices: List<String>) : DashboardAction

    @Serializable
    @SerialName("dismiss")
    data class Dismiss(val card: String) : DashboardAction

    @Serializable
    @SerialName("laundry-mode")
    data class SetLaundryMode(val on: Boolean) : DashboardAction

    @Serializable
    @SerialName("media-play-pause")
    data object MediaPlayPause : DashboardAction

    @Serializable
    @SerialName("media-next")
    data object MediaNext : DashboardAction

    /** @property position 0 (fully up) to 3 (fully down). */
    @Serializable
    @SerialName("move-blinds")
    data class MoveBlinds(val blinds: List<Int>, val position: Double) : DashboardAction

    @Serializable
    @SerialName("stop-blinds")
    data object StopBlinds : DashboardAction

    @Serializable
    @SerialName("calibrate-blinds")
    data object CalibrateBlinds : DashboardAction

    @Serializable
    @SerialName("heat-water")
    data class HeatWater(val minutes: Int) : DashboardAction

    @Serializable
    @SerialName("stop-water-heater")
    data object StopWaterHeater : DashboardAction

    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        /** @throws IllegalArgumentException if [json] is not an action. */
        fun decode(json: String): DashboardAction = Json.decodeFromString(serializer(), json)
    }
}
