package io.app.enclose.data

import com.sun.net.httpserver.HttpServer
import io.app.enclose.geo.LatLng
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The outline lookup against a server on this machine that behaves, and misbehaves, like the real one. */
class NominatimBoundaryProviderTest {

    private class Request(val path: String, val agent: String?, val atMs: Long)

    private val requests = CopyOnWriteArrayList<Request>()
    private var answer: (String) -> Triple<Int, String, Map<String, String>> = { Triple(200, "[]", emptyMap()) }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val url = exchange.requestURI.toString()
            requests += Request(url, exchange.requestHeaders.getFirst("User-Agent"), System.nanoTime() / 1_000_000)
            val (code, body, headers) = answer(url)
            headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { runCatching { it.write(bytes) } }
        }
        start()
    }
    private val provider = NominatimBoundaryProvider("EncloseTest/1", "http://127.0.0.1:${server.address.port}")
    private val claims = listOf(LatLng(35.14, 33.34))
    private val square = """{"type":"Polygon","coordinates":[[[33.0,35.0],[34.0,35.0],[34.0,36.0],[33.0,36.0],[33.0,35.0]]]}"""

    @After
    fun stop() = server.stop(0)

    private fun failure(): BoundaryLookupFailed = runBlocking {
        try {
            provider.lookup("X", "", claims)
            throw AssertionError("expected a failure")
        } catch (e: BoundaryLookupFailed) {
            e
        }
    }

    @Test
    fun `a city is found by name, and the request says who asks`() = runBlocking {
        answer = { Triple(200, """[{"name":"Άγιος & Co","osm_type":"relation","osm_id":7,"geojson":$square}]""", emptyMap()) }
        assertNotNull(provider.lookup("Άγιος & Co", "Cyprus", claims))
        assertEquals("EncloseTest/1", requests.single().agent)
        assertTrue(requests.single().path, "city=%CE%86%CE%B3%CE%B9%CE%BF%CF%82+%26+Co&country=Cyprus" in requests.single().path)
    }

    @Test
    fun `lookups at once are still sent one at a time, a second apart`(): Unit = runBlocking {
        List(2) { async { provider.lookup("X$it", "", emptyList()) } }.awaitAll()
        assertTrue(requests.size >= 2)
        requests.zipWithNext { a, b -> assertTrue("${b.atMs - a.atMs} ms apart", b.atMs - a.atMs >= 1_000) }
    }

    @Test
    fun `being told to slow down carries how long for`() {
        answer = { Triple(429, "", mapOf("Retry-After" to "120")) }
        val e = failure()
        assertTrue(e.rateLimited)
        assertEquals(120_000L, e.retryAfterMs)
    }

    @Test
    fun `a broken server, a huge answer and no server at all are failures, not crashes`() {
        answer = { Triple(500, "oops", emptyMap()) }
        assertTrue(!failure().rateLimited)
        answer = { Triple(200, "x".repeat(NominatimBoundaryProvider.MAX_RESPONSE_BYTES + 1), emptyMap()) }
        failure()
        server.stop(0)
        failure()
    }

    @Test
    fun `an answer that isn't what was asked for finds nothing`() {
        for (body in listOf("", "<html>", "{}", "[null]", "[{\"geojson\":[]}]", "[{\"geojson\":{\"type\":\"Polygon\",\"coordinates\":[[[\"a\",1]]]}}]")) {
            answer = { Triple(200, body, emptyMap()) }
            runBlocking {
                try {
                    assertNull(body, provider.lookup("X", "", emptyList()))
                } catch (_: BoundaryLookupFailed) {
                    // Refusing it is as good.
                } catch (e: Exception) {
                    fail("'$body' threw $e")
                }
            }
        }
    }

    @Test
    fun `an absurd Retry-After is not a negative one`() {
        assertEquals(86_400_000L, NominatimBoundaryProvider.retryAfterMs("9223372036854775807"))
        assertNull(NominatimBoundaryProvider.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(NominatimBoundaryProvider.retryAfterMs("-5"))
    }
}
