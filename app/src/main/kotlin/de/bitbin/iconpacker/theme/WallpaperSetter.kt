package de.bitbin.iconpacker.theme

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import kotlin.math.max
import kotlin.math.roundToInt

enum class WallpaperTarget(val label: String, val flags: Int) {
    HOME("Home screen", WallpaperManager.FLAG_SYSTEM),
    LOCK("Lock screen", WallpaperManager.FLAG_LOCK),
    BOTH("Home and lock screen", WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK),
}

/**
 * Sets a photo the user picked (photo picker / gallery URI) as the wallpaper.
 * The image is decoded at roughly screen size and center-cropped to the
 * screen's aspect ratio, so huge camera photos neither exhaust memory nor
 * end up framed by HyperOS's own (often odd) default crop.
 */
object WallpaperSetter {

    fun set(context: Context, uri: Uri, target: WallpaperTarget): Result<Unit> = runCatching {
        val wm = WallpaperManager.getInstance(context)
        val metrics = context.resources.displayMetrics
        // Portrait screen size, regardless of current orientation.
        val screenW = minOf(metrics.widthPixels, metrics.heightPixels)
        val screenH = maxOf(metrics.widthPixels, metrics.heightPixels)

        val bitmap = decodeCropped(context, uri, screenW, screenH)
        try {
            wm.setBitmap(bitmap, null, true, target.flags)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeCropped(context: Context, uri: Uri, targetW: Int, targetH: Int): Bitmap {
        val decoded: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                // Downsample so the short side still covers the target (no upscaling blur).
                val scale = max(
                    targetW.toFloat() / info.size.width,
                    targetH.toFloat() / info.size.height,
                ).coerceAtMost(1f)
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        } else {
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                ?: error("Could not read the image")
        }
        return centerCrop(decoded, targetW, targetH)
    }

    /** Scales to cover targetW x targetH, then crops the overflow equally from both sides. */
    private fun centerCrop(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = max(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
        val scaledW = (src.width * scale).roundToInt().coerceAtLeast(targetW)
        val scaledH = (src.height * scale).roundToInt().coerceAtLeast(targetH)
        val scaled = if (scaledW != src.width || scaledH != src.height) {
            Bitmap.createScaledBitmap(src, scaledW, scaledH, true).also { if (it !== src) src.recycle() }
        } else {
            src
        }
        val x = (scaled.width - targetW) / 2
        val y = (scaled.height - targetH) / 2
        if (x == 0 && y == 0 && scaled.width == targetW && scaled.height == targetH) return scaled
        return Bitmap.createBitmap(scaled, x, y, targetW, targetH).also { if (it !== scaled) scaled.recycle() }
    }
}
