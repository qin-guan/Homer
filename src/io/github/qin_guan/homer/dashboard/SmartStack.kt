package io.github.qin_guan.homer.dashboard

import io.github.qin_guan.homer.isBetween
import io.github.qin_guan.homer.services.BathroomState
import io.github.qin_guan.homer.services.WaterHeaterInventory
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Cards with the same score are shown in this order. */
enum class CardKind {
    Rain,
    Bus,
    Bathroom,
    WaterHeater,
    Laundry,
    Dishwasher,
    LeftOn,
    Climate,
    ClimateSuggestion,
    FrontDoor,
    Energy,
    Bedtime,
    NowPlaying,
    Maintenance,
    Dehumidifier,
    Arrival,
    Forecast,
}

/** @property cells Grid cells covered on a 4 × 2 page: small 1 × 1, medium 2 × 1, large 2 × 2. */
enum class CardSize(val cells: Int) { Small(1), Medium(2), Large(4) }

data class SmartCard(
    /** Identifies this occurrence of the card, so dismissing it does not hide the next one. */
    val key: String,
    val kind: CardKind,
    /** Relevance from 0 to 100. Cards below [SmartStack.MINIMUM_SCORE] are not shown. */
    val score: Int,
    val size: CardSize,
    /** Why the card is surfaced now, shown as a caption. */
    val reason: String? = null,
    /** Entity IDs the card is about, such as the devices a "left on" card offers to turn off. */
    val subjects: List<String> = emptyList(),
    /** When set, the card can be dismissed, and stays hidden for this long. */
    val dismissFor: Duration? = null,
)

data class CardPage(val cards: List<SmartCard>)

/**
 * Ranks dashboard cards by how relevant they are right now, in the spirit of the watchOS Smart Stack: each rule looks
 * at the home snapshot (time, weather, presence, devices) and scores its card. The most relevant card is shown large,
 * the rest are packed onto pages of a 4 × 2 grid.
 */
object SmartStack {
    const val MINIMUM_SCORE = 10
    const val PAGE_CELLS = 8
    const val MAX_PAGES = 3

    const val LIVING_ROOM = "living"
    const val DINING_ROOM = "dining"
    const val KITCHEN = "kitchen"
    const val BALCONY = "balcony"

    private val COMMON_AREAS = setOf(LIVING_ROOM, DINING_ROOM, KITCHEN, BALCONY)
    private val IDLE_BEFORE_LEFT_ON = 10.minutes

    private val CAN_BE_LARGE =
        CardKind.entries.toSet() - setOf(CardKind.Maintenance, CardKind.Dehumidifier, CardKind.Arrival)

    private val CAN_BE_SMALL = setOf(
        CardKind.Bus, CardKind.Bathroom, CardKind.WaterHeater, CardKind.Laundry, CardKind.Dishwasher, CardKind.Climate,
        CardKind.FrontDoor, CardKind.Energy, CardKind.Maintenance, CardKind.Dehumidifier, CardKind.Arrival,
    )

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm")
    private val SECOND = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    private val TIME = DateTimeFormatter.ofPattern("HHmm")

    fun build(home: HomeSnapshot, dismissed: Set<String>): List<CardPage> = pack(rank(home, dismissed))

    /** Every card worth showing, most relevant first, at its preferred size. */
    fun rank(home: HomeSnapshot, dismissed: Set<String>): List<SmartCard> {
        // The bedtime card already offers to switch off the common areas, so "left on" only lists what's left.
        val bedtime = bedtime(home)
        val leftOn = leftOn(home, bedtime?.subjects.orEmpty())

        // The aircon card adds nothing when another card already offers to turn every running aircon off.
        val offered = leftOn?.subjects.orEmpty() + bedtime?.subjects.orEmpty()
        val climate = climate(home)?.takeUnless { it.kind == CardKind.Climate && offered.containsAll(it.subjects) }

        return listOfNotNull(
            rain(home),
            bus(home),
            bathroom(home),
            waterHeater(home),
            appliance(home, ApplianceKind.WashingMachine),
            appliance(home, ApplianceKind.Dishwasher),
            leftOn,
            climate,
            frontDoor(home),
            energy(home),
            bedtime,
            nowPlaying(home),
            maintenance(home),
            dehumidifier(home),
            arrival(home),
            forecast(home),
        )
            .filter { it.score >= MINIMUM_SCORE && it.key !in dismissed }
            .sortedWith(compareByDescending<SmartCard> { it.score }.thenBy { it.kind })
    }

