package com.example.service.scanner

import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.util.Log
import androidx.camera.core.ImageProxy
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanMode
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object OpenCvInitializer {
    private const val TAG = "OpenCvInitializer"

    @Volatile
    var isInitialized: Boolean = false
        private set

    fun ensureInitialized(): Boolean {
        if (isInitialized) return true
        return synchronized(this) {
            if (isInitialized) return true
            val ok = runCatching { OpenCVLoader.initLocal() }.getOrElse { err ->
                Log.e(TAG, "Failed to initialize OpenCV", err)
                false
            }
            isInitialized = ok
            if (ok) {
                Log.i(TAG, "OpenCV initialized via initLocal()")
            } else {
                Log.w(TAG, "OpenCV initLocal() returned false")
            }
            ok
        }
    }
}

data class FrameDetectionResult(
    val previewQuad: QuadPoints?,
    val imageQuad: QuadPoints?,
    val brightness: Double,
    val sharpnessVariance: Double
)

data class QuadDetection(
    val quad: QuadPoints,
    val confidence: Float
)

class DocumentDetectorService {

    companion object {
        private const val TAG = "DocumentDetectorService"
        private const val DETECTION_MAX_DIM = 640
        private const val DEFAULT_MAX_WARP_DIM = 2200
        private const val MIN_CONFIDENCE_THRESHOLD = 0.30
    }

    fun analyzeCameraFrame(
        imageProxy: ImageProxy,
        isFrontCamera: Boolean,
        previewWidth: Int,
        previewHeight: Int,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): FrameDetectionResult {
        if (!OpenCvInitializer.ensureInitialized()) {
            return FrameDetectionResult(null, null, 128.0, 100.0)
        }

        val yPlane = imageProxy.planes.firstOrNull()
            ?: return FrameDetectionResult(null, null, 128.0, 100.0)

        val rawMat = extractYPlaneMat(
            buffer = yPlane.buffer,
            width = imageProxy.width,
            height = imageProxy.height,
            rowStride = yPlane.rowStride,
            pixelStride = yPlane.pixelStride
        )

        var croppedMat: Mat? = null
        var rotatedMat: Mat? = null
        try {
            // 1. Crop to ImageAnalysis ViewPort rect (in unrotated buffer coordinates)
            croppedMat = cropToValidRect(rawMat, imageProxy.cropRect)
            // 2. Rotate into upright display orientation (matching EXIF/sensor rotationDegrees)
            rotatedMat = rotateGrayMat(croppedMat, imageProxy.imageInfo.rotationDegrees)

            val brightness = Core.mean(rotatedMat).`val`[0]
            val sharpness = computeLaplacianVariance(rotatedMat)

            // Keep imageQuad in unmirrored upright sensor space so it matches ImageCapture JPEGs
            val imageQuad = detectBestScoredQuadFromGrayMat(rotatedMat, scanMode)
                ?.takeIf { it.score >= MIN_CONFIDENCE_THRESHOLD }
                ?.quad

            // Mirror horizontally ONLY for preview overlay when using front camera, then apply FILL_CENTER crop
            val previewQuad = imageQuad?.let { quad ->
                val displayOrientedQuad = if (isFrontCamera) {
                    QuadGeometry.mirrorHorizontally(quad)
                } else {
                    quad
                }
                QuadGeometry.mapImageQuadToPreviewFillCenter(
                    quad = displayOrientedQuad,
                    imageWidth = rotatedMat.cols(),
                    imageHeight = rotatedMat.rows(),
                    previewWidth = previewWidth,
                    previewHeight = previewHeight
                )
            }

            return FrameDetectionResult(
                previewQuad = previewQuad,
                imageQuad = imageQuad,
                brightness = brightness,
                sharpnessVariance = sharpness
            )
        } catch (t: Throwable) {
            Log.w(TAG, "analyzeCameraFrame failed safely", t)
            return FrameDetectionResult(null, null, 128.0, 100.0)
        } finally {
            if (rotatedMat != null && rotatedMat !== croppedMat) rotatedMat.release()
            if (croppedMat != null && croppedMat !== rawMat) croppedMat.release()
            rawMat.release()
        }
    }

    fun detectCornersInBitmap(bitmap: Bitmap, scanMode: ScanMode = ScanMode.DOCUMENT): QuadPoints? {
        return detectDocumentWithConfidence(bitmap, scanMode)
            ?.takeIf { it.confidence >= MIN_CONFIDENCE_THRESHOLD.toFloat() }
            ?.quad
    }

    /**
     * Detects the document's 4 corners in normalized [0..1] coordinates along with a [0..1]
     * confidence score. Downscales oversized bitmaps safely before native Mat allocation so
     * high-resolution camera photos never trigger OutOfMemoryError.
     */
    fun detectDocumentWithConfidence(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): QuadDetection? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        if (!OpenCvInitializer.ensureInitialized()) return null

        val prepared = prepareDetectionBitmap(bitmap, DETECTION_MAX_DIM) ?: return null
        val shouldRecyclePrepared = prepared !== bitmap

        val rgba = Mat()
        val bgr = Mat()
        val gray = Mat()
        val hsv = Mat()
        val saturation = Mat()
        val lab = Mat()
        val borderDistMap = Mat()

