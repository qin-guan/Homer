package io.github.qin_guan.homer.dashboard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class SmartStackTest {
    private fun rank(home: HomeSnapshot) = SmartStack.rank(home, emptySet())

    private fun build(home: HomeSnapshot) = SmartStack.build(home, emptySet())

    private fun top(home: HomeSnapshot) = build(home).first().cards.first()

    private fun List<SmartCard>.of(kind: CardKind) = singleOrNull { it.kind == kind }

    @Test
    fun `nobody home with devices on leads with turning them off`() {
        val top = top(DemoScenarios.create("away"))

        assertEquals(CardKind.LeftOn, top.kind)
        assertEquals(CardSize.Large, top.size)
        assertEquals("家里没人", top.reason)
        assertEquals(listOf("climate.daikinap59921", "fan.living_room_kdk", "switch.balcony_lights"), top.subjects)
    }

    @Test
    fun `the aircon card is dropped when another card already offers to turn it off`() {
        assertEquals(null, rank(DemoScenarios.create("away")).of(CardKind.Climate))
    }

    @Test
    fun `rain on the way with blinds open leads`() {
        assertEquals(CardKind.Rain, top(DemoScenarios.create("rain")).kind)
    }

    @Test
    fun `rain matters less once the blinds are closed`() {
        val home = DemoScenarios.create("rain")
        val open = assertNotNull(rank(home).of(CardKind.Rain))
        val closed = assertNotNull(rank(home.copy(blinds = BlindsInfo(listOf(3.0, 3.0, 3.0)))).of(CardKind.Rain))

        assertTrue(closed.score < open.score)
    }

    @Test
    fun `someone in the hallway on a school morning brings up the buses`() {
        val top = top(DemoScenarios.create("morning"))

        assertEquals(CardKind.Bus, top.kind)
        assertEquals("有人在玄关", top.reason)
    }

    @Test
    fun `buses without upcoming arrivals are not shown`() {
        assertEquals(null, rank(DemoScenarios.create("morning").copy(buses = emptyList())).of(CardKind.Bus))
    }

    @Test
    fun `a front door left open is urgent`() {
        val top = top(DemoScenarios.create("hot"))

        assertEquals(CardKind.FrontDoor, top.kind)
        assertEquals(90, top.score)
    }

    @Test
    fun `a hot occupied living room suggests the living room aircon`() {
        val suggestion = assertNotNull(rank(DemoScenarios.create("hot")).of(CardKind.ClimateSuggestion))

        assertEquals("climate.daikinap59921", suggestion.subjects.first())
        assertEquals("客厅 30.4°，有人在", suggestion.reason)
        assertNotNull(suggestion.dismissFor)
    }

    @Test
    fun `bedtime offers the common areas, and left on does not repeat them`() {
        val cards = rank(DemoScenarios.create("bedtime"))
        val bedtime = assertNotNull(cards.of(CardKind.Bedtime))

        assertTrue("light.living_room_kdk" in bedtime.subjects)
        assertFalse("climate.daikinap79207" in bedtime.subjects)
        assertTrue(cards.of(CardKind.LeftOn)?.subjects.orEmpty().none { it in bedtime.subjects })
    }

    @Test
    fun `bedtime is the same card before and after midnight`() {
        val home = DemoScenarios.create("bedtime")
        val later = home.copy(now = home.now + 1.hours)

        assertEquals(rank(home).of(CardKind.Bedtime)?.key, assertNotNull(rank(later).of(CardKind.Bedtime)).key)
    }

    @Test
    fun `a bedroom being cooled before bed is not left on`() {
        val leftOn = rank(DemoScenarios.create("bedtime")).of(CardKind.LeftOn)

        assertFalse("climate.daikinap79207" in leftOn?.subjects.orEmpty())
    }

    @Test
    fun `the same bedroom aircon in the afternoon is left on`() {
        val bedtime = DemoScenarios.create("bedtime")
        val afternoon = bedtime.now.toLocalDate().atTime(15, 0)
        val home = bedtime.copy(
            now = afternoon,
            rooms = bedtime.rooms.map { it.copy(vacantSince = afternoon - 1.hours) },
            devices = bedtime.devices.map { if (it.on) it.copy(onSince = afternoon - 2.hours) else it },
        )

        assertTrue("climate.daikinap79207" in assertNotNull(rank(home).of(CardKind.LeftOn)).subjects)
    }

    @Test
    fun `showering raises the bathroom card`() {
        val evening = assertNotNull(rank(DemoScenarios.create("evening")).of(CardKind.Bathroom))
        val morning = assertNotNull(rank(DemoScenarios.create("morning")).of(CardKind.Bathroom))

        assertTrue(evening.score > morning.score)
        assertEquals("主浴室有人在洗澡", evening.reason)
    }

    @Test
    fun `finished laundry can be dismissed and stays hidden`() {
        val home = DemoScenarios.create("rain")
        val laundry = assertNotNull(rank(home).of(CardKind.Laundry))

        assertNotNull(laundry.dismissFor)
        assertEquals(null, SmartStack.rank(home, setOf(laundry.key)).of(CardKind.Laundry))
    }

    @Test
    fun `finished laundry stops showing after a few hours`() {
        val home = DemoScenarios.create("rain")

        assertEquals(null, rank(home.copy(now = home.now + 4.hours)).of(CardKind.Laundry))
    }

    @Test
    fun `pages always fit the grid`() {
        for (scenario in DemoScenarios.NAMES) {
            val pages = build(DemoScenarios.create(scenario))

            assertTrue(pages.size in 1..SmartStack.MAX_PAGES, scenario)
            for ((cards) in pages) {
                assertTrue(cards.sumOf { it.size.cells } in 1..SmartStack.PAGE_CELLS, scenario)
                assertTrue(cards.count { it.size == CardSize.Large } <= 2, scenario)
                // Large cards first, so CSS dense packing can always give them a 2 × 2 slot.
                assertTrue(cards.dropWhile { it.size == CardSize.Large }.none { it.size == CardSize.Large }, scenario)
            }
            assertEquals(CardSize.Large, pages.first().cards.first().size, scenario)
        }
    }

    @Test
    fun `card keys are unique`() {
        for (scenario in DemoScenarios.NAMES) {
            val keys = build(DemoScenarios.create(scenario)).flatMap { it.cards }.map { it.key }

            assertEquals(keys.distinct(), keys, scenario)
        }
    }

    @Test
    fun `a gap on the first page is filled by a later small card`() {
        val pages = SmartStack.pack(
            listOf(
                SmartCard("rain", CardKind.Rain, 90, CardSize.Medium),
                SmartCard("bus", CardKind.Bus, 80, CardSize.Medium),
                SmartCard("climate", CardKind.Climate, 70, CardSize.Small),
                SmartCard("forecast", CardKind.Forecast, 60, CardSize.Medium),
                SmartCard("maintenance", CardKind.Maintenance, 15, CardSize.Small),
            ),
        )

        // Large + medium + small leave one cell: the forecast can't shrink into it, the battery reminder can.
        assertEquals(listOf("rain", "bus", "climate", "maintenance"), pages[0].cards.map { it.key })
        assertEquals(CardSize.Large, pages[0].cards.first().size)
        assertEquals(listOf("forecast"), pages[1].cards.map { it.key })
    }

    @Test
    fun `a medium card shrinks to fill the last cell`() {
        val page = SmartStack.pack(
            listOf(
                SmartCard("rain", CardKind.Rain, 90, CardSize.Medium),
                SmartCard("bus", CardKind.Bus, 80, CardSize.Medium),
                SmartCard("bathroom", CardKind.Bathroom, 70, CardSize.Small),
                SmartCard("energy", CardKind.Energy, 60, CardSize.Medium),
            ),
        ).single()

        assertEquals(CardSize.Small, page.cards.single { it.key == "energy" }.size)
    }
}
