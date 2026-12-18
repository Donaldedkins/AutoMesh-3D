package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.core.graphics.scale
import com.example.model.CapturedAngleImage
import com.example.model.CarAngleSlot
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 4GB-RAM-safe image preprocessing pipeline:
 * 1. Subsamples decoded bitmaps via inSampleSize before full allocation.
 * 2. Resizes strictly to max 1024px along longest edge.
 * 3. Optional auto-crop around vehicle subject using border-contrast saliency.
 * 4. Optional glare & exposure normalization across views for glossy paint, glass & wheel wells.
 * 5. Compresses output to JPEG 0.85 and recycles intermediate bitmaps immediately.
 */
class ImagePreprocessor(private val context: Context) {

  companion object {
    private const val TAG = "ImagePreprocessor"
    const val MAX_DIMENSION_PX = 1024
    const val JPEG_QUALITY = 85
  }

  private val capturesDir: File
    get() = File(context.filesDir, "captures").apply { mkdirs() }

  suspend fun processAndSave(
    uri: Uri,
    slot: CarAngleSlot,
    autoCrop: Boolean,
    glareNormalize: Boolean,
  ): CapturedAngleImage =
    withContext(Dispatchers.IO) {
      val raw = decodeSubsampled(uri, MAX_DIMENSION_PX)
      var working: Bitmap = raw
      var cropped = false
      var glareReduced = 0
      var meanLuma = 128

      try {
        working = downscaleToMax(working, MAX_DIMENSION_PX)

        if (autoCrop) {
          val cropResult = autoCropVehicle(working)
          if (cropResult !== working) {
            working.recycle()
            working = cropResult
            cropped = true
          }
          working = downscaleToMax(working, MAX_DIMENSION_PX)
        }

        if (glareNormalize) {
          val stats = normalizeGlareAndExposure(working)
          meanLuma = stats.first
          glareReduced = stats.second
        } else {
          meanLuma = computeMeanLuma(working)
        }

        val outFile = File(capturesDir, "angle_${slot.degrees}.jpg")
        FileOutputStream(outFile).use { fos ->
          working.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
        }

        CapturedAngleImage(
          slot = slot,
          filePath = outFile.absolutePath,
          width = working.width,
          height = working.height,
          sizeKb = ((outFile.length() / 1024L).toInt()).coerceAtLeast(1),
          meanLuma = meanLuma,
          glareReducedPercent = glareReduced,
          croppedToSubject = cropped,
        )
      } finally {
        if (!working.isRecycled) {
          working.recycle()
        }
      }
    }

  suspend fun loadForInference(path: String, maxSize: Int = MAX_DIMENSION_PX): Bitmap =
    withContext(Dispatchers.IO) {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(path, bounds)
      val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxSize, maxSize)
      val opts =
        BitmapFactory.Options().apply {
          inSampleSize = sample
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
      val bmp =
        BitmapFactory.decodeFile(path, opts)
          ?: throw IllegalStateException("Failed to decode image at $path")
      downscaleToMax(bmp, maxSize)
    }

  fun deleteCapture(slot: CarAngleSlot) {
    val file = File(capturesDir, "angle_${slot.degrees}.jpg")
    if (file.exists()) file.delete()
  }

  fun clearAllCaptures() {
    capturesDir.listFiles()?.forEach { it.delete() }
  }

