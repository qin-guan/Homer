package io.github.qin_guan.homer.services

/** A command for some of the three balcony blinds, by index. */
sealed interface BlindCommand {
    val blinds: List<Int>

    data class Up(override val blinds: List<Int>) : BlindCommand
    data class Down(override val blinds: List<Int>) : BlindCommand
    data class Stop(override val blinds: List<Int>) : BlindCommand
    data class Calibrate(override val blinds: List<Int>) : BlindCommand

    /** [position] runs from 0 (fully up) to 3 (fully down). */
    data class GoTo(override val blinds: List<Int>, val position: Double) : BlindCommand
}

enum class LivingRoomRemoteCommand { Dyson }
