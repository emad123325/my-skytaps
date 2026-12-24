package io.github.himanshujain112.skytaps.control

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.Display
import androidx.core.graphics.scale
import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Optional, in-memory images. Nothing is captured until an explicitly enabled voice session connects. */
internal fun PhoneService.frames(): Flow<String> = flow {
    var last: String? = null
    while (currentCoroutineContext().isActive) {
        val jpeg = withContext(Dispatchers.Main.immediate) {
            try {
                val before = readScreen()
                if (!before.allowImage || visualPlanning || privateInteraction) return@withContext null
                val shot = capture(before.view.window) ?: return@withContext null
                val encoded = shot.hardwareBuffer.use { withContext(Dispatchers.Default) { shot.encode() } }
                val after = readScreen()
                encoded.takeIf { !privateInteraction && after.allowImage && before.view == after.view }
            } catch (_: UserNotice) {
                null // Locked, private, inaccessible or protected.
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null // A window can disappear during capture or rotation.
            }
        }
        if (jpeg != null && jpeg != last) emit(jpeg)
        last = jpeg
        delay(450)
    }
}

internal data class VisualFrame(val jpeg: String, val viewport: Box)

internal suspend fun PhoneService.visualFrame(screen: Screen): VisualFrame? {
    val before = readScreen()
    if (privateInteraction || !before.allowImage || before.view != screen) return null
    val shot = capture(screen.window) ?: return null
    val frame = shot.hardwareBuffer.use { buffer ->
        val viewport = if (Build.VERSION.SDK_INT >= 34) {
            val rect = Rect()
            windows.firstOrNull { it.id == screen.window }?.getBoundsInScreen(rect) ?: return null
            if (rect.width() != buffer.width || rect.height() != buffer.height) return null
            Box(rect.left, rect.top, rect.right, rect.bottom)
        } else Box(0, 0, buffer.width, buffer.height)
        val data = withContext(Dispatchers.Default) { shot.encode() } ?: return null
        VisualFrame(data, viewport)
    }
    val after = readScreen()
    return frame.takeIf { !privateInteraction && after.allowImage && after.view == screen }
}

private suspend fun PhoneService.capture(window: Int): AccessibilityService.ScreenshotResult? =
    suspendCancellableCoroutine { continuation ->
        val listener = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                continuation.resume(result) { _, value, _ -> value.hardwareBuffer.close() }
            }
            override fun onFailure(errorCode: Int) = continuation.resume(null)
        }
        if (Build.VERSION.SDK_INT >= 34) takeScreenshotOfWindow(window, mainExecutor, listener)
        else takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, listener)
    }

private fun AccessibilityService.ScreenshotResult.encode(): String? {
    val hardware = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace) ?: return null
    try {
        val scale = minOf(1f, 768f / maxOf(hardware.width, hardware.height))
        val image = hardware.scale((hardware.width * scale).roundToInt().coerceAtLeast(1),
            (hardware.height * scale).roundToInt().coerceAtLeast(1), true)
        try {
            val gridded = image.withCoordinateGrid()
            try {
                val out = ByteArrayOutputStream()
                if (!gridded.compress(Bitmap.CompressFormat.JPEG, 52, out) || out.size() > 380_000) return null
                return Base64.getEncoder().encodeToString(out.toByteArray())
            } finally {
                if (gridded !== image) gridded.recycle()
            }
        } finally {
            if (image !== hardware) image.recycle()
        }
    } finally {
        hardware.recycle()
    }
}

/** Draws a subtle normalized 0..1000 coordinate grid on the outgoing JPEG copy only (never on the user screen). */
private fun Bitmap.withCoordinateGrid(): Bitmap {
    val copy = copy(Bitmap.Config.ARGB_8888, true) ?: return this
    val canvas = Canvas(copy)
    val w = copy.width.toFloat()
    val h = copy.height.toFloat()
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 0, 220, 255)
        strokeWidth = 1.2f
    }
    val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255)
        textSize = (minOf(w, h) * 0.026f).coerceIn(11f, 20f)
    }
    for (v in 100..900 step 100) {
        val gx = (v / 1000f) * w
        val gy = (v / 1000f) * h
        canvas.drawLine(gx, 0f, gx, h, linePaint)
        canvas.drawLine(0f, gy, w, gy, linePaint)
        val tag = v.toString()
        val tw = textPaint.measureText(tag)
        val th = textPaint.textSize
        if (v % 200 == 0) {
            canvas.drawRect(gx + 2f, 2f, gx + tw + 6f, th + 5f, labelBg)
            canvas.drawText(tag, gx + 4f, th + 2f, textPaint)
            canvas.drawRect(2f, gy - th, tw + 6f, gy + 2f, labelBg)
            canvas.drawText(tag, 4f, gy - 1f, textPaint)
        }
    }
    return copy
}