    /**
     * Lays cards out on pages of [PAGE_CELLS] cells. The top card grows to large. Each card goes on the first page
     * with room for it, shrinking to small if that is all the room left, so a gap near the top is filled by a later,
     * smaller card rather than pushing everything down. Spare cells then let cards grow back. Large cards go first on
     * each page so CSS grid dense packing always finds them a 2 × 2 slot.
     */
    fun pack(ranked: List<SmartCard>): List<CardPage> {
        val pages = mutableListOf<MutableList<SmartCard>>()
        ranked.forEachIndexed { i, card ->
            val size = if (i == 0 && card.kind in CAN_BE_LARGE) CardSize.Large else card.size
            for (page in pages) {
                val fitted = fit(card.kind, size, page.freeCells) ?: continue
                page += card.copy(size = fitted)
                return@forEachIndexed
            }
            if (pages.size < MAX_PAGES) pages += mutableListOf(card.copy(size = size))
        }

        pages.forEach(::growIntoSpareCells)
        return pages.map { page -> CardPage(page.sortedByDescending { it.size == CardSize.Large }) }
    }

    private val List<SmartCard>.freeCells: Int get() = PAGE_CELLS - sumOf { it.size.cells }

    private fun fit(kind: CardKind, size: CardSize, free: Int): CardSize? = when {
        size.cells <= free -> size
        free >= 1 && size == CardSize.Medium && kind in CAN_BE_SMALL -> CardSize.Small
        else -> null
    }

    private fun growIntoSpareCells(page: MutableList<SmartCard>) {
        do {
            var grew = false
            for ((i, card) in page.withIndex()) {
                val larger = when (card.size) {
                    CardSize.Small -> CardSize.Medium

                    CardSize.Medium -> CardSize.Large.takeIf {
                        card.kind in CAN_BE_LARGE && page.count { it.size == CardSize.Large } < 2
                    }

                    CardSize.Large -> null
                } ?: continue
                if (larger.cells - card.size.cells > page.freeCells) continue
                page[i] = card.copy(size = larger)
                grew = true
            }
        } while (grew)
    }

    private fun HomeSnapshot.isBetween(fromHour: Int, fromMinute: Int, toHour: Int, toMinute: Int): Boolean = now.toLocalTime().isBetween(LocalTime.of(fromHour, fromMinute), LocalTime.of(toHour, toMinute))

    private fun rain(home: HomeSnapshot): SmartCard? {
        val weather = home.weather ?: return null
        val chance = weather.rainChanceWithin(home.now, 2.hours)
        val relevance = when {
            weather.isRaining -> 66
            chance >= 70 -> 72
            chance >= 55 -> 58
            chance >= 40 -> 34
            else -> return null
        }
        val reason = if (weather.isRaining) "正在下雨" else "两小时内降雨概率 $chance%"
        val score = relevance + if (home.blinds.anyOpen) 16 else -20
        return SmartCard("rain", CardKind.Rain, score, CardSize.Medium, reason)
    }

    private fun bus(home: HomeSnapshot): SmartCard? {
        val next = home.buses.flatMap { it.arrivals }.map { it.at }.filter { it >= home.now - 1.minutes }.minOrNull()
            ?: return null

        var score = 24
        var reason: String? = null

        val weekday = home.now.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        if (weekday && home.isBetween(6, 15, 9, 30)) {
            score += 42
            reason = "上学上班时间"
        } else if (home.isBetween(7, 30, 10, 30)) {
            score += 14
        }

        val doorChanged = home.frontDoor.lastChanged
        if (home.hallwayOccupied) {
            score += 30
            reason = "有人在玄关"
        } else if (doorChanged != null && home.now since doorChanged <= 3.minutes) {
            score += 18
            reason = "前门刚开过"
        }

        if (next since home.now in 2.minutes..9.minutes) score += 4

        return SmartCard("bus", CardKind.Bus, score.coerceAtMost(96), CardSize.Medium, reason)
    }

    private fun bathroom(home: HomeSnapshot): SmartCard? {
        if (home.bathrooms.isEmpty()) return null
        home.bathrooms.find { it.state == BathroomState.Showering }?.let {
            return SmartCard("bathroom", CardKind.Bathroom, 60, CardSize.Medium, "${it.name}有人在洗澡")
        }
        val score = if (home.bathrooms.any { it.state == BathroomState.Occupied }) 34 else 14
        return SmartCard("bathroom", CardKind.Bathroom, score, CardSize.Small)
    }