  private fun decodeSubsampled(uri: Uri, targetMax: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { stream ->
      BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
      throw IllegalArgumentException("Invalid image stream for URI: $uri")
    }
    val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetMax, targetMax)
    val opts =
      BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = true
      }
    val decoded =
      context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, opts)
      } ?: throw IllegalStateException("Unable to decode image from $uri")

    return if (decoded.isMutable) decoded
    else {
      val copy = decoded.copy(Bitmap.Config.ARGB_8888, true)
      decoded.recycle()
      copy
    }
  }

  private fun calculateInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
    var inSampleSize = 1
    if (srcH > reqH || srcW > reqW) {
      val halfH = srcH / 2
      val halfW = srcW / 2
      while (halfH / inSampleSize >= reqH && halfW / inSampleSize >= reqW) {
        inSampleSize *= 2
      }
    }
    return inSampleSize
  }

  private fun downscaleToMax(src: Bitmap, maxDim: Int): Bitmap {
    val w = src.width
    val h = src.height
    if (w <= maxDim && h <= maxDim) return src
    val scale = maxDim.toFloat() / max(w, h).toFloat()
    val newW = (w * scale).roundToInt().coerceAtLeast(1)
    val newH = (h * scale).roundToInt().coerceAtLeast(1)
    val resized = src.scale(newW, newH, filter = true)
    if (resized !== src) src.recycle()
    return resized
  }

  /**
   * Finds the dominant foreground car silhouette relative to outer border color/luma,
   * and crops cleanly with an 8% studio margin so off-center cars align for 3D reconstruction.
   */
  private fun autoCropVehicle(src: Bitmap): Bitmap {
    val w = src.width
    val h = src.height
    if (w < 64 || h < 64) return src

    val step = max(1, min(w, h) / 96)
    val pixels = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)

    // Estimate background color from top corners & side borders
    var bgR = 0L
    var bgG = 0L
    var bgB = 0L
    var bgCount = 0L
    for (x in 0 until w step step) {
      for (y in listOf(0, step, h - 1 - step, h - 1)) {
        val c = pixels[y * w + x]
        bgR += (c shr 16) and 0xFF
        bgG += (c shr 8) and 0xFF
        bgB += c and 0xFF
        bgCount++
      }
    }
    val avgR = (bgR / bgCount).toInt()
    val avgG = (bgG / bgCount).toInt()
    val avgB = (bgB / bgCount).toInt()

    var minX = w
    var minY = h
    var maxX = 0
    var maxY = 0
    var fgHits = 0

    for (y in 0 until h step step) {
      for (x in 0 until w step step) {
        val c = pixels[y * w + x]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        val dist = abs(r - avgR) + abs(g - avgG) + abs(b - avgB)
        // Center prior + border difference
        val nx = (x.toFloat() / w) - 0.5f
        val ny = (y.toFloat() / h) - 0.52f
        val inCore = (nx * nx + ny * ny) < 0.14f
        if (dist > 62 || (inCore && dist > 32)) {
          if (x < minX) minX = x
          if (x > maxX) maxX = x
          if (y < minY) minY = y
          if (y > maxY) maxY = y
          fgHits++
        }
      }
    }

    if (fgHits < 25 || maxX <= minX || maxY <= minY) return src

    val boxW = maxX - minX
    val boxH = maxY - minY
    // Only crop if the detected subject is meaningfully smaller than full frame
    if (boxW > w * 0.92f && boxH > h * 0.92f) return src
    if (boxW < w * 0.18f || boxH < h * 0.15f) return src

    val padX = (boxW * 0.10f).roundToInt()
    val padY = (boxH * 0.12f).roundToInt()
    val cropX = (minX - padX).coerceAtLeast(0)
    val cropY = (minY - padY).coerceAtLeast(0)
    val cropR = (maxX + padX).coerceAtMost(w)
    val cropB = (maxY + padY).coerceAtMost(h)
    val outW = (cropR - cropX).coerceAtLeast(32)
    val outH = (cropB - cropY).coerceAtLeast(32)

    return Bitmap.createBitmap(src, cropX, cropY, outW, outH, Matrix(), true)
  }

  /**
   * Cross-view glare & exposure normalization:
   * - Compresses harsh specular paint & glass glare highlights (> 218 luma)
   * - Lifts crushed dark wheel-well & grille shadows (< 36 luma)
   * - Aligns midtone exposure toward target mean luma 126
   * Returns Pair(finalMeanLuma, glareReducedPercent).
   */
  private fun normalizeGlareAndExposure(bmp: Bitmap): Pair<Int, Int> {
    val w = bmp.width
    val h = bmp.height
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)

    var lumaSum = 0L
    var glarePixels = 0
    for (i in pixels.indices) {
      val c = pixels[i]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      val y = (r * 77 + g * 150 + b * 29) shr 8
      lumaSum += y
      if (y > 224) glarePixels++
    }
    val initialMean = (lumaSum / pixels.size.coerceAtLeast(1)).toFloat().coerceIn(20f, 235f)
    val gamma = (126f / initialMean).coerceIn(0.68f, 1.48f)
    val exposureGain = gamma.pow(0.55f)

    // Precompute 256-entry LUT for ultra-fast, zero-allocation pixel pass
    val lut = IntArray(256)
    for (v in 0..255) {
      var fv = (v * exposureGain)
      // Shadow lift for wheel wells & underbody trims
      if (fv < 42f) {
        fv += (42f - fv) * 0.24f
      }
      // Soft specular shoulder roll-off for glossy paint & windshield glare
      if (fv > 205f) {
        val excess = fv - 205f
        fv = 205f + (excess / (1f + excess * 0.032f))
      }
      lut[v] = fv.roundToInt().coerceIn(0, 255)
    }

    var finalSum = 0L
    for (i in pixels.indices) {
      val c = pixels[i]
      val a = (c ushr 24) and 0xFF
      val r = lut[(c shr 16) and 0xFF]
      val g = lut[(c shr 8) and 0xFF]
      val b = lut[c and 0xFF]
      pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
      finalSum += (r * 77 + g * 150 + b * 29) shr 8
    }

    if (bmp.isMutable) {
      bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    } else {
      Log.w(TAG, "Bitmap was immutable during glare normalization")
    }

    val finalMean = (finalSum / pixels.size.coerceAtLeast(1)).toInt()
    val glarePct = ((glarePixels * 100f) / pixels.size.coerceAtLeast(1)).roundToInt().coerceIn(0, 100)
    return Pair(finalMean, glarePct)
  }

  private fun computeMeanLuma(bmp: Bitmap): Int {
    val w = bmp.width
    val h = bmp.height
    var sum = 0L
    var count = 0L
    val step = max(1, min(w, h) / 48)
    for (y in 0 until h step step) {
      for (x in 0 until w step step) {
        val c = bmp.getPixel(x, y)
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        sum += (r * 77 + g * 150 + b * 29) shr 8
        count++
      }
    }
    return (sum / count.coerceAtLeast(1L)).toInt()
  }
}
