package dev.daniel.polarlys.data

import android.util.Log
import dev.daniel.polarlys.BuildConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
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
    /** Why this is only a copy kept from earlier; null when it is the current state. */
    val staleBecause: IOException?,
)

/**
 * Loads [Feed]s. The HTTP cache is the only storage: it spares the providers repeated downloads by the rules they
 * send along, and its copies stand in when loading fails.
 */
class Repository(private val client: OkHttpClient) {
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

    internal fun <T> convert(feed: Feed<T>, response: Response, staleBecause: IOException?): Loaded<T> {
        if (!response.isSuccessful) throw HttpStatusException(response.code)
        return Loaded(read(feed, response), Instant.ofEpochMilli(response.receivedResponseAtMillis), staleBecause)
    }

    private fun <T> read(feed: Feed<T>, response: Response): T = try {
        feed.read(response.body.byteStream())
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