    private fun waterHeater(home: HomeSnapshot): SmartCard {
        fun card(score: Int, size: CardSize, reason: String? = null) = SmartCard("water-heater", CardKind.WaterHeater, score, size, reason)

        val inventory = home.waterHeater.inventoryMinutes
        return when {
            home.waterHeater.on -> card(74, CardSize.Medium)
            inventory < WaterHeaterInventory.RunoutFloorMinutes -> card(56, CardSize.Medium, "热水快用完了")
            home.isBetween(17, 30, 23, 0) && inventory < 8 -> card(46, CardSize.Medium, "洗澡高峰前热水偏少")
            else -> card(16, CardSize.Small)
        }
    }

    private fun appliance(home: HomeSnapshot, kind: ApplianceKind): SmartCard? {
        val appliance = home.appliances.find { it.kind == kind } ?: return null
        val washer = kind == ApplianceKind.WashingMachine
        val cardKind = if (washer) CardKind.Laundry else CardKind.Dishwasher
        val key = if (washer) "laundry" else "dishes"

        val finishedAt = appliance.finishedAt
        if (appliance.status == ApplianceStatus.Finished && finishedAt != null) {
            val since = home.now since finishedAt
            if (since > 3.hours) return null
            val fresh = since <= 1.hours
            return SmartCard(
                key = "$key-done:${MINUTE.format(finishedAt)}",
                kind = cardKind,
                score = if (washer) (if (fresh) 86 else 70) else (if (fresh) 58 else 44),
                size = CardSize.Medium,
                reason = if (washer) "洗衣机已停止" else "洗碗机已停止",
                dismissFor = 4.hours,
            )
        }

        if (appliance.status != ApplianceStatus.Running) return null
        return SmartCard(key, cardKind, if (washer) 42 else 26, if (washer) CardSize.Medium else CardSize.Small)
    }

    private fun leftOn(home: HomeSnapshot, offeredElsewhere: List<String>): SmartCard? {
        val nobodyHome = home.nobodyHome
        val devices = home.devices.filter {
            it.on && it.entityId !in offeredElsewhere && (nobodyHome || idleInEmptyRoom(home, it))
        }
        if (devices.isEmpty()) return null

        val rooms = devices.mapNotNull { home.room(it.roomId)?.name }.distinct().take(2)
        val ids = devices.map { it.entityId }.sorted()
        return SmartCard(
            key = "left-on:${ids.joinToString(",")}",
            kind = CardKind.LeftOn,
            score = if (nobodyHome) 92 else (64 + 3 * devices.size).coerceAtMost(78),
            size = CardSize.Medium,
            reason = if (nobodyHome) "家里没人" else "${rooms.joinToString("、")}没人",
            subjects = ids,
            dismissFor = 1.hours,
        )
    }

    private fun idleInEmptyRoom(home: HomeSnapshot, device: DeviceInfo): Boolean {
        val room = home.room(device.roomId) ?: return false
        val vacantSince = room.vacantSince
        if (room.occupied || vacantSince == null) return false

        // Bedrooms are cooled before bed with nobody in them yet; that's not forgetting to turn the aircon off.
        if (device.kind == DeviceKind.Aircon && device.roomId !in COMMON_AREAS && home.isBetween(19, 0, 2, 0)) {
            return false
        }

        return home.now since vacantSince >= IDLE_BEFORE_LEFT_ON &&
            (device.onSince == null || home.now since device.onSince >= IDLE_BEFORE_LEFT_ON)
    }

    private fun climate(home: HomeSnapshot): SmartCard? {
        val aircons = home.devices.filter { it.kind == DeviceKind.Aircon }
        val running = aircons.filter { it.on }
        if (running.isNotEmpty()) {
            return SmartCard(
                key = "climate",
                kind = CardKind.Climate,
                score = 28 + 4 * running.size,
                size = CardSize.Medium,
                subjects = running.map { it.entityId },
            )
        }

        val temperature = home.indoor.temperature ?: return null
        val occupied = home.room(LIVING_ROOM)?.occupied == true
        if (!occupied || temperature < 29.5 || !home.isBetween(9, 0, 23, 30)) return null
        return SmartCard(
            key = "climate-suggestion",
            kind = CardKind.ClimateSuggestion,
            score = 52,
            size = CardSize.Medium,
            reason = "客厅 ${Format.temperature(temperature)}，有人在",
            subjects = aircons.filter { it.roomId == LIVING_ROOM }.map { it.entityId },
            dismissFor = 2.hours,
        )
    }

