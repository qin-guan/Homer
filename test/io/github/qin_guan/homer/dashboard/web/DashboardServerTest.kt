package io.github.qin_guan.homer.dashboard.web

import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DashboardState
import io.github.qin_guan.homer.dashboard.DashboardView
import io.github.qin_guan.homer.dashboard.DemoScenarios
import io.github.qin_guan.homer.dashboard.HomeSnapshot
import io.github.qin_guan.homer.dashboard.MediaInfo
import io.github.qin_guan.homer.dashboard.SmartStack
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private const val SECRET = "correct horse"

class DashboardServerTest {
    private val state = DashboardState(Clock.System)
    private val performed = mutableListOf<DashboardAction>()
    private var outcome: () -> Boolean = { true }

    private fun serverTest(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            dashboard(
                SECRET,
                DashboardSource.live(Clock.System, state) {
                    performed += it
                    outcome()
                },
            )
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.act(body: String, secret: String? = SECRET): HttpResponse = client.post("/actions") {
        secret?.let { header("X-Homer-Secret", it) }
        setBody(body)
    }

    @Test
    fun `nothing works without the secret`() = serverTest {
        state.publish(DemoScenarios.create("evening"))
        for (url in listOf("/", "/?secret=", "/?secret=wrong")) {
            val response = client.get(url)
            assertEquals(HttpStatusCode.NotFound, response.status)
            assertEquals("Nothing here!", response.bodyAsText())
        }
        for (url in listOf("/events", "/events?secret=wrong")) assertFalse("home" in client.get(url).bodyAsText())
        for (secret in listOf(null, "", "wrong")) {
            assertEquals(HttpStatusCode.NotFound, act(DashboardAction.StopBlinds.encode(), secret).status)
        }
        // In the URL is not good enough: a link or a form on another site could have put it there.
        assertEquals(HttpStatusCode.NotFound, client.post("/actions?secret=correct+horse").status)
        assertEquals(emptyList(), performed)
    }

    @Test
    fun `refuses to run without a secret`() {
        assertFailsWith<IllegalArgumentException> {
            testApplication {
                application { dashboard(" ", DashboardSource.demo()) }
                startApplication()
            }
        }
    }

    @Test
    fun `serves the page, before and after there is something to show`() = serverTest {
        val before = client.get("/?secret=correct+horse")
        assertEquals(HttpStatusCode.OK, before.status)
        assertContains(before.bodyAsText(), "正在连接 Home Assistant…")

        state.publish(DemoScenarios.create("evening"))
        val page = client.get("/?secret=correct+horse")
        assertContains(page.bodyAsText(), "id=\"stack\"")
        assertEquals("no-store", page.headers[HttpHeaders.CacheControl])
        assertEquals("no-referrer", page.headers["Referrer-Policy"])
        assertFalse(SECRET in page.bodyAsText())
        assertEquals(null, page.headers["X-Frame-Options"]) // Home Assistant shows it in an iframe.
    }

    @Test
    fun `every file the page asks for exists`() = serverTest {
        val page = client.get("/?secret=correct+horse").bodyAsText()
        val urls = Regex("\"(/assets/[^\"]+)\"").findAll(page).map { it.groupValues[1] }.toList()
        assertEquals(5, urls.size)
        for (url in urls + "/assets/vendor/fa-solid-900.woff2") {
            val response = client.get(url)
            assertEquals(HttpStatusCode.OK, response.status, url)
            assertContains(response.headers[HttpHeaders.CacheControl].orEmpty(), "max-age=31536000", message = url)
        }
        assertNotEquals(HttpStatusCode.OK, client.get("/assets/../logback.xml").status)
        assertNotEquals(HttpStatusCode.OK, client.get("/assets/..%2Flogback.xml").status)
    }

    @Test
    fun `sends every change, and knows whether anyone is looking`() = serverTest {
        val client = createClient { install(SSE) }
        withTimeout(20.seconds) {
            client.sse("/events?secret=correct+horse") {
                state.publish(DemoScenarios.create("evening"))
                var first: ServerSentEvent? = null
                incoming.first { event ->
                    if (first == null) first = event
                    val html = event.data.orEmpty()
                    if ("id=\"stack\"" in html && "准备睡觉了" !in html) {
                        assertEquals("home", event.event)
                        assertTrue(state.hasViewers.first { it })
                        state.publish(DemoScenarios.create("bedtime"))
                    }
                    "准备睡觉了" in html
                }
                assertEquals("version", first?.event)
                assertEquals(Assets.version, first?.data)
            }
            state.hasViewers.first { !it }
        }
    }

    @Test
    fun `passes actions on and reports how they went`() = serverTest {
        val heat = DashboardAction.HeatWater(10)
        assertEquals(HttpStatusCode.NoContent, act(heat.encode()).status)
        assertEquals(listOf<DashboardAction>(heat), performed)

        outcome = { false }
        assertEquals(HttpStatusCode.Conflict, act(heat.encode()).status)
        outcome = { throw IOException("Home Assistant is gone") }
        val failed = act(heat.encode())
        assertEquals(HttpStatusCode.BadGateway, failed.status)
        assertFalse("Home Assistant" in failed.bodyAsText())
        assertEquals(HttpStatusCode.BadRequest, act("""{"type":"call-service"}""").status)
    }
}

class RenderTest {
    private fun render(home: HomeSnapshot) = renderHome(DashboardView(home, SmartStack.build(home, emptySet())), RenderContext(home.now, clockRuns = true, liteGlass = false))

    @Test
    fun `renders every scenario with unique ids and readable actions`() {
        val pages = DemoScenarios.NAMES.map { render(DemoScenarios.create(it)) }
        for (page in pages) {
            val ids = Regex(" id=\"([^\"]+)\"").findAll(page).map { it.groupValues[1] }.toList()
            assertEquals(ids.distinct(), ids)
            val actions = Regex("data-action=\"([^\"]+)\"").findAll(page).map { it.groupValues[1].replace("&quot;", "\"") }
            assertTrue(actions.count() > 0)
            for (action in actions) DashboardAction.decode(action)
        }
        assertEquals(pages.size, pages.distinct().size)
    }

    @Test
    fun `escapes what comes from outside`() {
        val evil = "<script>alert(1)</script>\"'"
        val home = DemoScenarios.create("evening").run {
            copy(
                media = MediaInfo("media_player.living_room", "playing", evil, evil, evil),
                people = people.map { it.copy(name = evil) },
            )
        }
        val page = render(home)
        assertFalse("<script" in page)
        assertContains(page, "&lt;script&gt;")
    }

    @Test
    fun `is dark from dusk`() {
        assertFalse("class=\"home dark" in render(DemoScenarios.create("morning")))
        assertContains(render(DemoScenarios.create("evening")), "class=\"home dark")
        assertNotEquals("", Assets.version)
    }
}
