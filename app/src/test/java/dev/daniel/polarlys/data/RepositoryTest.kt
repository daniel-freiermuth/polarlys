package dev.daniel.polarlys.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Cache
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.TimeUnit

private const val LONG_AGO = "Tue, 01 Dec 2026 00:00:00 GMT"

class RepositoryTest {
    private val server = MockWebServer()

    @TempDir
    lateinit var cacheDir: File

    private lateinit var repository: Repository
    private lateinit var feed: Feed<Int>
    private lateinit var numbers: Feed<Int>

    @BeforeEach
    fun start() {
        server.start()
        repository = Repository(OkHttpClient.Builder().cache(Cache(cacheDir, 1024 * 1024)).build())
        feed = Feed(server.url("/alerts.json").toString()) { Feeds.alerts.read(it).size }
        numbers = jsonFeed(server.url("/numbers.json").toString(), ListSerializer(Int.serializer())) { it.size }
    }

    @AfterEach
    fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) =
        server.enqueue(MockResponse(code = code, body = body, headers = headersOf("ETag", "\"1\"")))

    @Test
    fun `without network the last data stands in, marked as such`() = runTest {
        answer("[]")
        assertNull(repository.load(feed).staleBecause)
        server.close()
        val kept = repository.load(feed)
        assertInstanceOf(ConnectException::class.java, kept.staleBecause)
        assertEquals(0, kept.value)
        assertThrows<IOException>("the background check wants no old data") { repository.loadFresh(feed) }
    }

    @Test
    fun `a server error also falls back, and is reported either way`() = runTest {
        answer("", code = 503)
        assertEquals(503, assertThrows<HttpStatusException> { repository.load(feed) }.code)
        answer("[]")
        repository.load(feed)
        answer("", code = 503)
        val kept = repository.load(feed)
        assertEquals(503, assertInstanceOf(HttpStatusException::class.java, kept.staleBecause).code)
        assertEquals(0, kept.value)
    }

    /** Compressed, as the providers send it: what is checked before it is cached must be decompressed first. */
    private fun compressedAnswer(body: String, code: Int = 200) {
        val compressed = Buffer().also { buffer -> GzipSink(buffer).buffer().use { it.writeUtf8(body) } }
        val headers = headersOf("Content-Encoding", "gzip", "ETag", "\"1\"")
        server.enqueue(MockResponse.Builder().code(code).headers(headers).body(compressed).build())
    }

    @Test
    fun `an answer of no use doesn't replace the last data`() = runTest {
        val useless = listOf(404 to "", 404 to "[]", 410 to "", 200 to "", 200 to "garbage", 200 to """{"a":1}""")
        val lost = useless.filter { (code, body) ->
            compressedAnswer("[1, 2]")
            assertNull(repository.load(numbers).staleBecause)
            compressedAnswer(body, code)
            assertThrows<IOException> { repository.loadFresh(numbers) }
            answer(body, code)
            runCatching { repository.load(numbers) }.getOrNull()?.value != 2
        }
        assertEquals(emptyList<Pair<Int, String>>(), lost)
    }

    private fun redirect(code: Int, vararg headers: String) =
        server.enqueue(MockResponse(code = code, headers = headersOf(*headers)))

    @Test
    fun `a redirect that leads to nothing of use doesn't replace the last data`() = runTest {
        val targets = listOf(404 to "", 200 to "garbage", null)
        val cases = listOf(300, 301, 308).flatMap { code -> targets.map { code to it } }
        val lost = cases.filter { (code, target) ->
            answer("[1, 2]")
            assertNull(repository.load(numbers).staleBecause)
            if (target == null) {
                redirect(code)
            } else {
                redirect(code, "Location", "/moved.json")
                answer(target.second, target.first)
            }
            runCatching { repository.load(numbers) }.getOrNull()?.value != 2
        }
        assertEquals(emptyList<Any>(), lost)
    }

    @Test
    fun `after a redirect, the data from the new address stands in`() = runTest {
        for (code in listOf(300, 301, 302, 307, 308)) {
            answer("[1, 2]")
            repository.load(numbers)
            redirect(code, "Location", "/moved.json")
            answer("[1, 2, 3]")
            assertNull(repository.load(numbers).staleBecause)

            redirect(code, "Location", "/moved.json")
            answer("", code = 503)
            assertEquals(3, repository.load(numbers).value, "$code, then the new address fails")
            answer("", code = 503)
            assertEquals(3, repository.load(numbers).value, "$code, then the old address fails")
        }
    }

    /** Answers by path. Like a real server, it sends a page only if it changed since the copy the app asks about. */
    private fun serve(vararg pages: Pair<String, MockResponse>) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = pages.toMap().getValue(request.url.encodedPath)
                val asksForChanges = listOf("If-None-Match", "If-Modified-Since").any { it in request.headers.names() }
                return if (page.code == 200 && asksForChanges) MockResponse(code = 304) else page
            }
        }
    }

    @Test
    fun `only the address the last data came from can confirm it`() = runTest {
        val validators = listOf("ETag" to "\"1\"", "Last-Modified" to LONG_AGO, "Date" to LONG_AGO)
        for ((name, value) in validators) {
            val feed = jsonFeed(server.url("/$name.json").toString(), ListSerializer(Int.serializer())) { it.size }
            val headers = headersOf(name, value, "Cache-Control", "max-age=0")
            fun page(body: String) = MockResponse(body = body, headers = headers)
            val moved = MockResponse(code = 301, headers = headersOf("Location", "/moved.json"))

            serve("/$name.json" to page("[1, 2]"))
            repository.load(feed)
            serve("/$name.json" to moved, "/moved.json" to page("a web page"))
            assertThrows<UnexpectedResponseException>("$name, new address") { repository.loadFresh(feed) }
            val kept = repository.load(feed)
            assertInstanceOf(UnexpectedResponseException::class.java, kept.staleBecause)
            assertEquals(2, kept.value)

            serve("/$name.json" to moved, "/moved.json" to page("[1, 2, 3]"))
            assertEquals(3, repository.loadFresh(feed), "$name, new address")
            serve("/$name.json" to page("[1]"))
            assertEquals(1, repository.loadFresh(feed), "$name, old address")
        }
    }

    /** As when the screen is rotated while data loads. */
    @Suppress("InjectDispatcher") // Off the test thread, which waits for the request.
    @Test
    fun `an aborted download leaves no broken copy behind`() = runBlocking {
        val body = List(200_000) { it }.joinToString(",", "[", "]")
        val compressed = Buffer().also { buffer -> GzipSink(buffer).buffer().use { it.writeUtf8(body) } }
        val response = MockResponse.Builder()
            .setHeader("Content-Encoding", "gzip")
            .setHeader("Cache-Control", "max-age=60")
            .chunkedBody(compressed, maxChunkSize = 4096)
        server.enqueue(response.throttleBody(bytesPerPeriod = 32_768, period = 100, TimeUnit.MILLISECONDS).build())
        val aborted = launch(Dispatchers.Default) { repository.load(numbers) }
        server.takeRequest()
        delay(250)
        aborted.cancelAndJoin()

        server.enqueue(response.throttleBody(Long.MAX_VALUE, 0, TimeUnit.MILLISECONDS).build())
        assertEquals(200_000, repository.load(numbers).value)
    }

    @Test
    fun `asks whether data changed instead of downloading it again, and says who is asking`() = runTest {
        answer("[]")
        repository.load(feed)
        server.enqueue(MockResponse(code = 304))
        assertNull(repository.load(feed).staleBecause)
        assertTrue(server.takeRequest().headers["User-Agent"]!!.startsWith("dev.daniel.polarlys/"))
        assertEquals("\"1\"", server.takeRequest().headers["If-None-Match"])
    }
}
