package com.velvet.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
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
 * Resilient Media3 [BitmapLoader] for both AOSP and OEM skins (ColorOS/OxygenOS/Realme UI).
 *
 * Strategy:
 * 1. Try Coil's shared memory + disk cache first (returns ARGB_8888 software [Bitmap] for RemoteViews).
 * 2. Retry once after a short delay on transient idle/network hiccups.
 * 3. Fall back to Media3's [DataSourceBitmapLoader] so ColorOS / OEM SystemUI media controls
 *    still receive a valid software bitmap even when Coil is cold or busy.
 */
@OptIn(UnstableApi::class)
internal class EngineBitmapLoader(context: Context) : BitmapLoader {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fallbackLoader = DataSourceBitmapLoader.Builder(appContext).build()

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/") || fallbackLoader.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            runCatching {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                    ?: throw IllegalArgumentException("Could not decode bitmap bytes")
                future.set(ensureSoftwareArgb8888(bmp))
            }.onFailure(future::setException)
        }
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val loaded = fetchFromCoil(uri) ?: run {
                delay(250L)
                fetchFromCoil(uri)
            } ?: fetchFromDataSource(uri)

            if (loaded != null) {
                future.set(ensureSoftwareArgb8888(loaded))
            } else {
                future.setException(IllegalStateException("Failed to load artwork: $uri"))
            }
        }
        return future
    }

    private suspend fun fetchFromCoil(uri: Uri): Bitmap? = runCatching {
        val loader = SingletonImageLoader.get(appContext)
        val request = ImageRequest.Builder(appContext)
            .data(uri.toString())
            .size(MAX_ARTWORK_PX, MAX_ARTWORK_PX)
            .precision(Precision.INEXACT)
            .allowHardware(false) // Required for Notification / Lock-screen RemoteViews on ColorOS & AOSP
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
        val result = loader.execute(request)
        if (result is SuccessResult) result.image.toBitmap() else null
    }.getOrNull()

    private fun fetchFromDataSource(uri: Uri): Bitmap? = runCatching {
        fallbackLoader.loadBitmap(uri).get(5, java.util.concurrent.TimeUnit.SECONDS)
    }.getOrNull()

    private fun ensureSoftwareArgb8888(bmp: Bitmap): Bitmap {
        if (bmp.config == Bitmap.Config.ARGB_8888 && !bmp.isRecycled) return bmp
        return bmp.copy(Bitmap.Config.ARGB_8888, false) ?: bmp
    }

    fun release() {
        scope.cancel()
    }

    private companion object {
        const val MAX_ARTWORK_PX = 512
    }
}