        try {
            Utils.bitmapToMat(prepared, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)

            // 1. Primary luminance multi-pass detection (fast path only when a large outer quad is rock-solid)
            val grayBest = detectBestScoredQuadFromGrayMat(gray, scanMode)
            if (grayBest != null && grayBest.score >= 0.76 && grayBest.area >= 0.32f) {
                return QuadDetection(grayBest.quad, grayBest.score.toFloat().coerceIn(0f, 1f))
            }

            val candidates = mutableListOf<ScoredQuadCandidate>()
            if (grayBest != null) candidates += grayBest

            // 2. HSV Saturation channel (isolates white/neutral paper on colored or wooden desks)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            Imgproc.cvtColor(bgr, hsv, Imgproc.COLOR_BGR2HSV)
            Core.extractChannel(hsv, saturation, 1)
            detectBestScoredQuadFromGrayMat(saturation, scanMode)?.let { candidates += it }

            // 3. Lab color-distance from desk border (handles low luminance contrast on warm wood/stone)
            val currentBest = QuadGeometry.selectBestOuterCandidate(candidates, MIN_CONFIDENCE_THRESHOLD)
            if (currentBest == null || currentBest.score < 0.62 || currentBest.area < 0.25f) {
                Imgproc.cvtColor(bgr, lab, Imgproc.COLOR_BGR2Lab)
                if (computeLabBorderDistanceMap(lab, borderDistMap)) {
                    detectBestScoredQuadFromGrayMat(borderDistMap, scanMode)?.let { candidates += it }
                }
            }

            val winner = QuadGeometry.selectBestOuterCandidate(candidates, MIN_CONFIDENCE_THRESHOLD)
                ?: return null
            return QuadDetection(
                quad = winner.quad,
                confidence = winner.score.toFloat().coerceIn(0f, 1f)
            )
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during document corner detection", oom)
            return null
        } catch (cve: CvException) {
            Log.e(TAG, "OpenCV error during document corner detection", cve)
            return null
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error during document corner detection", t)
            return null
        } finally {
            rgba.release()
            bgr.release()
            gray.release()
            hsv.release()
            saturation.release()
            lab.release()
            borderDistMap.release()
            if (shouldRecyclePrepared && !prepared.isRecycled) {
                prepared.recycle()
            }
        }
    }

    fun warpPerspectiveOpenCv(
        source: Bitmap,
        corners: QuadPoints,
        maxOutputDimension: Int = DEFAULT_MAX_WARP_DIM
    ): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        if (!OpenCvInitializer.ensureInitialized()) return null

        val softwareSource = ensureSoftwareArgbBitmap(source) ?: return null
        val shouldRecycleSource = softwareSource !== source

        val ordered = QuadGeometry.ensureClockwiseOrOrderInPixels(
            quad = corners,
            imageWidth = softwareSource.width,
            imageHeight = softwareSource.height
        )

        val srcMat = Mat()
        val srcPoints = MatOfPoint2f()
        val dstPoints = MatOfPoint2f()
        val transform = Mat()
        val dstMat = Mat()

        try {
            Utils.bitmapToMat(softwareSource, srcMat)
            val w = softwareSource.width.toDouble()
            val h = softwareSource.height.toDouble()

            val tl = Point((ordered.topLeft.x * w).coerceIn(0.0, w - 1.0), (ordered.topLeft.y * h).coerceIn(0.0, h - 1.0))
            val tr = Point((ordered.topRight.x * w).coerceIn(0.0, w - 1.0), (ordered.topRight.y * h).coerceIn(0.0, h - 1.0))
            val br = Point((ordered.bottomRight.x * w).coerceIn(0.0, w - 1.0), (ordered.bottomRight.y * h).coerceIn(0.0, h - 1.0))
            val bl = Point((ordered.bottomLeft.x * w).coerceIn(0.0, w - 1.0), (ordered.bottomLeft.y * h).coerceIn(0.0, h - 1.0))

            val widthTop = hypot(tr.x - tl.x, tr.y - tl.y)
            val widthBottom = hypot(br.x - bl.x, br.y - bl.y)
            var outWidth = max(widthTop, widthBottom).roundToInt().coerceAtLeast(64)

            val heightLeft = hypot(bl.x - tl.x, bl.y - tl.y)
            val heightRight = hypot(br.x - tr.x, br.y - tr.y)
            var outHeight = max(heightLeft, heightRight).roundToInt().coerceAtLeast(64)

            // Cap output dimensions proportionally to avoid OutOfMemoryError on 12MP–50MP photos
            val maxSide = max(outWidth, outHeight)
            val cap = max(64, maxOutputDimension)
            if (maxSide > cap) {
                val scale = cap.toDouble() / maxSide.toDouble()
                outWidth = (outWidth * scale).roundToInt().coerceAtLeast(64)
                outHeight = (outHeight * scale).roundToInt().coerceAtLeast(64)
            }

            srcPoints.fromArray(tl, tr, br, bl)
            dstPoints.fromArray(
                Point(0.0, 0.0),
                Point(outWidth.toDouble() - 1.0, 0.0),
                Point(outWidth.toDouble() - 1.0, outHeight.toDouble() - 1.0),
                Point(0.0, outHeight.toDouble() - 1.0)
            )

            val matrix = Imgproc.getPerspectiveTransform(srcPoints, dstPoints)
            matrix.copyTo(transform)
            matrix.release()

            Imgproc.warpPerspective(
                srcMat,
                dstMat,
                transform,
                Size(outWidth.toDouble(), outHeight.toDouble()),
                Imgproc.INTER_CUBIC
            )

            val outBitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dstMat, outBitmap)
            return outBitmap
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during OpenCV warpPerspective", oom)
            return null
        } catch (cve: CvException) {
            Log.e(TAG, "OpenCV error during warpPerspective", cve)
            return null
        } finally {
            srcMat.release()
            srcPoints.release()
            dstPoints.release()
            transform.release()
            dstMat.release()
            if (shouldRecycleSource && !softwareSource.isRecycled) {
                softwareSource.recycle()
            }
        }
    }

    /**
     * Auto Enhance using OpenCV Lab L-channel CLAHE + illumination lift so shadowed documents become crisp.
     */
    fun applyAutoEnhanceOpenCv(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        if (!OpenCvInitializer.ensureInitialized()) return null

        val softwareSource = ensureSoftwareArgbBitmap(source) ?: return null
        val shouldRecycleSource = softwareSource !== source

        val rgba = Mat()
        val rgb = Mat()
        val lab = Mat()
        val lChannel = Mat()
        val enhancedL = Mat()
        val mergedLab = Mat()
        val outRgb = Mat()
        val outRgba = Mat()
        val channels = ArrayList<Mat>(3)

        try {
            Utils.bitmapToMat(softwareSource, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, channels)
            if (channels.size != 3) return null

            channels[0].copyTo(lChannel)
            val clahe = Imgproc.createCLAHE(2.2, Size(8.0, 8.0))
            clahe.apply(lChannel, enhancedL)

            Core.normalize(enhancedL, enhancedL, 0.0, 255.0, Core.NORM_MINMAX)
            enhancedL.copyTo(channels[0])
            Core.merge(channels, mergedLab)
            Imgproc.cvtColor(mergedLab, outRgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(outRgb, outRgba, Imgproc.COLOR_RGB2RGBA)

            val outBitmap = Bitmap.createBitmap(
                softwareSource.width,
                softwareSource.height,
                Bitmap.Config.ARGB_8888
            )
            Utils.matToBitmap(outRgba, outBitmap)
            return outBitmap
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during applyAutoEnhanceOpenCv", oom)
            return null
        } catch (cve: CvException) {
            Log.e(TAG, "OpenCV error during applyAutoEnhanceOpenCv", cve)
            return null
        } finally {
            channels.forEach { it.release() }
            rgba.release()
            rgb.release()
            lab.release()
            lChannel.release()
            enhancedL.release()
            mergedLab.release()
            outRgb.release()
            outRgba.release()
            if (shouldRecycleSource && !softwareSource.isRecycled) {
                softwareSource.recycle()
            }
        }
    }

    private fun prepareDetectionBitmap(source: Bitmap, maxDim: Int): Bitmap? {
        return try {
            val w = source.width
            val h = source.height
            val longest = max(w, h)
            val scaled = if (longest > maxDim) {
                val ratio = maxDim.toFloat() / longest.toFloat()
                val targetW = (w * ratio).roundToInt().coerceAtLeast(32)
                val targetH = (h * ratio).roundToInt().coerceAtLeast(32)
                val swSource = ensureSoftwareArgbBitmap(source) ?: return null
                val out = Bitmap.createScaledBitmap(swSource, targetW, targetH, true)
                if (swSource !== source && out !== swSource && !swSource.isRecycled) {
                    swSource.recycle()
                }
                out
            } else {
                ensureSoftwareArgbBitmap(source)
            }
            scaled
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM preparing detection bitmap", oom)
            null
        }
    }

    private fun ensureSoftwareArgbBitmap(source: Bitmap): Bitmap? {
        if (source.isRecycled) return null
        if (source.config == Bitmap.Config.ARGB_8888) return source
        return runCatching {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull()
    }

    private fun computeLabBorderDistanceMap(lab: Mat, outGray: Mat): Boolean {
        val rows = lab.rows()
        val cols = lab.cols()
        if (rows < 16 || cols < 16) return false

        val channels = ArrayList<Mat>(3)
        val diffL = Mat()
        val diffA = Mat()
        val diffB = Mat()
        val weighted = Mat()
        return try {
            Core.split(lab, channels)
            if (channels.size != 3) return false

            // Sample perimeter border pixels to estimate the background table/desk color
            val samplesL = ArrayList<Double>(64)
            val samplesA = ArrayList<Double>(64)
            val samplesB = ArrayList<Double>(64)

            val stepX = max(1, cols / 16)
            val stepY = max(1, rows / 16)
            val insetY = min(3, rows / 10)
            val insetX = min(3, cols / 10)

            for (x in 0 until cols step stepX) {
                lab.get(insetY, x)?.let { v ->
                    samplesL += v[0]; samplesA += v[1]; samplesB += v[2]
                }
                lab.get(rows - 1 - insetY, x)?.let { v ->
                    samplesL += v[0]; samplesA += v[1]; samplesB += v[2]
                }
            }
            for (y in 0 until rows step stepY) {
                lab.get(y, insetX)?.let { v ->
                    samplesL += v[0]; samplesA += v[1]; samplesB += v[2]
                }
                lab.get(y, cols - 1 - insetX)?.let { v ->
                    samplesL += v[0]; samplesA += v[1]; samplesB += v[2]
                }
            }

            if (samplesL.isEmpty()) return false
            val bgL = samplesL.sorted()[samplesL.size / 2]
            val bgA = samplesA.sorted()[samplesA.size / 2]
            val bgB = samplesB.sorted()[samplesB.size / 2]

            Core.absdiff(channels[0], Scalar(bgL), diffL)
            Core.absdiff(channels[1], Scalar(bgA), diffA)
            Core.absdiff(channels[2], Scalar(bgB), diffB)

            Core.addWeighted(diffA, 1.15, diffB, 1.15, 0.0, weighted)
            Core.addWeighted(weighted, 0.65, diffL, 0.55, 0.0, outGray)
            Core.normalize(outGray, outGray, 0.0, 255.0, Core.NORM_MINMAX)
            true
        } finally {
            channels.forEach { it.release() }
            diffL.release()
            diffA.release()
            diffB.release()
            weighted.release()
        }
    }

    private fun detectBestScoredQuadFromGrayMat(gray: Mat, scanMode: ScanMode): ScoredQuadCandidate? {
        val maxDim = DETECTION_MAX_DIM.toDouble()
        val scale = min(maxDim / max(gray.cols(), gray.rows()), 1.0)
        val resized = Mat()
        val smoothed = Mat()
        val blurred = Mat()
        val claheMat = Mat()
        val claheBlur = Mat()
        val otsuBin = Mat()
        val edges = Mat()
        val adaptive = Mat()
        val gradX = Mat()
        val gradY = Mat()
        val gradMag = Mat()

        val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        val edgeBridgeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        val strongBridgeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        val openKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        val dilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))

        try {
            if (scale < 1.0) {
                Imgproc.resize(
                    gray,
                    resized,
                    Size(
                        (gray.cols() * scale).coerceAtLeast(32.0),
                        (gray.rows() * scale).coerceAtLeast(32.0)
                    ),
                    0.0,
                    0.0,
                    Imgproc.INTER_AREA
                )
            } else {
                gray.copyTo(resized)
            }

            val w = resized.cols()
            val h = resized.rows()

            // Edge-preserving smoothing (median + light Gaussian) suppresses text without erasing thin desk shadows
            Imgproc.medianBlur(resized, smoothed, 5)
            Imgproc.GaussianBlur(smoothed, blurred, Size(5.0, 5.0), 0.0)

            // Gradient magnitude for perimeter edge scoring + adaptive reference contrast
            Imgproc.Sobel(blurred, gradX, CvType.CV_32F, 1, 0, 3)
            Imgproc.Sobel(blurred, gradY, CvType.CV_32F, 0, 1, 3)
            Core.magnitude(gradX, gradY, gradMag)
            val gradReference = estimateGradientReference(gradMag)

            val candidates = mutableListOf<ScoredQuadCandidate>()
            val minAreaFrac = when (scanMode) {
                ScanMode.ID_CARD, ScanMode.PASSPORT -> 0.06f
                ScanMode.RECEIPT -> 0.06f
                ScanMode.DOCUMENT -> 0.11f
            }

            // Pass 1A: Dynamic Otsu-guided Canny (standard contrast)
            val otsuThreshold = Imgproc.threshold(
                blurred,
                otsuBin,
                0.0,
                255.0,
                Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU
            )
            val lowCanny = max(20.0, otsuThreshold * 0.40)
            val highCanny = min(220.0, max(lowCanny + 32.0, otsuThreshold * 1.10))
            Imgproc.Canny(blurred, edges, lowCanny, highCanny)
            Imgproc.dilate(edges, edges, dilateKernel)
            collectQuadsFromBinary(edges, w, h, gradMag, gradReference, minAreaFrac, scanMode, candidates)

            // Only early-return if we already found a large, rock-solid outer document boundary
            val topPass1 = QuadGeometry.selectBestOuterCandidate(candidates, MIN_CONFIDENCE_THRESHOLD)
            if (topPass1 != null && topPass1.score >= 0.78 && topPass1.area >= 0.34f) {
                return topPass1
            }

            // Pass 1B: Sensitive Canny with stronger edge-bridging close (glare or light wood desk)
            Imgproc.Canny(
                blurred,
                edges,
                max(12.0, otsuThreshold * 0.20),
                max(42.0, otsuThreshold * 0.65)
            )
            Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, strongBridgeKernel)
            collectQuadsFromBinary(edges, w, h, gradMag, gradReference, minAreaFrac, scanMode, candidates)

            // Pass 2: CLAHE shadow normalization + Canny (shadows / uneven illumination)
            val clahe = Imgproc.createCLAHE(2.4, Size(8.0, 8.0))
            clahe.apply(smoothed, claheMat)
            Imgproc.GaussianBlur(claheMat, claheBlur, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(claheBlur, edges, 30.0, 102.0)
            Imgproc.morphologyEx(edges, edges, Imgproc.MORPH_CLOSE, edgeBridgeKernel)
            collectQuadsFromBinary(edges, w, h, gradMag, gradReference, minAreaFrac, scanMode, candidates)

            // Pass 3: Solid Otsu region (closed with 2px black border so frame-touching papers close!)
            Imgproc.morphologyEx(otsuBin, otsuBin, Imgproc.MORPH_OPEN, openKernel)
            Imgproc.morphologyEx(otsuBin, otsuBin, Imgproc.MORPH_CLOSE, closeKernel)
            collectQuadsFromBinary(
                binary = otsuBin,
                width = w,
                height = h,
                gradMag = gradMag,
                gradReference = gradReference,
                minAreaFraction = minAreaFrac,
                scanMode = scanMode,
                outCandidates = candidates,
                padBorder = true
            )

            // Pass 4: Adaptive threshold region + contour extraction (handles textured desks)
            Imgproc.adaptiveThreshold(
                smoothed,
                adaptive,
                255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY,
                25,
                6.0
            )
            Imgproc.morphologyEx(adaptive, adaptive, Imgproc.MORPH_OPEN, openKernel)
            Imgproc.morphologyEx(adaptive, adaptive, Imgproc.MORPH_CLOSE, closeKernel)
            collectQuadsFromBinary(
                binary = adaptive,
                width = w,
                height = h,
                gradMag = gradMag,
                gradReference = gradReference,
                minAreaFraction = minAreaFrac,
                scanMode = scanMode,
                outCandidates = candidates,
                padBorder = true
            )

            // Pass 5: Hough line intersection fallback when corners are occluded or edges broken
            val currentBest = QuadGeometry.selectBestOuterCandidate(candidates, MIN_CONFIDENCE_THRESHOLD)
            if (currentBest == null || currentBest.score < 0.45) {
                Imgproc.Canny(claheBlur, edges, 36.0, 110.0)
                detectQuadViaHoughLines(edges, w, h, gradMag, gradReference, minAreaFrac, scanMode)
                    ?.let { candidates += it }
            }

            return QuadGeometry.selectBestOuterCandidate(candidates, MIN_CONFIDENCE_THRESHOLD)
        } finally {
            resized.release()
            smoothed.release()
            blurred.release()
            claheMat.release()
            claheBlur.release()
            otsuBin.release()
            edges.release()
            adaptive.release()
            gradX.release()
            gradY.release()
            gradMag.release()
            closeKernel.release()
            edgeBridgeKernel.release()
            strongBridgeKernel.release()
            openKernel.release()
            dilateKernel.release()
        }
    }

    private fun collectQuadsFromBinary(
        binary: Mat,
        width: Int,
        height: Int,
        gradMag: Mat,
        gradReference: Double,
        minAreaFraction: Float,
        scanMode: ScanMode,
        outCandidates: MutableList<ScoredQuadCandidate>,
        padBorder: Boolean = false
    ) {
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        val working = if (padBorder) {
            Mat().also {
                Core.copyMakeBorder(binary, it, 2, 2, 2, 2, Core.BORDER_CONSTANT, Scalar(0.0))
            }
        } else {
            binary
        }
        val offset = if (padBorder) 2.0 else 0.0
        val frameArea = width.toDouble() * height.toDouble()

        try {
            Imgproc.findContours(
                working,
                contours,
                hierarchy,
                Imgproc.RETR_LIST,
                Imgproc.CHAIN_APPROX_SIMPLE
            )
            val sorted = contours
                .sortedByDescending { Imgproc.contourArea(it) }
                .take(18)

            for (contour in sorted) {
                val area = Imgproc.contourArea(contour)
                if (area < frameArea * minAreaFraction || area > frameArea * 0.97) continue

                val candidateQuad = approximateQuad(contour, width, height, offset, minAreaFraction)
                    ?: approximateHullQuad(contour, width, height, offset, minAreaFraction)
                    ?: continue

                val score = scoreQuadCandidate(candidateQuad, gradMag, gradReference, width, height, scanMode)
                if (score > 0.0) {
                    outCandidates += ScoredQuadCandidate(candidateQuad, score)
                }
            }
        } finally {
            hierarchy.release()
            contours.forEach { it.release() }
            if (padBorder) working.release()
        }
    }

    private fun approximateQuad(
        contour: MatOfPoint,
        width: Int,
        height: Int,
        borderOffset: Double,
        minAreaFraction: Float
    ): QuadPoints? {
        val contour2f = MatOfPoint2f(*contour.toArray())
        val approx2f = MatOfPoint2f()
        try {
            val peri = Imgproc.arcLength(contour2f, true)
            for (epsFactor in listOf(0.015, 0.024, 0.036, 0.052, 0.072)) {
                Imgproc.approxPolyDP(contour2f, approx2f, epsFactor * peri, true)
                val pts = approx2f.toArray()
                val quadPoints: List<Point>? = when (pts.size) {
                    4 -> {
                        val approxInt = MatOfPoint(*pts)
                        val convex = Imgproc.isContourConvex(approxInt)
                        approxInt.release()
                        if (convex) pts.toList() else null
                    }
                    in 5..8 -> {
                        // Handles rounded corners (ID cards, passports) or chamfered paper corners
                        val approxInt = MatOfPoint(*pts)
                        val convex = Imgproc.isContourConvex(approxInt)
                        approxInt.release()
                        if (convex) reduceConvexPolygonTo4(pts.toList()) else null
                    }
                    else -> null
                }

                if (quadPoints != null && quadPoints.size == 4) {
                    val normalized = quadPoints.map { p ->
                        NormalizedPoint(
                            x = ((p.x - borderOffset) / width.toDouble()).toFloat().coerceIn(0f, 1f),
                            y = ((p.y - borderOffset) / height.toDouble()).toFloat().coerceIn(0f, 1f)
                        )
                    }
                    val ordered = QuadGeometry.orderCorners(normalized) ?: continue
                    if (QuadGeometry.validateDocumentQuad(
                            quad = ordered,
                            minAreaFraction = minAreaFraction,
                            maxAreaFraction = 0.97f
                        )
                    ) {
                        return ordered
                    }
                }
            }
            return null
        } finally {
            contour2f.release()
            approx2f.release()
        }
    }

    private fun reduceConvexPolygonTo4(vertices: List<Point>): List<Point>? {
        if (vertices.size < 4) return null
        val list = vertices.toMutableList()
        while (list.size > 4) {
            var minIdx = -1
            var minTriangleArea = Double.MAX_VALUE
            val n = list.size
            for (i in 0 until n) {
                val prev = list[(i + n - 1) % n]
                val curr = list[i]
                val next = list[(i + 1) % n]
                val triArea = 0.5 * abs(
                    (curr.x - prev.x) * (next.y - prev.y) - (curr.y - prev.y) * (next.x - prev.x)
                )
                if (triArea < minTriangleArea) {
                    minTriangleArea = triArea
                    minIdx = i
                }
            }
            if (minIdx < 0) return null
            list.removeAt(minIdx)
        }
        return list
    }

    private fun approximateHullQuad(
        contour: MatOfPoint,
        width: Int,
        height: Int,
        borderOffset: Double,
        minAreaFraction: Float
    ): QuadPoints? {
        val hullIndices = MatOfInt()
        val hullPoints = MatOfPoint()
        return try {
            Imgproc.convexHull(contour, hullIndices)
            val pts = contour.toArray()
            val idxs = hullIndices.toArray()
            if (idxs.size < 4) return null
            val hullArr = Array(idxs.size) { i -> pts[idxs[i]] }
            hullPoints.fromArray(*hullArr)
            approximateQuad(hullPoints, width, height, borderOffset, minAreaFraction)
        } finally {
            hullIndices.release()
            hullPoints.release()
        }
    }

    private fun detectQuadViaHoughLines(
        edges: Mat,
        width: Int,
        height: Int,
        gradMag: Mat,
        gradReference: Double,
        minAreaFraction: Float,
        scanMode: ScanMode
    ): ScoredQuadCandidate? {
        val lines = Mat()
        try {
            val minLen = min(width, height) * 0.16
            Imgproc.HoughLinesP(edges, lines, 1.0, Math.PI / 180.0, 45, minLen, 20.0)
            if (lines.rows() < 4) return null

            data class Seg(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val midX: Double, val midY: Double)

            val horiz = mutableListOf<Seg>()
            val vert = mutableListOf<Seg>()
            for (i in 0 until lines.rows()) {
                val v = lines.get(i, 0) ?: continue
                if (v.size < 4) continue
                val x1 = v[0]; val y1 = v[1]; val x2 = v[2]; val y2 = v[3]
                val angle = abs(Math.toDegrees(atan2(y2 - y1, x2 - x1)))
                val seg = Seg(x1, y1, x2, y2, (x1 + x2) * 0.5, (y1 + y2) * 0.5)
                when {
                    angle <= 32.0 || angle >= 148.0 -> horiz += seg
                    angle in 58.0..122.0 -> vert += seg
                }
            }
            if (horiz.size < 2 || vert.size < 2) return null

            val topSeg = horiz.filter { it.midY < height * 0.45 }.minByOrNull { it.midY } ?: return null
            val bottomSeg = horiz.filter { it.midY > height * 0.55 }.maxByOrNull { it.midY } ?: return null
            val leftSeg = vert.filter { it.midX < width * 0.45 }.minByOrNull { it.midX } ?: return null
            val rightSeg = vert.filter { it.midX > width * 0.55 }.maxByOrNull { it.midX } ?: return null

            fun intersect(a: Seg, b: Seg): NormalizedPoint? {
                val a1 = a.y2 - a.y1
                val b1 = a.x1 - a.x2
                val c1 = a1 * a.x1 + b1 * a.y1
                val a2 = b.y2 - b.y1
                val b2 = b.x1 - b.x2
                val c2 = a2 * b.x1 + b2 * b.y1
                val det = a1 * b2 - a2 * b1
                if (abs(det) < 1e-4) return null
                val ix = (b2 * c1 - b1 * c2) / det
                val iy = (a1 * c2 - a2 * c1) / det
                if (ix < -width * 0.08 || ix > width * 1.08 || iy < -height * 0.08 || iy > height * 1.08) {
                    return null
                }
                return NormalizedPoint(
                    x = (ix / width.toDouble()).toFloat().coerceIn(0f, 1f),
                    y = (iy / height.toDouble()).toFloat().coerceIn(0f, 1f)
                )
            }

            val corners = listOfNotNull(
                intersect(topSeg, leftSeg),
                intersect(topSeg, rightSeg),
                intersect(bottomSeg, rightSeg),
                intersect(bottomSeg, leftSeg)
            )
            if (corners.size != 4) return null

            val ordered = QuadGeometry.orderCorners(corners) ?: return null
            if (!QuadGeometry.validateDocumentQuad(ordered, minAreaFraction = minAreaFraction, maxAreaFraction = 0.97f)) {
                return null
            }
            val score = scoreQuadCandidate(ordered, gradMag, gradReference, width, height, scanMode)
            return if (score > 0.0) ScoredQuadCandidate(ordered, score) else null
        } finally {
            lines.release()
        }
    }

    private fun estimateGradientReference(gradMag: Mat): Double {
        val rows = gradMag.rows()
        val cols = gradMag.cols()
        if (rows <= 0 || cols <= 0) return 60.0
        val stepY = max(1, rows / 24)
        val stepX = max(1, cols / 24)
        val samples = ArrayList<Double>(600)
        for (y in 0 until rows step stepY) {
            for (x in 0 until cols step stepX) {
                samples += gradMag.get(y, x)?.firstOrNull() ?: 0.0
            }
        }
        if (samples.isEmpty()) return 60.0
        samples.sort()
        val p92 = samples[((samples.size - 1) * 0.92).roundToInt()]
        return p92.coerceIn(28.0, 120.0)
    }

    private fun scoreQuadCandidate(
        quad: QuadPoints,
        gradMag: Mat,
        gradReference: Double,
        width: Int,
        height: Int,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): Double {
        val area = QuadGeometry.polygonArea(
            listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        ).toDouble()

        val borderCorners = QuadGeometry.countBorderHuggingCorners(quad, margin = 0.014f)
        // Reject trivial full-frame sensor border false positives unless strong interior edges exist
        if (borderCorners >= 4 && area > 0.90) return -1.0

        val rectangularity = QuadGeometry.minAspectRectangularity(quad).toDouble()
        if (rectangularity < 0.52) return -1.0

        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        var strongSides = 0
        var edgeStrengthSum = 0.0
        var minSideEffective = Double.MAX_VALUE
        val minSideCutoff = max(6.5, gradReference * 0.15)
        val pointCutoff = max(5.0, gradReference * 0.12)

        for (side in 0 until 4) {
            val a = pts[side]
            val b = pts[(side + 1) % 4]
            val (meanStrength, supportFraction) = sampleEdgeStats(gradMag, width, height, a, b, pointCutoff)
            val effectiveStrength = meanStrength * (0.45 + 0.55 * supportFraction)
            edgeStrengthSum += effectiveStrength
            if (effectiveStrength < minSideEffective) minSideEffective = effectiveStrength
            if (effectiveStrength >= minSideCutoff && supportFraction >= 0.35) strongSides++
        }

        // Require clear gradient support along at least 3 sides and measurable continuity on all 4
        if (strongSides < 3) return -1.0
        if (minSideEffective < minSideCutoff * 0.35) return -1.0
        if (borderCorners >= 3 && strongSides < 4 && area > 0.88) return -1.0

        val avgEdgeNorm = (edgeStrengthSum / 4.0 / gradReference).coerceIn(0.0, 1.0)
        val minSideNorm = (minSideEffective / gradReference).coerceIn(0.0, 1.0)
        val sideCoverage = strongSides / 4.0
        val squareness = QuadGeometry.squarenessScore(quad).toDouble()
        val aspectFit = computeAspectScore(quad, scanMode)

        // Monotonically reward larger valid outer document quadrilaterals over small inner graphic/text boxes
        val areaScore = when {
            area < 0.25 -> (area / 0.25) * 0.55
            area in 0.25..0.86 -> 0.55 + 0.45 * ((area - 0.25) / 0.61)
            else -> ((0.99 - area) / 0.13).coerceIn(0.35, 1.0)
        }
        val borderPenalty = if (borderCorners >= 3) borderCorners * 0.08 else borderCorners * 0.03

        return (0.22 * avgEdgeNorm +
            0.15 * minSideNorm +
            0.15 * sideCoverage +
            0.28 * areaScore +
            0.14 * (0.45 * rectangularity + 0.55 * squareness) +
            0.06 * aspectFit -
            borderPenalty).coerceAtLeast(0.0)
    }

    private fun computeAspectScore(quad: QuadPoints, scanMode: ScanMode): Double {
        val topW = hypot(
            (quad.topRight.x - quad.topLeft.x).toDouble(),
            (quad.topRight.y - quad.topLeft.y).toDouble()
        )
        val bottomW = hypot(
            (quad.bottomRight.x - quad.bottomLeft.x).toDouble(),
            (quad.bottomRight.y - quad.bottomLeft.y).toDouble()
        )
        val leftH = hypot(
            (quad.bottomLeft.x - quad.topLeft.x).toDouble(),
            (quad.bottomLeft.y - quad.topLeft.y).toDouble()
        )
        val rightH = hypot(
            (quad.bottomRight.x - quad.topRight.x).toDouble(),
            (quad.bottomRight.y - quad.topRight.y).toDouble()
        )
        val avgW = (topW + bottomW) * 0.5
        val avgH = max(0.01, (leftH + rightH) * 0.5)
        val ratio = avgW / avgH
        val target = when (scanMode) {
            ScanMode.DOCUMENT -> if (ratio >= 1.0) 1.414 else 0.707
            ScanMode.ID_CARD -> if (ratio >= 1.0) 1.586 else 0.630
            ScanMode.PASSPORT -> if (ratio >= 1.0) 1.420 else 0.704
            ScanMode.RECEIPT -> 0.52
        }
        val diff = abs(ratio - target) / max(target, 0.5)
        return (1.0 - diff * 0.65).coerceIn(0.15, 1.0)
    }

    private fun sampleEdgeStats(
        gradMag: Mat,
        width: Int,
        height: Int,
        a: NormalizedPoint,
        b: NormalizedPoint,
        pointCutoff: Double
    ): Pair<Double, Double> {
        val steps = 17
        var sum = 0.0
        var supportedCount = 0
        var count = 0
        for (i in 1 until steps) {
            val t = i.toFloat() / steps.toFloat()
            val px = ((a.x + (b.x - a.x) * t) * (width - 1)).roundToInt().coerceIn(1, width - 2)
            val py = ((a.y + (b.y - a.y) * t) * (height - 1)).roundToInt().coerceIn(1, height - 2)

            var localMax = 0.0
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val v = gradMag.get(py + dy, px + dx)?.firstOrNull() ?: 0.0
                    if (v > localMax) localMax = v
                }
            }
            sum += localMax
            if (localMax >= pointCutoff) supportedCount++
            count++
        }
        return if (count > 0) {
            (sum / count) to (supportedCount.toDouble() / count.toDouble())
        } else {
            0.0 to 0.0
        }
    }

    private fun computeLaplacianVariance(gray: Mat): Double {
        val scaled = Mat()
        val lap = Mat()
        val mean = MatOfDouble()
        val stdDev = MatOfDouble()
        try {
            val scale = min(240.0 / max(gray.cols(), gray.rows()), 1.0)
            if (scale < 1.0) {
                Imgproc.resize(
                    gray,
                    scaled,
                    Size((gray.cols() * scale).coerceAtLeast(32.0), (gray.rows() * scale).coerceAtLeast(32.0))
                )
            } else {
                gray.copyTo(scaled)
            }
            Imgproc.Laplacian(scaled, lap, CvType.CV_64F)
            Core.meanStdDev(lap, mean, stdDev)
            val sigma = stdDev.toArray().firstOrNull() ?: 0.0
            return sigma * sigma
        } finally {
            scaled.release()
            lap.release()
            mean.release()
            stdDev.release()
        }
    }

    private fun extractYPlaneMat(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): Mat {
        val dup = buffer.duplicate()
        dup.rewind()
        val data = ByteArray(width * height)
        val capacity = dup.limit()

        if (pixelStride == 1 && rowStride == width && capacity >= data.size) {
            dup.get(data)
        } else if (pixelStride == 1) {
            val rowBuf = ByteArray(rowStride)
            for (y in 0 until height) {
                val rowStart = y * rowStride
                if (rowStart >= capacity) break
                dup.position(rowStart)
                val toRead = min(width, capacity - rowStart)
                dup.get(rowBuf, 0, toRead)
                System.arraycopy(rowBuf, 0, data, y * width, toRead)
            }
        } else {
            for (y in 0 until height) {
                val rowStart = y * rowStride
                for (x in 0 until width) {
                    val idx = rowStart + x * pixelStride
                    if (idx >= capacity) break
                    data[y * width + x] = dup.get(idx)
                }
            }
        }

        return Mat(height, width, CvType.CV_8UC1).apply {
            put(0, 0, data)
        }
    }

    private fun cropToValidRect(src: Mat, cropRect: AndroidRect): Mat {
        val left = cropRect.left.coerceIn(0, src.cols() - 1)
        val top = cropRect.top.coerceIn(0, src.rows() - 1)
        val right = cropRect.right.coerceIn(left + 1, src.cols())
        val bottom = cropRect.bottom.coerceIn(top + 1, src.rows())
        val cw = right - left
        val ch = bottom - top
        if (left == 0 && top == 0 && cw == src.cols() && ch == src.rows()) {
            return src
        }
        val sub = Mat(src, Rect(left, top, cw, ch))
        return sub.clone().also { sub.release() }
    }

    private fun rotateGrayMat(src: Mat, rotationDegrees: Int): Mat {
        val code = when (((rotationDegrees % 360) + 360) % 360) {
            90 -> Core.ROTATE_90_CLOCKWISE
            180 -> Core.ROTATE_180
            270 -> Core.ROTATE_90_COUNTERCLOCKWISE
            else -> return src
        }
        val dst = Mat()
        Core.rotate(src, dst, code)
        return dst
    }
}
