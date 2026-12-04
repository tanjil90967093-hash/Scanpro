package com.example.service.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import com.example.domain.model.DocumentDetectionStatus
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Result of automatic document boundary detection and perspective cropping.
 *
 * @property croppedBitmap Perspective-corrected (or safely cropped fallback) document bitmap.
 * @property corners Consistently ordered normalized [0..1] corners: topLeft -> topRight -> bottomRight -> bottomLeft.
 * @property status Indicates whether corners were auto-detected or fell back to safe defaults for manual tuning.
 * @property confidence Detection confidence in [0f..1f] (0f when detection failed).
 */
data class DocumentCropResult(
    val croppedBitmap: Bitmap,
    val corners: QuadPoints,
    val status: DocumentDetectionStatus,
    val confidence: Float
) {
    val isAutoDetected: Boolean
        get() = status == DocumentDetectionStatus.AUTO_DETECTED
}

/**
 * Dedicated Kotlin helper that encapsulates automatic 4-corner document detection,
 * corner ordering, perspective correction, safe fallback corners, and OOM-safe Bitmap handling.
 *
 * Caller retains ownership of the input [Bitmap]; this class never recycles the caller's Bitmap.
 */
class DocumentAutoCropper(
    private val detectorService: DocumentDetectorService = DocumentDetectorService()
) {
    companion object {
        private const val TAG = "DocumentAutoCropper"
        const val DEFAULT_MAX_OUTPUT_DIMENSION = 2200
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.30f
    }

    /**
     * Detects the document's 4 corners from [source], orders them consistently
     * (topLeft, topRight, bottomRight, bottomLeft), and returns a perspective-corrected [Bitmap].
     *
     * Never throws on low-contrast, noisy, or edge-less photos: falls back cleanly to sensible
     * default corners ([QuadGeometry.defaultInsetCorners]) and returns a safe Bitmap for immediate
     * manual 4-corner preview adjustment.
     */
    fun detectAndCrop(
        source: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT,
        maxOutputDimension: Int = DEFAULT_MAX_OUTPUT_DIMENSION,
        liveHint: QuadPoints? = null
    ): DocumentCropResult {
        require(!source.isRecycled && source.width > 0 && source.height > 0) {
            "Input Bitmap must not be recycled and must have positive dimensions"
        }

        val workingSource = ensureSafeWorkingBitmap(source, maxOutputDimension)
        val shouldRecycleWorking = workingSource !== source

        return try {
            val rawDetection = runCatching {
                detectorService.detectDocumentWithConfidence(workingSource, scanMode)
            }.onFailure { err ->
                Log.w(TAG, "Document detection threw safely, falling back", err)
            }.getOrNull()

            val resolvedDetection = resolveWithLiveHint(rawDetection, liveHint)
            val fallbackCorners = QuadGeometry.defaultInsetCorners()

            val (finalCorners, status, confidence) = when {
                resolvedDetection != null && resolvedDetection.confidence >= DEFAULT_CONFIDENCE_THRESHOLD -> {
                    val ordered = QuadGeometry.orderCorners(
                        points = listOf(
                            resolvedDetection.quad.topLeft,
                            resolvedDetection.quad.topRight,
                            resolvedDetection.quad.bottomRight,
                            resolvedDetection.quad.bottomLeft
                        ),
                        imageWidth = workingSource.width,
                        imageHeight = workingSource.height
                    ) ?: fallbackCorners
                    Triple(ordered, DocumentDetectionStatus.AUTO_DETECTED, resolvedDetection.confidence)
                }
                resolvedDetection != null -> {
                    Triple(
                        fallbackCorners,
                        DocumentDetectionStatus.LOW_CONFIDENCE_FALLBACK,
                        resolvedDetection.confidence
                    )
                }
                else -> {
                    Triple(
                        fallbackCorners,
                        DocumentDetectionStatus.DETECTION_FAILED_FALLBACK,
                        0f
                    )
                }
            }

            val cropped = if (status == DocumentDetectionStatus.AUTO_DETECTED) {
                cropWithCorners(workingSource, finalCorners, maxOutputDimension)
            } else {
                // On fallback, keep the full oriented preview intact (safe copy) so the user can
                // immediately drag the 4 default corners to frame the document accurately.
                safeCopyBitmap(workingSource)
            }

            DocumentCropResult(
                croppedBitmap = cropped,
                corners = finalCorners,
                status = status,
                confidence = confidence
            )
        } finally {
            if (shouldRecycleWorking && !workingSource.isRecycled) {
                workingSource.recycle()
            }
        }
    }

    /**
     * Performs OOM-safe perspective warp / crop on [source] using normalized [corners].
     * Uses OpenCV `warpPerspective` when available, with an Android `Matrix.setPolyToPoly` fallback.
     */
    fun cropWithCorners(
        source: Bitmap,
        corners: QuadPoints,
        maxOutputDimension: Int = DEFAULT_MAX_OUTPUT_DIMENSION
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            return source
        }

        val workingSource = ensureSafeWorkingBitmap(source, maxOutputDimension)
        val shouldRecycleWorking = workingSource !== source
        val ordered = QuadGeometry.ensureClockwiseOrOrderInPixels(
            quad = corners,
            imageWidth = workingSource.width,
            imageHeight = workingSource.height
        )

        return try {
            detectorService.warpPerspectiveOpenCv(workingSource, ordered, maxOutputDimension)?.let {
                return it
            }
            warpWithAndroidMatrix(workingSource, ordered, maxOutputDimension)
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during perspective crop; retrying at half scale", oom)
            val halfCap = max(512, maxOutputDimension / 2)
            val smaller = ensureSafeWorkingBitmap(workingSource, halfCap)
            try {
                warpWithAndroidMatrix(smaller, ordered, halfCap)
            } finally {
                if (smaller !== workingSource && smaller !== source && !smaller.isRecycled) {
                    smaller.recycle()
                }
            }
        } finally {
            if (shouldRecycleWorking && !workingSource.isRecycled) {
                workingSource.recycle()
            }
        }
    }

    private fun resolveWithLiveHint(
        detectedFromPhoto: QuadDetection?,
        liveHint: QuadPoints?
    ): QuadDetection? {
        val orderedHint = liveHint?.let { hint ->
            QuadGeometry.orderCorners(
                listOf(hint.topLeft, hint.topRight, hint.bottomRight, hint.bottomLeft)
            )?.takeIf { QuadGeometry.validateDocumentQuad(it) }
        }

        if (detectedFromPhoto == null) {
            return orderedHint?.let { QuadDetection(it, 0.55f) }
        }
        if (orderedHint == null) return detectedFromPhoto

        val photoArea = QuadGeometry.polygonArea(
            listOf(
                detectedFromPhoto.quad.topLeft,
                detectedFromPhoto.quad.topRight,
                detectedFromPhoto.quad.bottomRight,
                detectedFromPhoto.quad.bottomLeft
            )
        )
        val hintArea = QuadGeometry.polygonArea(
            listOf(orderedHint.topLeft, orderedHint.topRight, orderedHint.bottomRight, orderedHint.bottomLeft)
        )

        // If full-photo detector grabbed a small inner table/box while live preview locked onto the outer paper
        return if (hintArea > 0.15f && photoArea < hintArea * 0.55f) {
            QuadDetection(orderedHint, max(detectedFromPhoto.confidence, 0.58f))
        } else {
            detectedFromPhoto
        }
    }

    private fun warpWithAndroidMatrix(
        source: Bitmap,
        ordered: QuadPoints,
        maxOutputDimension: Int
    ): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = ordered.topLeft.x.coerceIn(0f, 1f) * w
        val tlY = ordered.topLeft.y.coerceIn(0f, 1f) * h
        val trX = ordered.topRight.x.coerceIn(0f, 1f) * w
        val trY = ordered.topRight.y.coerceIn(0f, 1f) * h
        val brX = ordered.bottomRight.x.coerceIn(0f, 1f) * w
        val brY = ordered.bottomRight.y.coerceIn(0f, 1f) * h
        val blX = ordered.bottomLeft.x.coerceIn(0f, 1f) * w
        val blY = ordered.bottomLeft.y.coerceIn(0f, 1f) * h

        val widthTop = hypot(trX - tlX, trY - tlY)
        val widthBottom = hypot(brX - blX, brY - blY)
        var outWidth = max(widthTop, widthBottom).roundToInt().coerceAtLeast(64)

        val heightLeft = hypot(blX - tlX, blY - tlY)
        val heightRight = hypot(brX - trX, brY - trY)
        var outHeight = max(heightLeft, heightRight).roundToInt().coerceAtLeast(64)

        val maxSide = max(outWidth, outHeight)
        val cap = max(64, maxOutputDimension)
        if (maxSide > cap) {
            val scale = cap.toFloat() / maxSide.toFloat()
            outWidth = (outWidth * scale).roundToInt().coerceAtLeast(64)
            outHeight = (outHeight * scale).roundToInt().coerceAtLeast(64)
        }

        val srcPoly = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPoly = floatArrayOf(
            0f, 0f,
            outWidth.toFloat(), 0f,
            outWidth.toFloat(), outHeight.toFloat(),
            0f, outHeight.toFloat()
        )

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPoly, 0, dstPoly, 0, 4)
        if (!ok) return safeCopyBitmap(source)

        val output = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return output
    }

    private fun ensureSafeWorkingBitmap(source: Bitmap, maxDimension: Int): Bitmap {
        val longest = max(source.width, source.height)
        val needsScale = longest > maxDimension && maxDimension > 0
        val needsConfigCopy = source.config != Bitmap.Config.ARGB_8888

        if (!needsScale && !needsConfigCopy) return source

        val swBitmap = if (needsConfigCopy) {
            runCatching { source.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: source
        } else {
            source
        }

        if (!needsScale) return swBitmap

        val ratio = maxDimension.toFloat() / longest.toFloat()
        val targetW = (swBitmap.width * ratio).roundToInt().coerceAtLeast(32)
        val targetH = (swBitmap.height * ratio).roundToInt().coerceAtLeast(32)

        return try {
            val scaled = Bitmap.createScaledBitmap(swBitmap, targetW, targetH, true)
            if (swBitmap !== source && scaled !== swBitmap && !swBitmap.isRecycled) {
                swBitmap.recycle()
            }
            scaled
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM scaling bitmap to $targetW x $targetH", oom)
            swBitmap
        }
    }

    private fun safeCopyBitmap(source: Bitmap): Bitmap {
        return runCatching {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrElse {
            source
        }
    }
}
