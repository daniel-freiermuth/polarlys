package dev.daniel.polarlys.data

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.UnknownHostException

/**
 * Answers by the start of the URL; anything else is unreachable, except for what starts with [hanging]: that never
 * gets an answer. Counts what was asked for.
 */
class FakeServer(private val answers: Map<String, String>, private val hanging: String? = null) : Interceptor {
    val requests = mutableListOf<String>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url.toString()
        requests += url
        if (hanging != null && url.startsWith(hanging)) {
            while (!chain.call().isCanceled()) Thread.sleep(1)
            throw IOException("Canceled")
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

    fun repository() = Repository(OkHttpClient.Builder().addInterceptor(this).build())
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
