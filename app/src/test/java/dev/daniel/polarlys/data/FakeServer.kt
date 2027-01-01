package dev.daniel.polarlys.data

import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.UnknownHostException

/**
 * Answers by the start of the URL; anything else is unreachable, except for what starts with one of [hanging]: that
 * gets no answer for as long as it is listed there. If [inOrder], that also holds up what is asked for later from the
 * same host, as over a slow HTTP/2 connection. Counts what was asked for.
 */
class FakeServer(
    private val answers: Map<String, String>,
    @Volatile var hanging: List<String> = emptyList(),
    private val inOrder: Boolean = false,
) : Interceptor {
    val requests = mutableListOf<String>()
    private val client = OkHttpClient.Builder().addInterceptor(this).build()

    /** Whether there are requests, and none that is about to be answered. */
    val isHanging: Boolean
        get() {
            val calls = client.dispatcher.runningCalls()
            return calls.isNotEmpty() && calls.all { !it.isCanceled() && hangs(it) }
        }

    private fun hangs(call: Call): Boolean {
        val host = call.request().url.host
        val before = client.dispatcher.runningCalls().takeWhile { inOrder && it != call }
            .filter { it.request().url.host == host }
        return (before + call).any { waiting -> hanging.any { waiting.request().url.toString().startsWith(it) } }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url.toString()
        requests += url
        while (hangs(chain.call())) {
            if (chain.call().isCanceled()) throw IOException("Canceled")
            Thread.sleep(1)
        }
        val body = answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: throw UnknownHostException(url)
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    fun repository() = Repository(client)
}

const val CLOUDS_URL = "https://api.met.no/"

fun resource(name: String): String =
    checkNotNull(FakeServer::class.java.getResource("/$name")) { "No test resource $name" }.readText()

/** An OVATION file with [percent] for every cell. */
fun ovationJson(validAt: String, percent: (longitude: Int, latitude: Int) -> Int): String = buildString {
    append("""{"Observation Time": "$validAt", "Forecast Time": "$validAt", "Data Format": "x", "coordinates": [""")
    for (longitude in 0..359) {
        for (latitude in -90..90) {
            if (longitude + latitude > -90) append(',')
            append("[$longitude, $latitude, ${percent(longitude, latitude)}]")
        }
    }
    append("""], "type": "MultiPoint"}""")
}
