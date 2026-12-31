package io.github.qin_guan.homer.services

import feign.Feign
import feign.HeaderMap
import feign.Request
import feign.RequestLine
import feign.Response
import feign.Retryer
import feign.Target
import feign.http2client.Http2Client
import io.github.qin_guan.homer.Metrics
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.Context
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import org.slf4j.Logger

internal val apiJson = Json { ignoreUnknownKeys = true }

private interface PollingApi {
    @RequestLine("GET")
    fun get(uri: URI, @HeaderMap headers: Map<String, String>): Response
}

private val client by lazy {
    val options = Request.Options(10, TimeUnit.SECONDS, 30, TimeUnit.SECONDS, false)
    Feign.builder()
        .client(Http2Client(options))
        .options(options)
        .retryer(Retryer.NEVER_RETRY)
        .target(Target.EmptyTarget.create(PollingApi::class.java))
}

private val requestDuration by lazy {
    Metrics.meter.histogramBuilder("http.client.request.duration").setUnit("s")
        .setExplicitBucketBoundariesAdvice(listOf(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0)).build()
}

/** Gets the body of [url], or throws unless the answer is 200. */
internal suspend fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String {
    // Feign expands literal commas as collections. Open-Meteo expects one value per field list.
    val uri = URI(url.replace(",", "%2C"))
    val requestHeaders = headers.toMutableMap()
    // Only the host is recorded. The path, query and headers can contain credentials.
    val tags = Attributes.builder().put("http.request.method", "GET").put("server.address", uri.host)
    val sdk = Metrics.telemetry
    val span = sdk?.getTracer("Homer")?.spanBuilder("GET")?.setSpanKind(SpanKind.CLIENT)
        ?.setAllAttributes(tags.build())?.startSpan()
    val started = System.nanoTime()
    try {
        if (span != null) {
            sdk.propagators.textMapPropagator.inject(Context.current().with(span), requestHeaders) { builder, key, value ->
                builder?.put(key, value)
            }
        }
        return runInterruptible(Dispatchers.IO) {
            client.get(uri, requestHeaders).use { response ->
                val status = response.status()
                tags.put("http.response.status_code", status.toLong())
                check(status == 200) { "${uri.host} answered $status" }
                response.body()?.asReader(response.charset())?.readText().orEmpty()
            }
        }
    } catch (failure: Exception) {
        tags.put("error.type", failure.javaClass.name)
        span?.setStatus(StatusCode.ERROR)
        throw failure
    } finally {
        val attributes = tags.build()
        span?.setAllAttributes(attributes)?.end()
        requestDuration.record((System.nanoTime() - started) / 1e9, attributes)
    }
}

/** Emits what [fetch] returns [every] so often. A failed poll is logged and skipped, not the end of the flow. */
internal fun <T : Any> polling(every: Duration, log: Logger, what: String, fetch: suspend () -> T): Flow<T> = flow {
    while (true) {
        val result = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to fetch {}; retrying on the next poll", what, e)
            null
        }
        result?.let { emit(it) }
        delay(every)
    }
}
