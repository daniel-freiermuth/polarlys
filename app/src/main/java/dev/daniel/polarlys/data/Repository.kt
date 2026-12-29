package dev.daniel.polarlys.data

import dev.daniel.polarlys.BuildConfig
import dev.daniel.polarlys.WireJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromStream
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** The answer isn't what the provider used to send. */
class UnexpectedResponseException(cause: Throwable) : IOException("Unexpected response", cause)

/** [value] as the provider had it at [fetchedAt]. */
data class Loaded<T>(
    val value: T,
    val fetchedAt: Instant,
    /** Kept from earlier: the network failed. */
    val offline: Boolean,
)

/**
 * Loads [Feed]s. The HTTP cache is the only storage: it spares the providers repeated downloads by the rules they
 * send along, and its copies stand in when there is no network.
 */
class Repository(private val client: OkHttpClient) {
    /** The current state of [feed]; without network the last one seen. Throws [IOException] when there is neither. */
    suspend fun <Wire, T> load(feed: Feed<Wire, T>): Loaded<T> = try {
        fetch(feed, offline = false)
    } catch (e: IOException) {
        try {
            fetch(feed, offline = true)
        } catch (_: IOException) {
            throw e
        }
    }

    /** The current state of [feed], never an outdated one. */
    suspend fun <Wire, T> loadFresh(feed: Feed<Wire, T>): T = fetch(feed, offline = false).value

    /**
     * Reads the response on OkHttp's thread and cancels through [Call.cancel]. Not with `runInterruptible`: an
     * interrupt in the middle of a write to the cache leaves a truncated copy behind that counts as complete.
     */
    private suspend fun <Wire, T> fetch(feed: Feed<Wire, T>, offline: Boolean): Loaded<T> {
        val request = Request.Builder()
            .url(feed.url)
            .header("User-Agent", USER_AGENT)
            .apply { if (offline) cacheControl(CacheControl.FORCE_CACHE) }
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                    override fun onResponse(call: Call, response: Response) =
                        continuation.resumeWith(runCatching { response.use { convert(feed, it, offline) } })
                },
            )
        }
    }

    internal fun <Wire, T> convert(feed: Feed<Wire, T>, response: Response, offline: Boolean): Loaded<T> {
        if (!response.isSuccessful) throw HttpStatusException(response.code)
        return Loaded(read(feed, response), Instant.ofEpochMilli(response.receivedResponseAtMillis), offline)
    }

    @OptIn(ExperimentalSerializationApi::class) // decodeFromStream: up to 2.5 MB of text needn't be held in memory.
    private fun <Wire, T> read(feed: Feed<Wire, T>, response: Response): T = try {
        feed.convert(WireJson.decodeFromStream(feed.format, response.body.byteStream()))
    } catch (e: SerializationException) {
        throw UnexpectedResponseException(e)
    } catch (e: DateTimeException) {
        throw UnexpectedResponseException(e)
    }

    companion object {
        /** MET Norway requires a name and a way to get in touch, and blocks apps without. */
        private const val USER_AGENT =
            "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME} https://github.com/daniel-freiermuth/polarlys"

        private const val TIMEOUT_SECONDS = 20L

        /** All feeds together are about half a megabyte compressed; the rest is for places set earlier. */
        private const val CACHE_BYTES = 5L * 1024 * 1024

        fun create(cacheDir: File) = Repository(
            OkHttpClient.Builder()
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .cache(Cache(cacheDir, CACHE_BYTES))
                .build(),
        )
    }
}
