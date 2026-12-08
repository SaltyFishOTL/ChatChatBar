package com.example.chatbar.ui.imageprompt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.intercept.Interceptor
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.size.Precision
import coil.size.Scale
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

private val studioImageDispatcher = Dispatchers.IO.limitedParallelism(2)
private val studioThumbnailWriter = Dispatchers.IO.limitedParallelism(1)
private const val GENERATED_IMAGE_KEY = "studio-generated:"

internal fun createStudioImageLoader(context: Context, scope: CoroutineScope): ImageLoader {
    val cache by lazy {
        DiskCache.Builder().directory(File(context.cacheDir, "studio_image_cache"))
            .maxSizeBytes(64L * 1024 * 1024).build()
    }
    lateinit var loader: ImageLoader
    loader = ImageLoader.Builder(context)
        .dispatcher(studioImageDispatcher)
        .memoryCache {
            MemoryCache.Builder(context).maxSizeBytes(24 * 1024 * 1024)
                .strongReferencesEnabled(true).weakReferencesEnabled(false).build()
        }
        .diskCache { cache }
        .components {
            add(StudioThumbnailDiskInterceptor(scope, { loader.memoryCache }, { cache }))
        }
        .build()
    return loader
}

/** Coil's File fetcher does not persist sampled local images on its own. */
@OptIn(coil.annotation.ExperimentalCoilApi::class)
private class StudioThumbnailDiskInterceptor(
    private val scope: CoroutineScope,
    private val memoryCache: () -> MemoryCache?,
    private val diskCache: () -> DiskCache
) : Interceptor {
    private val pendingWrites = Semaphore(12)

    override suspend fun intercept(chain: Interceptor.Chain): coil.request.ImageResult {
        val original = chain.request
        val source = original.data as? File ?: return chain.proceed(original)
        val requestedKey = original.diskCacheKey ?: return chain.proceed(original)
        val immutable = requestedKey.startsWith(GENERATED_IMAGE_KEY)
        if (immutable && memoryCache()?.get(MemoryCache.Key(requestedKey)) != null) return chain.proceed(original)
        return withContext(studioImageDispatcher) {
            val stamp = try {
                Files.readAttributes(source.toPath(), BasicFileAttributes::class.java)
            } catch (_: NoSuchFileException) {
                return@withContext chain.proceed(original)
            }
            if (!stamp.isRegularFile) return@withContext chain.proceed(original)
            // Restore can replace the private file at an existing path across process restarts.
            val key = "$requestedKey:${stamp.size()}:${stamp.lastModifiedTime()}:${stamp.fileKey()}"
            val request = if (immutable) original else original.newBuilder().memoryCacheKey(key).diskCacheKey(key).build()
            if (!immutable && memoryCache()?.get(MemoryCache.Key(key)) != null) {
                return@withContext chain.proceed(request)
            }
            val disk = diskCache()
            val snapshot = runCatching { disk.openSnapshot(key) }.getOrNull()
            if (snapshot != null) {
                val result = snapshot.use {
                    chain.proceed(request.newBuilder().data(it.data.toFile()).build())
                }
                if (result is SuccessResult) return@withContext result
                runCatching { disk.remove(key) }
            }
            val result = chain.proceed(request)
            if (result is SuccessResult && result.dataSource != coil.decode.DataSource.MEMORY_CACHE) {
                val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                if (bitmap != null && pendingWrites.tryAcquire()) {
                    scope.launch(studioThumbnailWriter) { writeThumbnail(disk, key, bitmap) }
                        .invokeOnCompletion { pendingWrites.release() }
                }
            }
            result
        }
    }

    private fun writeThumbnail(disk: DiskCache, key: String, bitmap: Bitmap) {
        val editor = runCatching { disk.openEditor(key) }.getOrNull() ?: return
        try {
            val written = editor.data.toFile().outputStream().buffered().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (written) editor.commit() else editor.abort()
        } catch (error: Exception) {
            runCatching { editor.abort() }
            Log.w("NovelAiHistoryThumbnail", "Thumbnail disk write failed", error)
        }
    }
}

internal fun historyThumbnailRequest(
    context: Context, path: String, edgePx: Int, crop: Boolean = true
): ImageRequest = studioThumbnailRequest(context, File(path), edgePx, edgePx, crop)

internal fun studioThumbnailRequest(
    context: Context, file: File, widthPx: Int, heightPx: Int, crop: Boolean,
    immutable: Boolean = true
): ImageRequest {
    val key = "${if (immutable) GENERATED_IMAGE_KEY else "studio-file:"}${widthPx}x$heightPx:$crop:${file.path}"
    return ImageRequest.Builder(context)
        .data(file)
        .size(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1))
        .scale(if (crop) Scale.FILL else Scale.FIT)
        .precision(Precision.EXACT)
        .memoryCacheKey(key)
        .diskCacheKey(key)
        .allowHardware(false)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.DISABLED)
        .crossfade(false)
        .build()
}

@Composable
internal fun NovelAiHistoryThumbnail(
    path: String,
    contentDescription: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.background(ChatBarTheme.colors.surfaceSubtle),
        contentAlignment = Alignment.Center
    ) {
        if (path.startsWith(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX)) {
            CbText("仅元数据", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            return@BoxWithConstraints
        }
        val edgePx = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val request = remember(context, path, edgePx) { historyThumbnailRequest(context, path, edgePx) }
        var failed by remember(path, edgePx) { mutableStateOf(false) }
        AsyncImage(
            model = request,
            imageLoader = imageLoader,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onLoading = { failed = false },
            onSuccess = { failed = false },
            onError = {
                failed = true
                Log.w("NovelAiHistoryThumbnail", "History thumbnail decode failed", it.result.throwable)
            }
        )
        if (failed) {
            CbText("图片加载失败", color = ChatBarTheme.colors.warning, style = ChatBarTheme.typography.caption)
        }
    }
}
