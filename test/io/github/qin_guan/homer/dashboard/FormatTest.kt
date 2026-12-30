package io.github.qin_guan.homer.dashboard

import java.time.LocalDateTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FormatTest {
    private val sunday = LocalDateTime.of(2026, 10, 11, 23, 0)

    @Test
    fun `dates and greetings`() {
        assertEquals("10月11日 星期日", Format.date(sunday))
        assertEquals("10月12日 星期一", Format.date(sunday.plusDays(1)))
        assertEquals("夜深了", Format.greeting(sunday))
        assertEquals("早上好", Format.greeting(sunday.withHour(5)))
        assertEquals("晚上好", Format.greeting(sunday.withHour(22)))
    }

    @Test
    fun `durations`() {
        assertEquals("不到 1 分钟", Format.duration(59.seconds))
        assertEquals("2 小时", Format.duration(120.minutes))
        assertEquals("1 小时 5 分", Format.duration(65.minutes))
        assertEquals("刚刚", Format.ago(sunday, sunday + 30.seconds))
        assertEquals("1 小时前", Format.ago(sunday, sunday + 119.minutes))
        assertEquals(null, Format.minutesUntil(sunday + 59.seconds, sunday))
        assertEquals(null, Format.minutesUntil(sunday, sunday + 5.minutes))
        assertEquals(3, Format.minutesUntil(sunday + 3.minutes + 20.seconds, sunday))
    }

    @Test
    fun `readings do not depend on the locale`() {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.24 kW", Format.power(1235.0))
            assertEquals("999 W", Format.power(999.0))
            assertEquals("27.4°", Format.temperature(27.4))
            assertEquals("27°", Format.temperature(27.0))
            assertEquals("--°", Format.temperature(null))
            assertEquals("0.333", Format.css(1 / 3.0))
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun `shares and blinds`() {
        assertEquals("<1%", Format.share(3.0, 1000.0))
        assertEquals("0%", Format.share(0.0, 0.0))
        assertEquals("53%", Format.share(2980.0, 5610.0))
        assertEquals("全开", Format.blindsState(0.02))
        assertEquals("关 50%", Format.blindsState(0.5))
        assertEquals("全关", Format.blindsState(0.98))
    }
}
