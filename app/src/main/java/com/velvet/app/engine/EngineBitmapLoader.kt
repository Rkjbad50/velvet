package com.velvet.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Resilient Media3 [BitmapLoader] backed by Coil's shared memory + disk cache.
 *
 * Ensures notification panel and lock-screen media widgets always display cover art
 * even when the device is idle/Doze — serving directly from disk/memory cache when
 * available and retrying transient network failures once.
 */
@OptIn(UnstableApi::class)
internal class EngineBitmapLoader(context: Context) : BitmapLoader {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            runCatching {
                val bmp = BitmapFactory.decodeByteArray(data, 0, data.size)
                    ?: throw IllegalArgumentException("Could not decode bitmap bytes")
                future.set(bmp)
            }.onFailure(future::setException)
        }
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val loaded = fetchBitmap(uri) ?: run {
                delay(350L)
                fetchBitmap(uri)
            }
            if (loaded != null) {
                future.set(loaded)
            } else {
                future.setException(IllegalStateException("Failed to load artwork: $uri"))
            }
        }
        return future
    }

    private suspend fun fetchBitmap(uri: Uri): Bitmap? = runCatching {
        val loader = SingletonImageLoader.get(appContext)
        val request = ImageRequest.Builder(appContext)
            .data(uri.toString())
            .size(MAX_ARTWORK_PX, MAX_ARTWORK_PX)
            .precision(Precision.INEXACT)
            .allowHardware(false) // Notification/lock-screen RemoteViews require software bitmaps
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
        val result = loader.execute(request)
        if (result is SuccessResult) result.image.toBitmap() else null
    }.getOrNull()

    fun release() {
        scope.cancel()
    }

    private companion object {
        const val MAX_ARTWORK_PX = 512
    }
}
