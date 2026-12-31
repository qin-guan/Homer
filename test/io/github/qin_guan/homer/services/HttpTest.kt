package io.github.qin_guan.homer.services

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

class HttpTest {
    @Test
    fun `polling forwards query and headers and rejects redirects without exposing the URL`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/poll") { exchange ->
            val body = "${exchange.requestURI.query} ${exchange.requestHeaders.getFirst("AccountKey")}".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/poll")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals("stop=42&fields=a,b secret", httpGet("$base/poll?stop=42&fields=a,b", mapOf("AccountKey" to "secret")))
            val failure = assertFailsWith<IllegalStateException> { httpGet("$base/redirect?key=secret") }
            assertEquals("127.0.0.1 answered 302", failure.message)
        } finally {
            server.stop(0)
        }
    }
}
