package dev.daniel.polarlys.ui

import android.app.Application
import androidx.datastore.core.DataStore
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.data.CLOUDS_URL
import dev.daniel.polarlys.data.Repository
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {
    private val oslo = AppConfig(place = Place("Oslo", GeoPoint(59.91, 10.75)))
    private val tromso = AppConfig(place = Place("Tromsø", GeoPoint(69.65, 18.96)))

    private val store = object : DataStore<AppConfig> {
        override val data = MutableStateFlow(oslo)
        override suspend fun updateData(transform: suspend (t: AppConfig) -> AppConfig) =
            data.updateAndGet { transform(it) }
    }

    private class CloudRequest(val call: Call) {
        val percent = CompletableFuture<Double>()
    }

    @Volatile
    private var online = true

    /** Asks the test for the clouds and waits for its answer, however long; anything else is unreachable. */
    private val cloudRequests = Channel<CloudRequest>(Channel.UNLIMITED)
    private val client = OkHttpClient.Builder().addInterceptor(::answer).build()

    private fun answer(chain: Interceptor.Chain): Response {
        val url = chain.request().url.toString()
        if (!online || !url.startsWith(CLOUDS_URL)) throw UnknownHostException(url)
        val request = CloudRequest(chain.call())
        cloudRequests.trySend(request)
        val percent = request.percent.get()
        val json = """{"properties": {"timeseries": [{"time": "2026-12-29T20:00:00Z", "data": {"instant":
            {"details": {"cloud_area_fraction": $percent}}}}]}}"""
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(json.toResponseBody("application/json".toMediaType()))
            .build()
    }

    /** Answers and waits until whoever still listens has dealt with it. */
    private suspend fun CloudRequest.answer(value: Double) {
        percent.complete(value)
        until { client.dispatcher.runningCalls().none { it === call } }
        delay(50.milliseconds)
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(10.seconds) {
        while (!condition()) delay(1.milliseconds)
    }

    private val AppViewModel.cloudPercent get() = sky.clouds?.valueOrNull?.single()?.total?.times(100)

    /** Runs [test] on a single thread that is also the main thread, while the data is kept fresh. */
    private fun whileOnScreen(test: suspend CoroutineScope.(AppViewModel) -> Unit) = runBlocking {
        Dispatchers.setMain(coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)
        val vm = AppViewModel(Application(), store, Repository(client)) {}
        val screen = launch { vm.keepFresh() }
        until { vm.config != null }
        test(vm)
        screen.cancelAndJoin()
    }

    @AfterEach
    fun stop() {
        Dispatchers.resetMain()
        client.dispatcher.executorService.shutdownNow()
    }

    @Test
    fun `a refresh for the previous place doesn't replace the clouds over the new one`() = whileOnScreen { vm ->
        cloudRequests.receive().answer(10.0)
        until { !vm.refreshing }
        vm.refresh()
        val late = cloudRequests.receive()
        vm.update { tromso }
        cloudRequests.receive().answer(80.0)
        assertEquals(80.0, vm.cloudPercent!!, 0.01)
        late.answer(20.0)
        assertEquals(80.0, vm.cloudPercent!!, 0.01)
    }

    @Test
    fun `an older refresh that finishes last doesn't replace the newer clouds`() = whileOnScreen { vm ->
        val late = cloudRequests.receive()
        vm.refresh()
        cloudRequests.receive().answer(80.0)
        assertEquals(80.0, vm.cloudPercent!!, 0.01)
        late.answer(20.0)
        assertEquals(80.0, vm.cloudPercent!!, 0.01)
    }

    @Test
    fun `data that outlasts a failed refresh is marked as old`() = whileOnScreen { vm ->
        cloudRequests.receive().answer(10.0)
        until { !vm.refreshing }
        val current = (vm.sky.clouds as Load.Ready).data
        assertFalse(current.offline)
        online = false
        val before = vm.sky.now
        vm.refresh()
        until { vm.sky.now > before && !vm.refreshing }
        assertEquals(Load.Ready(current.copy(offline = true)), vm.sky.clouds)
    }

    @Test
    fun `the progress shows until the latest refresh is done`() = whileOnScreen { vm ->
        val first = cloudRequests.receive()
        until { vm.sky.alerts is Load.Failed && vm.sky.ovation is Load.Failed && vm.sky.solarWind is Load.Failed }
        vm.refresh()
        val second = cloudRequests.receive()
        first.answer(10.0)
        assertTrue(vm.refreshing)
        second.answer(20.0)
        until { !vm.refreshing }
        assertEquals(20.0, vm.cloudPercent!!, 0.01)
    }
}
