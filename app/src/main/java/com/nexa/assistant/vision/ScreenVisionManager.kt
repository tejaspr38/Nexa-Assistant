package com.nexa.assistant.vision

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import java.io.ByteArrayOutputStream

object ScreenVisionManager {

    private var projectionResultCode: Int = Activity.RESULT_CANCELED
    private var projectionData: Intent? = null
    private var activeProjection: MediaProjection? = null
    private var pendingPermissionCallback: ((Boolean) -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun hasConsent(): Boolean = projectionResultCode == Activity.RESULT_OK && projectionData != null

    fun setConsent(resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            release()
            projectionResultCode = resultCode
            projectionData = data
        }
        pendingPermissionCallback?.invoke(hasConsent())
        pendingPermissionCallback = null
    }

    fun requestConsent(context: Context, onResult: (Boolean) -> Unit) {
        if (hasConsent()) {
            onResult(true)
            return
        }
        pendingPermissionCallback = onResult
        val intent = Intent(context, ScreenCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun release() {
        try {
            activeProjection?.stop()
        } catch (_: Exception) {
        }
        activeProjection = null
    }

    private fun getOrCreateProjection(context: Context): MediaProjection? {
        activeProjection?.let { return it }
        val data = projectionData ?: return null
        if (projectionResultCode != Activity.RESULT_OK) return null
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            mgr.getMediaProjection(projectionResultCode, data)
        } catch (_: SecurityException) {
            // Android 14+ single-use token expired or FGS mediaProjection not active
            projectionResultCode = Activity.RESULT_CANCELED
            projectionData = null
            null
        } ?: return null

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (activeProjection === projection) {
                    activeProjection = null
                }
            }
        }, mainHandler)

        activeProjection = projection
        return projection
    }

    suspend fun captureScreenPng(context: Context): ByteArray? {
        val projection = getOrCreateProjection(context) ?: return null
        val deferred = CompletableDeferred<ByteArray?>()

        val dm = context.resources.displayMetrics
        val width = dm.widthPixels
        val height = dm.heightPixels
        val density = dm.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        var vDisplay: VirtualDisplay? = null
        try {
            vDisplay = projection.createVirtualDisplay(
                "NexaScreenCapture",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
        } catch (_: Exception) {
            reader.close()
            return null
        }

        mainHandler.postDelayed({
            var bmp: Bitmap? = null
            try {
                val img = reader.acquireLatestImage()
                if (img != null) {
                    val plane = img.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    bmp = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.copyPixelsFromBuffer(buffer)
                    img.close()

                    val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
                    val out = ByteArrayOutputStream()
                    cropped.compress(Bitmap.CompressFormat.PNG, 85, out)
                    cropped.recycle()
                    deferred.complete(out.toByteArray())
                } else {
                    deferred.complete(null)
                }
            } catch (_: Exception) {
                deferred.complete(null)
            } finally {
                bmp?.recycle()
                vDisplay.release()
                reader.close()
            }
        }, 320L)

        return deferred.await()
    }
}