    private fun frontDoor(home: HomeSnapshot): SmartCard? {
        val changed = home.frontDoor.lastChanged ?: return null
        val since = home.now since changed
        return when {
            home.frontDoor.open && since >= 1.minutes ->
                SmartCard("door-open", CardKind.FrontDoor, 90, CardSize.Medium, "前门没关")

            home.frontDoor.open -> SmartCard("door-opening", CardKind.FrontDoor, 45, CardSize.Small)

            since <= 5.minutes -> SmartCard(
                "door:${SECOND.format(changed)}",
                CardKind.FrontDoor,
                40,
                CardSize.Small,
                dismissFor = 10.minutes,
            )

            else -> null
        }
    }

    private fun energy(home: HomeSnapshot): SmartCard {
        val watts = home.energy.totalWatts
        return when {
            watts >= 3500 -> SmartCard("energy", CardKind.Energy, 60, CardSize.Medium, "用电量偏高")
            watts >= 2000 -> SmartCard("energy", CardKind.Energy, 28, CardSize.Medium)
            else -> SmartCard("energy", CardKind.Energy, 12, CardSize.Small)
        }
    }

    private fun bedtime(home: HomeSnapshot): SmartCard? {
        if (!home.isBetween(22, 30, 2, 0)) return null
        val on = home.devices.filter { it.on && it.roomId in COMMON_AREAS }
        if (on.isEmpty()) return null

        val late = if (home.isBetween(23, 30, 2, 0)) 66 else 50
        return SmartCard(
            // One card per night, also after midnight.
            key = "bedtime:${DAY.format(home.now - 6.hours)}",
            kind = CardKind.Bedtime,
            score = if (home.room(LIVING_ROOM)?.occupied == true) late - 14 else late,
            size = CardSize.Medium,
            reason = "公共区域还有 ${on.size} 个设备开着",
            subjects = on.map { it.entityId }.sorted(),
            dismissFor = 45.minutes,
        )
    }

    private fun nowPlaying(home: HomeSnapshot): SmartCard? {
        val media = home.media?.takeIf { it.title != null } ?: return null
        return when {
            media.isPlaying -> SmartCard("media", CardKind.NowPlaying, 54, CardSize.Medium)
            media.state == "paused" -> SmartCard("media", CardKind.NowPlaying, 18, CardSize.Medium)
            else -> null
        }
    }

    private fun maintenance(home: HomeSnapshot): SmartCard? {
        if (home.lowBatteries.isEmpty()) return null
        val key = home.lowBatteries.map { it.name }.sorted().joinToString(",")
        return SmartCard("maintenance:$key", CardKind.Maintenance, 15, CardSize.Small, dismissFor = 1.days)
    }

    private fun dehumidifier(home: HomeSnapshot): SmartCard? {
        val at = home.dehumidifierTankFullAt?.takeIf { home.now since it <= 12.hours } ?: return null
        return SmartCard(
            "dehumidifier:${MINUTE.format(at)}",
            CardKind.Dehumidifier,
            56,
            CardSize.Small,
            "除湿机已停机",
            dismissFor = 12.hours,
        )
    }

    private fun arrival(home: HomeSnapshot): SmartCard? {
        // Up to a minute ahead, because the snapshot's time is truncated to the minute.
        val arrivals = home.people.filter {
            it.home && it.since != null && home.now since it.since in (-1).minutes..10.minutes
        }
        if (arrivals.isEmpty()) return null
        return SmartCard(
            key = "arrival:" + arrivals.joinToString(",") { "${it.id}@${TIME.format(it.since)}" },
            kind = CardKind.Arrival,
            score = 46,
            size = CardSize.Small,
            subjects = arrivals.map { it.id },
            dismissFor = 15.minutes,
        )
    }

    private fun forecast(home: HomeSnapshot): SmartCard? {
        if (home.weather?.hours.isNullOrEmpty()) return null
        return SmartCard("forecast", CardKind.Forecast, if (home.isBetween(6, 0, 9, 30)) 40 else 20, CardSize.Medium)
    }
}
