package com.example.chatbar.domain.voice

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Test

class FishAudioTtsExecutionTest {
    @Test fun queuedS1IsRejectedAfterRetirementBeforeAnyTtsExchange() {
        queued("s1", expire = true) { server, result ->
            assertTrue("expired queued S1 must fail as an IOException", result is IOException)
            assertEquals(emptyList<String>(), server.models.toList())
        }
    }

    @Test fun queuedS1BeforeCutoffAndFreeOrExplicitPaidS3RemainUsable() {
        for ((model, expire) in listOf("s1" to false, "s3-pro-free" to true, "s3-pro" to true)) {
            queued(model, expire) { server, result ->
                assertEquals(401, result)
                assertEquals(listOf(model), server.models.toList())
            }
        }
    }

    @Test fun redirectRechecksS1ButDoesNotChangeFreeOrExplicitPaidS3() {
        for (model in listOf("s1", "s3-pro-free", "s3-pro")) {
            val day = AtomicReference(BEFORE)
            Server { exchange ->
                if (exchange.requestURI.path == "/v1/tts") {
                    day.set(AFTER)
                    exchange.responseHeaders.add("Location", "/redirected")
                    exchange.sendResponseHeaders(302, -1)
                } else exchange.sendResponseHeaders(401, -1)
            }.use { server ->
                val client = FishAudioTtsExecutionPolicy.protect(OkHttpClient(), day::get)
                try {
                    val result = execute(client, prepared(server, model))
                    if (model == "s1") {
                        assertTrue(result is IOException)
                        assertEquals(listOf(model), server.models.toList())
                    } else {
                        assertEquals(401, result)
                        assertEquals(listOf(model, model), server.models.toList())
                    }
                } finally { close(client) }
            }
        }
    }

