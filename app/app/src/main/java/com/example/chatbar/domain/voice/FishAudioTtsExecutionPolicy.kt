package com.example.chatbar.domain.voice

import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import okhttp3.OkHttpClient
import okhttp3.Request

/** Recheck billing intent after client queues, immediately before each network exchange. */
internal object FishAudioTtsExecutionPolicy {
    private data class Selection(val modelId: String)

    fun captureSelection(builder: Request.Builder, modelId: String): Request.Builder =
        builder.tag(Selection::class.java, Selection(modelId))

    fun protect(
        client: OkHttpClient,
        today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) }
    ): OkHttpClient = client.newBuilder()
        // Append after caller middleware. Network interceptors run after dispatcher/connection
        // waits, and run again for redirects and other follow-up exchanges, unlike application ones.
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val selection = request.tag(Selection::class.java)
            if (selection != null ||
                (request.method == "POST" && request.url.encodedPath.endsWith("/v1/tts"))
            ) {
                val model = selection?.modelId
                    ?: throw IOException("Fish Audio 缺少已确认的请求模型；未发送语音请求。")
                if (request.headers.values("model") != listOf(model)) {
                    throw IOException("Fish Audio 请求模型与已确认的选择不一致；未发送语音请求。")
                }
                val canonical = try {
                    FishAudioTtsModels.requestModel(model, today())
                } catch (error: IllegalArgumentException) {
                    // Async OkHttp interceptors must fail with IOException, not an unchecked
                    // exception which can escape the callback and crash the worker process.
                    throw IOException(error.message, error)
                }
                if (canonical != model) {
                    throw IOException("Fish Audio 请求模型尚未规范化；未发送语音请求。")
                }
            }
            chain.proceed(request)
        }
        .build()
}
