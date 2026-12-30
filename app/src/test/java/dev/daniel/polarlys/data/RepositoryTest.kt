package dev.daniel.polarlys.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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