    @Test fun finalExchangeRejectsMissingDuplicateOrChangedModelIntent() {
        for (mutation in listOf<(Request.Builder) -> Request.Builder>(
            { it.removeHeader("model") }, { it.header("model", "s3-pro") },
            { it.addHeader("model", "s3-pro-free") }, { it.header("model", "unknown") }
        )) {
            Server().use { server ->
                val supplied = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                    chain.proceed(mutation(chain.request().newBuilder()).build())
                }.build()
                val client = FishAudioTtsExecutionPolicy.protect(supplied) { BEFORE }
                try {
                    assertTrue(execute(client, prepared(server, "s3-pro-free")) is IOException)
                    assertTrue(server.models.isEmpty())
                } finally { close(client) }
            }
        }
    }

    @Test fun networkMiddlewareWaitAlsoCannotBypassCutoff() {
        val day = AtomicReference(BEFORE)
        Server().use { server ->
            val supplied = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                day.set(AFTER)
                chain.proceed(chain.request())
            }.build()
            val client = FishAudioTtsExecutionPolicy.protect(supplied, day::get)
            try {
                assertTrue(execute(client, prepared(server, "s1")) is IOException)
                assertTrue(server.models.isEmpty())
            } finally { close(client) }
        }
    }

    @Test fun ordinaryListingAndSampleDownloadsAreNotTts() {
        Server().use { server ->
            val client = FishAudioTtsExecutionPolicy.protect(OkHttpClient()) { AFTER }
            try {
                for (path in listOf("/model", "/sample.mp3")) {
                    assertEquals(401, execute(client, Request.Builder().url(server.url + path).build()))
                }
                assertTrue(server.models.isEmpty())
            } finally { close(client) }
        }
    }

    @Test fun officialSampleGetCanShareTheTtsPathWithoutBecomingSynthesis() {
        Server().use { server ->
            val client = FishAudioTtsExecutionPolicy.protect(OkHttpClient()) { AFTER }
            try {
                val request = FishAudioRequestFactory.preview(server.url + "/v1/tts", "synthetic")
                assertEquals("GET", request.method)
                assertEquals(401, execute(client, request))
                assertEquals(listOf("<missing>"), server.models.toList())
            } finally { close(client) }
        }
    }

    @Test fun factoryCapturesCanonicalFreeIntentAndUntaggedTtsCannotUseServerDefault() {
        Server().use { server ->
            val client = FishAudioTtsExecutionPolicy.protect(OkHttpClient()) { AFTER }
            try {
                val legacy = FishAudioRequestFactory.tts(server.url, "synthetic", "s2.1-pro-free", "voice", "hello")
                assertEquals(401, execute(client, legacy))
                assertEquals(listOf("s3-pro-free"), server.models.toList())
                server.models.clear()
                val untagged = Request.Builder().url(server.url + "/v1/tts")
                    .post("synthetic".toRequestBody()).build()
                assertTrue(execute(client, untagged) is IOException)
                assertTrue(server.models.isEmpty())
            } finally { close(client) }
        }
    }

    private fun queued(model: String, expire: Boolean, verify: (Server, Any) -> Unit) {
        val day = AtomicReference(BEFORE)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        Server { exchange ->
            if (exchange.requestURI.path == "/model") {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            exchange.sendResponseHeaders(401, -1)
        }.use { server ->
            val dispatcher = Dispatcher().apply { maxRequestsPerHost = 1 }
            val supplied = OkHttpClient.Builder().dispatcher(dispatcher).build()
            val client = FishAudioTtsExecutionPolicy.protect(supplied, day::get)
            try {
                assertSame("guard retains the actual caller dispatcher", dispatcher, client.dispatcher)
                val listing = enqueue(client, Request.Builder().url(server.url + "/model").build())
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                val tts = enqueue(client, prepared(server, model))
                assertEquals("TTS really queued behind listing, not a mock retry", 1, dispatcher.queuedCallsCount())
                assertTrue(server.models.isEmpty())
                if (expire) day.set(AFTER)
                release.countDown()
                assertEquals(401, listing.get(5, TimeUnit.SECONDS))
                val result = tts.get(5, TimeUnit.SECONDS)
                println("CLIENT_QUEUE model=$model expired=$expire result=$result sent=${server.models}")
                verify(server, result)
            } finally {
                release.countDown()
                close(client)
            }
        }
    }

    // A request already prepared before the cutoff. Fake UTC dates drive execution only.
    private fun prepared(server: Server, model: String): Request {
        val canonical = FishAudioTtsModels.requestModel(model, BEFORE)
        val builder = Request.Builder().url(server.url + "/v1/tts").header("model", canonical)
            .post("synthetic pre-cutoff TTS body".toRequestBody())
        return FishAudioTtsExecutionPolicy.captureSelection(builder, canonical).build()
    }

    private fun enqueue(client: OkHttpClient, request: Request): CompletableFuture<Any> =
        CompletableFuture<Any>().also { result ->
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { result.complete(e) }
                override fun onResponse(call: Call, response: Response) {
                    response.use { result.complete(it.code) }
                }
            })
        }

    private fun execute(client: OkHttpClient, request: Request): Any = try {
        client.newCall(request).execute().use { it.code }
    } catch (error: IOException) { error }

    private fun close(client: OkHttpClient) {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdownNow()
    }

    private class Server(val reply: (HttpExchange) -> Unit = { it.sendResponseHeaders(401, -1) }) : Closeable {
        val models = CopyOnWriteArrayList<String>()
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = this@Server.executor
            createContext("/") { exchange ->
                exchange.use {
                    if (it.requestURI.path != "/model" && it.requestURI.path != "/sample.mp3") {
                        models += it.requestHeaders.getFirst("model") ?: "<missing>"
                    }
                    it.requestBody.close()
                    reply(it)
                }
            }
            start()
        }
        val url get() = "http://127.0.0.1:${server.address.port}"
        override fun close() { server.stop(0); executor.shutdownNow() }
    }

    private companion object {
        val BEFORE: LocalDate = LocalDate.of(2026, 12, 31)
        val AFTER: LocalDate = LocalDate.of(2027, 1, 1)
    }
}
