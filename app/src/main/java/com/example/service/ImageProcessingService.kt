package com.example.service

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.domain.model.CapturePreset
import com.example.domain.model.DetectionSource
import com.example.domain.model.DocumentDetectionStatus
import com.example.domain.model.IdPhotoAspect
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScanMode
import com.example.service.ai.GeminiCornerResult
import com.example.service.ai.GeminiDocumentCornerDetector
import com.example.service.scanner.DocumentAutoCropper
import com.example.service.scanner.DocumentCropResult
import com.example.service.scanner.DocumentDetectorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ImageCleanToolKind(val title: String, val subtitle: String) {
    SMART_ERASE("Smart Erase", "Brush over unwanted marks or spots to fill cleanly"),
    ERASE_MARKS("Erase Marks", "Remove pen scribbles & highlights from paper notes"),
    RESTORE_PHOTO("Restore Photo", "Enhance clarity, shadows, and faded ink detail")
}

data class NormalizedBrushStroke(
    val points: List<NormalizedPoint>,
    val radiusFraction: Float = 0.032f
)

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
     * 1. Queries the Gemini REST API (`gemini-2.5-flash`) for exact 4 outer corners.
     * 2. Falls back cleanly to on-device edge detection or a centered inset crop so the app never crashes.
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
                    diagnostic = "AI Smart Crop (Gemini)"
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
                        diagnostic = "Centered fallback crop (${aiResult.reason}) — tap Crop to adjust"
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
        maxDimension: Int = 1800,
        capturePreset: CapturePreset = CapturePreset.STANDARD
    ): Bitmap? = withContext(Dispatchers.Default) {
        val source = decodeFileScaled(rawPath, maxDimension) ?: return@withContext null
        try {
            renderEditedFromBitmap(
                source = source,
                corners = corners,
                rotationDegrees = rotationDegrees,
                filter = filter,
                brightness = brightness,
                contrast = contrast,
                capturePreset = capturePreset
            )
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
        contrast: Float,
        capturePreset: CapturePreset = CapturePreset.STANDARD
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

        val presetStyled = applyCapturePresetEnhancement(rotated, capturePreset)
        if (presetStyled !== rotated && rotated !== source) rotated.recycle()

        val enhanced = applyEnhancements(presetStyled, filter, brightness, contrast)
        if (enhanced !== presetStyled && presetStyled !== source) presetStyled.recycle()

        if (capturePreset == CapturePreset.TIMESTAMP) {
            stampTimestampOnBitmap(enhanced).also { stamped ->
                if (stamped !== enhanced && enhanced !== source) enhanced.recycle()
            }
        } else {
            enhanced
        }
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
        val base = claheApplied ?: source
        return try {
            applyDocumentClarityPass(
                source = base,
                brightness = brightness + 0.03f,
                contrast = (contrast * 1.12f).coerceIn(0.65f, 2.0f)
            )
        } finally {
            if (claheApplied != null && claheApplied !== source && !claheApplied.isRecycled) {
                claheApplied.recycle()
            }
        }
    }

    private fun applyDocumentClarityPass(source: Bitmap, brightness: Float, contrast: Float): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val bias = brightness * 85f + 10f
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF

            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val isPaperTone = lum > 152f && (maxC - minC) < 42

            // Lift neutral/bright paper backgrounds toward clean white while keeping ink deep and readable
            val lift = if (isPaperTone) (255f - lum) * 0.42f else if (lum < 95f) -10f else 0f
            val nr = (((r - 128f) * contrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            val ng = (((g - 128f) * contrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            val nb = (((b - 128f) * contrast + 128f) + bias + lift).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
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

    fun normalizeBitmapRotation(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it !== bitmap && !bitmap.isRecycled) bitmap.recycle()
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
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(90f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(270f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        while (width / inSampleSize > maxDim || height / inSampleSize > maxDim) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun applyCapturePresetEnhancement(source: Bitmap, preset: CapturePreset): Bitmap {
        return when (preset) {
            CapturePreset.STANDARD, CapturePreset.TIMESTAMP -> source
            CapturePreset.BOOK -> applyBookPageCleanup(source)
            CapturePreset.SLIDES -> applyColorMatrix(source, brightness = 0.03f, contrast = 1.18f, saturation = 1.24f)
            CapturePreset.WHITEBOARD -> applyWhiteboardEnhancement(source)
        }
    }

    private fun applyBookPageCleanup(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val boost = if (lum > 110f && lum < 210f) 18f else if (lum >= 210f) 12f else -10f
            val nr = ((r - 128f) * 1.16f + 128f + boost).roundToInt().coerceIn(0, 255)
            val ng = ((g - 128f) * 1.16f + 128f + boost).roundToInt().coerceIn(0, 255)
            val nb = ((b - 128f) * 1.16f + 128f + boost).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun applyWhiteboardEnhancement(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val chroma = maxC - minC
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            if (chroma < 26 && lum > 135f) {
                // Clean gray whiteboard reflection into crisp white
                val lifted = (lum + (255f - lum) * 0.72f).roundToInt().coerceIn(210, 255)
                pixels[i] = (0xFF shl 24) or (lifted shl 16) or (lifted shl 8) or lifted
            } else {
                // Boost marker ink contrast and saturation
                val mean = (r + g + b) / 3f
                val nr = ((mean + (r - mean) * 1.38f) * 0.92f).roundToInt().coerceIn(0, 255)
                val ng = ((mean + (g - mean) * 1.38f) * 0.92f).roundToInt().coerceIn(0, 255)
                val nb = ((mean + (b - mean) * 1.38f) * 0.92f).roundToInt().coerceIn(0, 255)
                pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    fun stampTimestampOnBitmap(
        source: Bitmap,
        timestampMillis: Long = System.currentTimeMillis()
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val formatted = SimpleDateFormat("yyyy-MM-dd  HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        val textSize = max(22f, min(out.width, out.height) * 0.032f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val textWidth = textPaint.measureText(formatted)
        val padH = textSize * 0.65f
        val padV = textSize * 0.42f
        val margin = max(18f, min(out.width, out.height) * 0.035f)
        val boxWidth = textWidth + padH * 2f
        val boxHeight = textSize + padV * 2f
        val left = (out.width - margin - boxWidth).coerceAtLeast(8f)
        val top = (out.height - margin - boxHeight).coerceAtLeast(8f)
        val rect = RectF(left, top, left + boxWidth, top + boxHeight)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(198, 15, 23, 42)
        }
        canvas.drawRoundRect(rect, textSize * 0.45f, textSize * 0.45f, bgPaint)
        val metrics = textPaint.fontMetrics
        val baseline = rect.centerY() - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(formatted, rect.left + padH, baseline, textPaint)
        return out
    }

    /**
     * Arranges captured/selected Front & Back ID Card bitmaps onto a single crisp A4 portrait page
     * ready for Scan Editor review or one-tap PDF export.
     */
    suspend fun arrangeIdCardFrontBackA4(
        front: Bitmap,
        back: Bitmap?,
        headerTitle: String = "ID CARD COPY"
    ): Bitmap = withContext(Dispatchers.Default) {
        val a4W = 1240
        val a4H = 1754
        val page = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page)
        canvas.drawColor(Color.WHITE)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(226, 232, 240)
            strokeWidth = 2f
        }

        canvas.drawText(headerTitle, a4W / 2f, 96f, headerPaint)
        drawCardSlot(canvas, front, "FRONT", a4W, topY = 175f, maxW = 860f, maxH = 560f, labelPaint, borderPaint)

        canvas.drawLine(140f, a4H / 2f + 10f, a4W - 140f, a4H / 2f + 10f, guidePaint)

        if (back != null) {
            drawCardSlot(canvas, back, "BACK", a4W, topY = 965f, maxW = 860f, maxH = 560f, labelPaint, borderPaint)
        }
        page
    }

    private fun drawCardSlot(
        canvas: Canvas,
        card: Bitmap,
        label: String,
        pageW: Int,
        topY: Float,
        maxW: Float,
        maxH: Float,
        labelPaint: Paint,
        borderPaint: Paint
    ) {
        val scale = min(maxW / card.width.coerceAtLeast(1), maxH / card.height.coerceAtLeast(1))
        val drawW = card.width * scale
        val drawH = card.height * scale
        val left = (pageW - drawW) / 2f
        val rect = RectF(left, topY, left + drawW, topY + drawH)
        canvas.drawBitmap(card, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.drawRoundRect(rect, 18f, 18f, borderPaint)
        canvas.drawText(label, pageW / 2f, rect.bottom + 42f, labelPaint)
    }

    /**
     * Crops portrait to exact passport/ID aspect ratio with upward head-clearance bias
     * and optional clean background contrast & studio lighting enhancement.
     */
    suspend fun cropPortraitForIdPhoto(
        source: Bitmap,
        aspect: IdPhotoAspect,
        cleanBackground: Boolean = true,
        outputHeightPx: Int = 1080
    ): Bitmap = withContext(Dispatchers.Default) {
        val targetRatio = aspect.ratio
        val srcRatio = source.width.toFloat() / source.height.coerceAtLeast(1)
        val cropW: Int
        val cropH: Int
        if (srcRatio > targetRatio) {
            cropH = source.height
            cropW = (cropH * targetRatio).roundToInt().coerceIn(1, source.width)
        } else {
            cropW = source.width
            cropH = (cropW / targetRatio).roundToInt().coerceIn(1, source.height)
        }
        val left = ((source.width - cropW) / 2f).roundToInt().coerceIn(0, max(0, source.width - cropW))
        // Slight upper bias preserves head/hair framing on tall portraits
        val top = ((source.height - cropH) * 0.25f).roundToInt().coerceIn(0, max(0, source.height - cropH))

        val cropped = Bitmap.createBitmap(source, left, top, cropW, cropH)
        val outH = outputHeightPx.coerceIn(360, 1400)
        val outW = (outH * targetRatio).roundToInt().coerceAtLeast(200)
        val scaled = Bitmap.createScaledBitmap(cropped, outW, outH, true)
        if (scaled !== cropped) cropped.recycle()

        if (!cleanBackground) return@withContext scaled

        val enhanced = applyIdPhotoCleanLighting(scaled)
        if (enhanced !== scaled) scaled.recycle()
        enhanced
    }

    private fun applyIdPhotoCleanLighting(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val isNeutralHighlight = (maxC - minC) < 28 && lum > 170f
            val lift = if (isNeutralHighlight) (255f - lum) * 0.52f else 8f
            val nr = ((r - 128f) * 1.07f + 128f + lift).roundToInt().coerceIn(0, 255)
            val ng = ((g - 128f) * 1.07f + 128f + lift).roundToInt().coerceIn(0, 255)
            val nb = ((b - 128f) * 1.07f + 128f + lift).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Real on-device pixel processing for Smart Erase, Erase Marks, and Restore Photo.
     */
    suspend fun applyCleanOrRestore(
        source: Bitmap,
        strokes: List<NormalizedBrushStroke>,
        kind: ImageCleanToolKind,
        strength: Float = 0.75f
    ): Bitmap = withContext(Dispatchers.Default) {
        when (kind) {
            ImageCleanToolKind.RESTORE_PHOTO -> restorePhotoClarity(source, strength)
            ImageCleanToolKind.ERASE_MARKS, ImageCleanToolKind.SMART_ERASE -> {
                if (strokes.isEmpty()) {
                    if (kind == ImageCleanToolKind.ERASE_MARKS) applyColorMatrix(source, 0.04f, 1.12f, 1f)
                    else source.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    inpaintBrushStrokes(source, strokes, preferPaperFill = (kind == ImageCleanToolKind.ERASE_MARKS))
                }
            }
        }
    }

    private fun inpaintBrushStrokes(
        source: Bitmap,
        strokes: List<NormalizedBrushStroke>,
        preferPaperFill: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val mask = BooleanArray(w * h)
        val minDim = min(w, h).toFloat()

        strokes.forEach { stroke ->
            val rPx = max(4f, stroke.radiusFraction * minDim)
            val rSq = rPx * rPx
            val pts = stroke.points
            if (pts.isEmpty()) return@forEach
            for (idx in pts.indices) {
                val p0 = pts[idx]
                val p1 = if (idx + 1 < pts.size) pts[idx + 1] else p0
                val x0 = p0.x * w
                val y0 = p0.y * h
                val x1 = p1.x * w
                val y1 = p1.y * h
                val steps = max(1, (hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) / max(2f, rPx * 0.35f)).roundToInt())
                for (s in 0..steps) {
                    val t = s.toFloat() / steps
                    val cx = x0 + (x1 - x0) * t
                    val cy = y0 + (y1 - y0) * t
                    val minX = max(0, (cx - rPx).toInt())
                    val maxX = min(w - 1, (cx + rPx).toInt())
                    val minY = max(0, (cy - rPx).toInt())
                    val maxY = min(h - 1, (cy + rPx).toInt())
                    for (py in minY..maxY) {
                        val dy = py - cy
                        for (px in minX..maxX) {
                            val dx = px - cx
                            if (dx * dx + dy * dy <= rSq) {
                                mask[py * w + px] = true
                            }
                        }
                    }
                }
            }
        }

        // Iterative inward diffusion from unmasked boundary pixels
        val filled = mask.copyOf()
        val nextPixels = pixels.copyOf()
        val passes = if (preferPaperFill) 14 else 24
        for (pass in 0 until passes) {
            var remaining = 0
            val newlySolved = mutableListOf<Int>()
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    if (!filled[idx]) continue
                    var sumR = 0
                    var sumG = 0
                    var sumB = 0
                    var bestLum = -1
                    var bestPixel = 0
                    var count = 0
                    for (ny in max(0, y - 2)..min(h - 1, y + 2)) {
                        for (nx in max(0, x - 2)..min(w - 1, x + 2)) {
                            val nIdx = ny * w + nx
                            if (!filled[nIdx]) {
                                val np = pixels[nIdx]
                                val pr = (np shr 16) and 0xFF
                                val pg = (np shr 8) and 0xFF
                                val pb = np and 0xFF
                                sumR += pr
                                sumG += pg
                                sumB += pb
                                count++
                                val lum = pr * 3 + pg * 6 + pb
                                if (lum > bestLum) {
                                    bestLum = lum
                                    bestPixel = np
                                }
                            }
                        }
                    }
                    if (count > 0) {
                        val avgR = sumR / count
                        val avgG = sumG / count
                        val avgB = sumB / count
                        nextPixels[idx] = if (preferPaperFill && bestLum >= 0) {
                            val br = (bestPixel shr 16) and 0xFF
                            val bg = (bestPixel shr 8) and 0xFF
                            val bb = bestPixel and 0xFF
                            val mr = ((avgR * 0.45f + br * 0.55f)).roundToInt().coerceIn(0, 255)
                            val mg = ((avgG * 0.45f + bg * 0.55f)).roundToInt().coerceIn(0, 255)
                            val mb = ((avgB * 0.45f + bb * 0.55f)).roundToInt().coerceIn(0, 255)
                            (0xFF shl 24) or (mr shl 16) or (mg shl 8) or mb
                        } else {
                            (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
                        }
                        newlySolved.add(idx)
                    } else {
                        remaining++
                    }
                }
            }
            for (solvedIdx in newlySolved) {
                pixels[solvedIdx] = nextPixels[solvedIdx]
                filled[solvedIdx] = false
            }
            if (remaining == 0) break
        }

        // Smooth inner seam lightly
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                if (mask[idx]) {
                    var sr = 0
                    var sg = 0
                    var sb = 0
                    for (ky in -1..1) {
                        for (kx in -1..1) {
                            val p = pixels[(y + ky) * w + (x + kx)]
                            sr += (p shr 16) and 0xFF
                            sg += (p shr 8) and 0xFF
                            sb += p and 0xFF
                        }
                    }
                    nextPixels[idx] = (0xFF shl 24) or ((sr / 9) shl 16) or ((sg / 9) shl 8) or (sb / 9)
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(nextPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun restorePhotoClarity(source: Bitmap, strength: Float): Bitmap {
        val w = source.width
        val h = source.height
        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        val outPixels = IntArray(w * h)

        val clamped = strength.coerceIn(0.1f, 1f)
        val contrastBoost = 1.0f + clamped * 0.24f
        val sharpenAmt = clamped * 0.48f

        // Pass 1: Tone recovery & shadow lift
        for (i in srcPixels.indices) {
            val p = srcPixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val shadowLift = if (lum < 110f) (110f - lum) * 0.22f * clamped else 0f
            val nr = ((r - 128f) * contrastBoost + 128f + shadowLift).roundToInt().coerceIn(0, 255)
            val ng = ((g - 128f) * contrastBoost + 128f + shadowLift).roundToInt().coerceIn(0, 255)
            val nb = ((b - 128f) * contrastBoost + 128f + shadowLift).roundToInt().coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }

        // Pass 2: 3x3 unsharp detail restoration
        val finalPixels = outPixels.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val c = outPixels[idx]
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF

                var sr = 0
                var sg = 0
                var sb = 0
                for (ky in -1..1) {
                    for (kx in -1..1) {
                        val n = outPixels[(y + ky) * w + (x + kx)]
                        sr += (n shr 16) and 0xFF
                        sg += (n shr 8) and 0xFF
                        sb += n and 0xFF
                    }
                }
                val br = sr / 9f
                val bg = sg / 9f
                val bb = sb / 9f

                val nr = (cr + (cr - br) * sharpenAmt).roundToInt().coerceIn(0, 255)
                val ng = (cg + (cg - bg) * sharpenAmt).roundToInt().coerceIn(0, 255)
                val nb = (cb + (cb - bb) * sharpenAmt).roundToInt().coerceIn(0, 255)
                finalPixels[idx] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(finalPixels, 0, w, 0, 0, w, h)
        }
    }

    suspend fun saveBitmapToEditedFile(bitmap: Bitmap, prefix: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "edited_images").apply { if (!exists()) mkdirs() }
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "scanpro_img" }
        val file = File(dir, "${safePrefix}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
        }
        file
    }

    suspend fun saveBitmapToGallery(bitmap: Bitmap, displayName: String): Result<Uri?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeName = displayName.replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .take(40)
                    .ifBlank { "ScanPro_Image" } + "_${System.currentTimeMillis()}.jpg"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ScanPro")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Unable to create gallery image")
                    resolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
                    } ?: error("Unable to write gallery image")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } else {
                    saveBitmapToEditedFile(bitmap, safeName)
                    null
                }
            }
        }
}
