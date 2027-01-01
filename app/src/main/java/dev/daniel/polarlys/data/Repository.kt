package dev.daniel.polarlys.data

import android.util.Log
import dev.daniel.polarlys.BuildConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import okio.GzipSource
import okio.buffer
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection.HTTP_NOT_MODIFIED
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
    /** Why this is only a copy kept from earlier; null when it is the current state. */
    val staleBecause: IOException?,
)

/**
 * Loads [Feed]s. The HTTP cache is the only storage: it spares the providers repeated downloads by the rules they
 * send along, and its copies stand in when loading fails. Answers of no use therefore stay out of it.
 */
class Repository(client: OkHttpClient) {
    private val client = client.newBuilder()
        .addNetworkInterceptor(::keepUselessOutOfCache)
        .addNetworkInterceptor(::confirmOnlyAtFeedAddress)
        .build()

    /** The current state of [feed]; if that fails, the last one seen. Throws [IOException] when there is neither. */
    suspend fun <T> load(feed: Feed<T>): Loaded<T> = try {
        fetch(feed)
    } catch (e: IOException) {
        // Without the query, which may contain the user's place.
        Log.w(TAG, "Could not load ${feed.url.substringBefore('?')}", e)
        try {
            fetch(feed, staleBecause = e)
        } catch (_: IOException) {
            throw e
        }
    }

    /** The current state of [feed], never an outdated one. */
    suspend fun <T> loadFresh(feed: Feed<T>): T = fetch(feed).value

    /**
     * Asks the provider, or only the cache if that already failed: [staleBecause].
     *
     * Reads the response on OkHttp's thread and cancels through [Call.cancel]. Not with `runInterruptible`: an
     * interrupt in the middle of a write to the cache leaves a truncated copy behind that counts as complete.
     */
    private suspend fun <T> fetch(feed: Feed<T>, staleBecause: IOException? = null): Loaded<T> {
        val request = Request.Builder()
            .url(feed.url)
            // Also for what a redirect leads to: the copy is then found without the redirect.
            .cacheUrlOverride(feed.url.toHttpUrl())
            .tag(Feed::class, feed)
            .header("User-Agent", USER_AGENT)
            .apply { if (staleBecause != null) cacheControl(CacheControl.FORCE_CACHE) }
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                    override fun onResponse(call: Call, response: Response) =
                        continuation.resumeWith(runCatching { response.use { convert(feed, it, staleBecause) } })
                },
            )
        }
    }

    /**
     * OkHttp would also store a 404, a 410, a permanent redirect and any 200, in place of the last good copy. A 304
     * passes: it confirms that copy.
     */
    private fun keepUselessOutOfCache(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val feed = checkNotNull(chain.request().tag(Feed::class))
        val useful = if (response.isSuccessful) isReadable(feed, response) else response.code == HTTP_NOT_MODIFIED
        return if (useful) response else response.newBuilder().header("Cache-Control", "no-store").build()
    }

    /**
     * Where a redirect leads, "not changed" says nothing about the copy, which may come from elsewhere. So OkHttp's
     * question for changes is dropped there, and what it would ask the feed's own address with later, too.
     */
    private fun confirmOnlyAtFeedAddress(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url == request.cacheUrlOverride) return chain.proceed(request)
        val unconditional = request.newBuilder().removeHeader("If-None-Match").removeHeader("If-Modified-Since").build()
        return chain.proceed(unconditional).newBuilder()
            .removeHeader("ETag")
            .removeHeader("Last-Modified")
            .removeHeader("Date")
            .build()
    }

    /** Leaves the body to be read again. Below the cache it is still compressed. */
    private fun isReadable(feed: Feed<*>, response: Response): Boolean {
        val body = response.body.source().peek()
        val compressed = response.header("Content-Encoding").equals("gzip", ignoreCase = true)
        return try {
            read(feed, if (compressed) GzipSource(body).buffer() else body)
            true
        } catch (_: UnexpectedResponseException) {
            false
        }
    }

    internal fun <T> convert(feed: Feed<T>, response: Response, staleBecause: IOException?): Loaded<T> {
        if (!response.isSuccessful) throw HttpStatusException(response.code)
        val value = read(feed, response.body.source())
        return Loaded(value, Instant.ofEpochMilli(response.receivedResponseAtMillis), staleBecause)
    }

    private fun <T> read(feed: Feed<T>, body: BufferedSource): T = try {
        feed.read(body.inputStream())
    } catch (e: SerializationException) {
        throw UnexpectedResponseException(e)
    } catch (e: DateTimeException) {
        throw UnexpectedResponseException(e)
    }

    companion object {
        private const val TAG = "Repository"

        /** MET Norway requires a name and a way to get in touch, and blocks apps without. */
        private const val USER_AGENT =
            "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME} https://github.com/daniel-freiermuth/polarlys"

        private const val TIMEOUT_SECONDS = 20L

        /** All feeds together are about 600 kB compressed; the rest is for places set earlier. */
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
