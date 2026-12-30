package io.github.qin_guan.homer.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.future.await
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration.ofSeconds
import kotlin.time.Duration

internal val apiJson = Json { ignoreUnknownKeys = true }

private val client: HttpClient by lazy { HttpClient.newBuilder().connectTimeout(ofSeconds(10)).build() }

/** Gets the body of [url], or throws unless the answer is 200. */
internal suspend fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String {
    val uri = URI(url)
    val request = HttpRequest.newBuilder(uri).timeout(ofSeconds(30))
    headers.forEach { (name, value) -> request.header(name, value) }
    val response = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).await()
    check(response.statusCode() == 200) { "${uri.host} answered ${response.statusCode()}" }
    return response.body()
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
