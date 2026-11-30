package com.example.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import com.example.domain.model.DetectionSource
import com.example.domain.model.DocumentDetectionStatus
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScanMode
import com.example.service.ai.GeminiCornerResult
import com.example.service.ai.GeminiDocumentCornerDetector
import com.example.service.scanner.DocumentAutoCropper
import com.example.service.scanner.DocumentCropResult
import com.example.service.scanner.DocumentDetectorService
import com.example.service.scanner.QuadGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SmartDetectionOutcome(
    val corners: QuadPoints,
    val status: DocumentDetectionStatus,
    val confidence: Float,
    val source: DetectionSource,
    val diagnostic: String
)

class ImageProcessingService(
    private val context: Context,
    private val documentDetectorService: DocumentDetectorService = DocumentDetectorService(),
    private val documentAutoCropper: DocumentAutoCropper = DocumentAutoCropper(documentDetectorService),
    private val geminiCornerDetector: GeminiDocumentCornerDetector = GeminiDocumentCornerDetector()
) {

    suspend fun copyUriToFile(uri: Uri, targetFile: File): File = withContext(Dispatchers.IO) {
        val bitmap = decodeUriOriented(uri, maxDimension = 2400)
            ?: error("Could not decode selected image")
        try {
            FileOutputStream(targetFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
            }
            runCatching {
                val exif = ExifInterface(targetFile.absolutePath)
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                exif.saveAttributes()
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        targetFile
    }

    /**
     * Applies camera/EXIF rotation directly to [file] BEFORE Gemini detection or cropping so the
     * stored image is permanently upright in true width x height pixel orientation.
     */
    suspend fun normalizeImageFileOrientation(file: File, maxDimension: Int = 2400): Boolean =
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext false
            val exif = runCatching { ExifInterface(file.absolutePath) }.getOrNull()
            val orientation = exif?.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            ) ?: ExifInterface.ORIENTATION_NORMAL

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val needsRotation = orientation != ExifInterface.ORIENTATION_NORMAL &&
                orientation != ExifInterface.ORIENTATION_UNDEFINED
            val needsScale = max(bounds.outWidth, bounds.outHeight) > maxDimension
            if (!needsRotation && !needsScale) return@withContext true

            val upright = decodeFileScaled(file.absolutePath, maxDimension = maxDimension)
                ?: return@withContext false
            try {
                FileOutputStream(file).use { out ->
                    upright.compress(Bitmap.CompressFormat.JPEG, 94, out)
                }
                runCatching {
                    val savedExif = ExifInterface(file.absolutePath)
                    savedExif.setAttribute(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL.toString()
                    )
                    savedExif.saveAttributes()
                }
                true
            } finally {
                if (!upright.isRecycled) upright.recycle()
            }
        }

    suspend fun decodeFileScaled(path: String, maxDimension: Int = 2000): Bitmap? =
        withContext(Dispatchers.IO) {
            val file = File(path)
            if (!file.exists()) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            var decoded: Bitmap? = null
            for (attempt in 0..2) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    decoded = BitmapFactory.decodeFile(path, opts)
                    if (decoded != null) break
                } catch (_: OutOfMemoryError) {
                    sample *= 2
                }
            }
            decoded?.let { bmp ->
                applyExifOrientation(bmp, runCatching { ExifInterface(path) }.getOrNull())
            }
        }

    suspend fun decodeUriOriented(uri: Uri, maxDimension: Int = 2200): Bitmap? =
        withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            var decoded: Bitmap? = null
            for (attempt in 0..2) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                    if (decoded != null) break
                } catch (_: OutOfMemoryError) {
                    sample *= 2
                }
            }
            val result = decoded ?: return@withContext null
            val exif = context.contentResolver.openInputStream(uri)?.use { stream ->
                runCatching { ExifInterface(stream) }.getOrNull()
            }
            applyExifOrientation(result, exif)
        }

    /**
     * Runs automatic 4-corner detection + perspective crop with safe fallback on low-contrast or unclear photos.
     */
    suspend fun detectAndAutoCrop(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT,
        liveHint: QuadPoints? = null,
        maxOutputDimension: Int = DocumentAutoCropper.DEFAULT_MAX_OUTPUT_DIMENSION
    ): DocumentCropResult = withContext(Dispatchers.Default) {
        documentAutoCropper.detectAndCrop(
            source = bitmap,
            scanMode = scanMode,
            maxOutputDimension = maxOutputDimension,
            liveHint = liveHint
        )
    }

    /**
     * Post-capture AI Smart Auto-Crop pipeline on an already-upright [bitmap]:
     * 1. Queries Gemini vision (Firebase AI Logic + App Check) for exact 4 outer corners.
     * 2. Falls back cleanly to on-device OpenCV or safe default inset corners while returning
     *    explicit diagnostic status so the caller knows whether AI or fallback ran.
     */
    suspend fun detectSmartCornersWithAi(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): SmartDetectionOutcome {
        return when (val aiResult = geminiCornerDetector.detectCornersDetailed(bitmap, scanMode)) {
            is GeminiCornerResult.Success -> {
                SmartDetectionOutcome(
                    corners = aiResult.corners,
                    status = DocumentDetectionStatus.AUTO_DETECTED,
                    confidence = 0.96f,
                    source = DetectionSource.GEMINI_AI,
                    diagnostic = "AI Smart Crop (Gemini Vision)"
                )
            }
            is GeminiCornerResult.FallbackRequired -> {
                val fallbackResult = detectAndAutoCrop(
                    bitmap = bitmap,
                    scanMode = scanMode,
                    maxOutputDimension = 1400
                )
                if (!fallbackResult.croppedBitmap.isRecycled) {
                    fallbackResult.croppedBitmap.recycle()
                }
                if (fallbackResult.isAutoDetected) {
                    SmartDetectionOutcome(
                        corners = fallbackResult.corners,
                        status = fallbackResult.status,
                        confidence = fallbackResult.confidence,
                        source = DetectionSource.OPENCV_FALLBACK,
                        diagnostic = "On-device edge crop (${aiResult.reason})"
                    )
                } else {
                    SmartDetectionOutcome(
                        corners = fallbackResult.corners,
                        status = fallbackResult.status,
                        confidence = fallbackResult.confidence,
                        source = DetectionSource.DEFAULT_INSET_FALLBACK,
                        diagnostic = "Default crop (${aiResult.reason}) — tap Crop to adjust"
                    )
                }
            }
        }
    }

    /**
     * Detects document corners using OpenCV multi-channel pipeline.
     * Returns null when no reliable paper boundary is found.
     */
    suspend fun detectDocumentCorners(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): QuadPoints? = withContext(Dispatchers.Default) {
        documentDetectorService.detectCornersInBitmap(bitmap, scanMode)
    }

    suspend fun renderEditedBitmap(
        rawPath: String,
        corners: QuadPoints,
        rotationDegrees: Int,
        filter: ScanFilter,
        brightness: Float,
        contrast: Float,
        maxDimension: Int = 1800
    ): Bitmap? = withContext(Dispatchers.Default) {
        val source = decodeFileScaled(rawPath, maxDimension) ?: return@withContext null
        try {
            renderEditedFromBitmap(source, corners, rotationDegrees, filter, brightness, contrast)
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    suspend fun renderEditedFromBitmap(
        source: Bitmap,
        corners: QuadPoints,
        rotationDegrees: Int,
        filter: ScanFilter,
        brightness: Float,
        contrast: Float
    ): Bitmap = withContext(Dispatchers.Default) {
        val warped = warpPerspective(source, corners)

        val rotated = if (rotationDegrees % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(warped, 0, 0, warped.width, warped.height, matrix, true).also {
                if (it !== warped && warped !== source) warped.recycle()
            }
        } else {
            warped
        }

        val enhanced = applyEnhancements(rotated, filter, brightness, contrast)
        if (enhanced !== rotated && rotated !== source) rotated.recycle()
        enhanced
    }

    fun warpPerspective(
        source: Bitmap,
        corners: QuadPoints,
        maxOutputDimension: Int = DocumentAutoCropper.DEFAULT_MAX_OUTPUT_DIMENSION
    ): Bitmap {
        return documentAutoCropper.cropWithCorners(
            source = source,
            corners = corners,
            maxOutputDimension = maxOutputDimension
        )
    }

    fun applyEnhancements(
        source: Bitmap,
        filter: ScanFilter,
        brightness: Float,
        contrast: Float
    ): Bitmap {
        return when (filter) {
            ScanFilter.ORIGINAL -> applyColorMatrix(source, brightness, contrast, saturation = 1f)
            ScanFilter.AUTO_ENHANCE -> applyAutoEnhance(source, brightness, contrast)
            ScanFilter.GRAYSCALE -> applyColorMatrix(source, brightness, contrast * 1.15f, saturation = 0f)
            ScanFilter.MAGIC_COLOR -> applyMagicColor(source, brightness, contrast)
            ScanFilter.BLACK_AND_WHITE -> applyDocumentBinarization(source, brightness, contrast)
        }
    }

    private fun applyAutoEnhance(source: Bitmap, brightness: Float, contrast: Float): Bitmap {
        val claheApplied = documentDetectorService.applyAutoEnhanceOpenCv(source)
        if (claheApplied != null) {
            if (brightness == 0f && contrast == 1.0f) return claheApplied
            return applyColorMatrix(claheApplied, brightness, contrast, saturation = 1.06f).also {
                if (it !== claheApplied) claheApplied.recycle()
            }
        }
        return applyMagicColor(source, brightness + 0.04f, contrast * 1.08f)
    }

    private fun applyColorMatrix(
        source: Bitmap,
        brightness: Float,
        contrast: Float,
        saturation: Float
    ): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val satMatrix = ColorMatrix().apply { setSaturation(saturation) }
        val translate = (1f - contrast) * 128f + (brightness * 120f)
        val bcMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(bcMatrix)
        paint.colorFilter = ColorMatrixColorFilter(satMatrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    private fun applyMagicColor(source: Bitmap, brightness: Float, contrast: Float): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val effectiveContrast = (contrast * 1.24f).coerceIn(0.6f, 2.2f)
        val bias = brightness * 90f + 16f

        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF

            val lum = (0.299f * r + 0.587f * g + 0.114f * b)
            // Lift bright paper backgrounds smoothly toward crisp white while preserving ink
            val lift = if (lum > 165f) (lum - 165f) * 0.45f else 0f

            val nr = (((r - 128f) * effectiveContrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            val ng = (((g - 128f) * effectiveContrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            val nb = (((b - 128f) * effectiveContrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun applyDocumentBinarization(source: Bitmap, brightness: Float, contrast: Float): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (0.299f * r + 0.587f * g + 0.114f * b).roundToInt()
        }

        // Integral image for fast local adaptive threshold (Sauvola/Bradley-style)
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 1..h) {
            var rowSum = 0L
            for (x in 1..w) {
                rowSum += gray[(y - 1) * w + (x - 1)]
                integral[y * (w + 1) + x] = integral[(y - 1) * (w + 1) + x] + rowSum
            }
        }

        val radius = max(8, min(w, h) / 28)
        val sensitivity = (0.86f - brightness * 0.14f - (contrast - 1f) * 0.08f).coerceIn(0.65f, 0.96f)

        for (y in 0 until h) {
            val y1 = max(0, y - radius)
            val y2 = min(h - 1, y + radius)
            for (x in 0 until w) {
                val x1 = max(0, x - radius)
                val x2 = min(w - 1, x + radius)
                val count = (x2 - x1 + 1) * (y2 - y1 + 1)
                val sum = integral[(y2 + 1) * (w + 1) + (x2 + 1)] -
                    integral[y1 * (w + 1) + (x2 + 1)] -
                    integral[(y2 + 1) * (w + 1) + x1] +
                    integral[y1 * (w + 1) + x1]
                val localMean = sum.toFloat() / count
                val idx = y * w + x
                val isInk = gray[idx] < (localMean * sensitivity)
                pixels[idx] = if (isInk) 0xFF111815.toInt() else 0xFFFFFFFF.toInt()
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, exif: ExifInterface?): Bitmap {
        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        while (width / inSampleSize > maxDim || height / inSampleSize > maxDim) {
            inSampleSize *= 2
        }
        return inSampleSize
    }
}
