package io.github.qin_guan.homer.dashboard.web

import io.github.qin_guan.homer.dashboard.DashboardAction
import io.github.qin_guan.homer.dashboard.DashboardState
import io.github.qin_guan.homer.dashboard.DashboardView
import io.github.qin_guan.homer.dashboard.DemoScenarios
import io.github.qin_guan.homer.dashboard.toLocal
import io.github.qin_guan.homer.dashboard.web.Assets.assets
import io.github.qin_guan.homer.Metrics
import io.opentelemetry.instrumentation.ktor.v3_0.KtorServerTelemetry
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.html.respondHtml
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.heartbeat
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How often an open dashboard is rendered again when nothing happens, because it says "in 3 minutes". */
private val REFRESH_INTERVAL = 15.seconds

/** How often an open dashboard hears from the server at least, so that it notices a dead connection. */
private val HEARTBEAT_INTERVAL = 15.seconds

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.dashboard.web.DashboardServer")

/**
 * Where the pages get what they show, and send what was tapped.
 *
 * @property run Returns whether the action was allowed, and throws if it failed. See
 *   [io.github.qin_guan.homer.dashboard.DashboardActions.run].
 */
class DashboardSource(
    private val clock: Clock,
    private val demo: Boolean,
    private val view: (scenario: String?) -> StateFlow<DashboardView?>,
    val run: suspend (DashboardAction) -> Boolean,
) {
    internal fun current(call: ApplicationCall): String = render(view(call.scenario).value, call)

    /** The page's content, now and whenever it changes. */
    internal fun updates(call: ApplicationCall): Flow<String> =
        combine(view(call.scenario), every(REFRESH_INTERVAL)) { view, _ -> render(view, call) }.distinctUntilChanged()

    private val ApplicationCall.scenario: String? get() = request.queryParameters["demo"]

    private fun render(view: DashboardView?, call: ApplicationCall): String {
        val home = view?.home
        val now = if (demo && home != null) home.now else clock.now().toLocal(home?.zone ?: ZoneId.systemDefault())
        return renderHome(view, RenderContext(now, clockRuns = !demo, liteGlass = call.request.queryParameters["glass"] == "lite"))
    }

    private fun every(interval: Duration) = flow {
        while (true) {
            emit(Unit)
            delay(interval)
        }
    }

    companion object {
        fun live(clock: Clock, state: DashboardState, run: suspend (DashboardAction) -> Boolean) =
            DashboardSource(clock, demo = false, { state.view }, run)

        /** Sample homes instead of the real one, such as `?demo=evening`. Actions other than dismissing do nothing. */
        fun demo(clock: Clock = Clock.System): DashboardSource {
            val states = DemoScenarios.NAMES.associateWith { name ->
                DashboardState(clock).apply { publish(DemoScenarios.create(name, clock.now())) }
            }
            val view = { scenario: String? -> (states[scenario] ?: states.getValue("morning")).view }
            return DashboardSource(clock, demo = true, view) { action ->
                if (action is DashboardAction.Dismiss) states.values.forEach { it.dismiss(action.card) }
                true
            }
        }
    }
}

/**
 * Serves the living room dashboard. It shows who is home and controls the house, so everything but the static files
 * needs [secret]: in the query of the page's own URL, `/?secret=...`, which is what gets cast to the hub, and in a
 * header for actions, which also keeps other websites from sending any.
 */
fun Application.dashboard(secret: String, source: DashboardSource) {
    require(secret.isNotBlank()) { "The dashboard needs a secret" }
    val expected = secret.toByteArray()
    fun authorized(given: String?) = given != null && MessageDigest.isEqual(given.toByteArray(), expected)

    Metrics.telemetry?.let { sdk -> install(KtorServerTelemetry) { setOpenTelemetry(sdk) } }
    install(SSE)
    routing {
        assets()

        get("/") {
            if (!authorized(call.request.queryParameters["secret"])) {
                return@get call.respondText("Nothing here!", status = HttpStatusCode.NotFound)
            }
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.response.header("Referrer-Policy", "no-referrer") // The URL has the secret.
            call.response.header("X-Content-Type-Options", "nosniff")
            // Framing is allowed: Home Assistant shows the page in an iframe.
            call.response.header("Content-Security-Policy", CONTENT_SECURITY_POLICY)
            call.respondHtml { homePage(source.current(call)) }
        }

        sse("/events") {
            if (!authorized(call.request.queryParameters["secret"])) return@sse
            send(Assets.version, event = "version")
            // Only now: it sends its first ping at once, from another coroutine.
            heartbeat {
                period = HEARTBEAT_INTERVAL
                event = ServerSentEvent("", event = "ping")
            }
            source.updates(call).collect { send(it, event = "home") }
        }

        post("/actions") {
            if (!authorized(call.request.headers["X-Homer-Secret"])) return@post call.respond(HttpStatusCode.NotFound)
            val action = try {
                DashboardAction.decode(call.receiveText())
            } catch (_: IllegalArgumentException) {
                return@post call.respond(HttpStatusCode.BadRequest)
            }
            val status = try {
                if (source.run(action)) HttpStatusCode.NoContent else HttpStatusCode.Conflict
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed: {}", action, e)
                HttpStatusCode.BadGateway
            }
            call.respond(status)
        }
    }
}

private val CONTENT_SECURITY_POLICY = listOf(
    "default-src 'none'",
    "script-src 'self'",
    "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
    "font-src 'self' https://fonts.gstatic.com",
    "connect-src 'self'",
    "base-uri 'none'",
    "form-action 'none'",
).joinToString("; ")
