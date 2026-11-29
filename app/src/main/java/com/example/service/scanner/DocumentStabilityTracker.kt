package com.example.service.scanner

import com.example.domain.model.QuadPoints

enum class DetectionQualityState {
    NO_DOCUMENT,
    LOW_LIGHT,
    BLURRY,
    ALIGNING,
    STABILIZING,
    LOCKED
}

data class StabilityUpdate(
    val smoothedQuad: QuadPoints?,
    val qualityState: DetectionQualityState,
    val stabilityProgress: Float,
    val consecutiveStableFrames: Int,
    val shouldAutoCapture: Boolean,
    val wasOutlierRejected: Boolean = false
)

/**
 * Stabilizes noisy frame-by-frame document corner detections using:
 * 1. Single-frame outlier & inner-box collapse rejection (with N-frame confirmation for real scene shifts).
 * 2. Micro-jitter deadband + Exponential Moving Average (EMA) smoothing.
 * 3. Consecutive-frame stability counter + smooth decay/hold so the "hold steady" state never flickers.
 */
class DocumentStabilityTracker(
    private val minBrightness: Double = 36.0,
    private val minSharpnessVariance: Double = 32.0,
    private val maxStableDelta: Float = 0.024f,
    private val requiredStableMs: Long = 850L,
    private val captureCooldownMs: Long = 2600L,
    private val emaAlpha: Float = 0.26f,
    private val microJitterDeadband: Float = 0.0045f,
    private val outlierJumpThreshold: Float = 0.14f,
    private val outlierAreaCollapseRatio: Float = 0.50f,
    private val outlierConfirmationFrames: Int = 3,
    private val requiredStableFrames: Int = 6,
    private val maxMissedFramesHold: Int = 3
) {
    private var smoothedQuad: QuadPoints? = null
    private var lastValidQuad: QuadPoints? = null
    private var lastRawInlierQuad: QuadPoints? = null
    private var pendingOutlierQuad: QuadPoints? = null
    private var consecutiveOutlierFrames: Int = 0
    private var consecutiveStableFrames: Int = 0
    private var stableStartMs: Long? = null
    private var lastCaptureMs: Long? = null
    private var missedFrames: Int = 0

    fun reset() {
        smoothedQuad = null
        lastValidQuad = null
        lastRawInlierQuad = null
        pendingOutlierQuad = null
        consecutiveOutlierFrames = 0
        consecutiveStableFrames = 0
        stableStartMs = null
        missedFrames = 0
    }

    fun update(
        detectedQuad: QuadPoints?,
        brightness: Double,
        sharpnessVariance: Double,
        autoCaptureEnabled: Boolean,
        nowMs: Long,
        isCaptureInProgress: Boolean = false
    ): StabilityUpdate {
        if (isCaptureInProgress) {
            return StabilityUpdate(
                smoothedQuad = smoothedQuad,
                qualityState = if (smoothedQuad != null) DetectionQualityState.LOCKED else DetectionQualityState.NO_DOCUMENT,
                stabilityProgress = if (smoothedQuad != null) 1f else 0f,
                consecutiveStableFrames = consecutiveStableFrames,
                shouldAutoCapture = false,
                wasOutlierRejected = false
            )
        }

        // Handle dropped frames: hold last valid corners through a short grace buffer so UI never flickers
        if (detectedQuad == null) {
            missedFrames++
            pendingOutlierQuad = null
            consecutiveOutlierFrames = 0

            // Single missed frame acts as a pure grace hold; subsequent misses decay and then clear
            if (missedFrames >= 2) {
                consecutiveStableFrames = (consecutiveStableFrames - 1).coerceAtLeast(0)
            }

            if (missedFrames >= maxMissedFramesHold) {
                smoothedQuad = null
                lastValidQuad = null
                lastRawInlierQuad = null
                stableStartMs = null
                consecutiveStableFrames = 0
            }

            val quality = when {
                brightness < minBrightness -> DetectionQualityState.LOW_LIGHT
                smoothedQuad != null -> progressToQualityState(
                    progress = currentProgress(nowMs),
                    shouldCapture = false
                )
                else -> DetectionQualityState.NO_DOCUMENT
            }

            return StabilityUpdate(
                smoothedQuad = smoothedQuad,
                qualityState = quality,
                stabilityProgress = if (smoothedQuad != null) currentProgress(nowMs) else 0f,
                consecutiveStableFrames = consecutiveStableFrames,
                shouldAutoCapture = false,
                wasOutlierRejected = false
            )
        }

        missedFrames = 0

        // Outlier rejection against the current smoothed quad
        val currentSmoothed = smoothedQuad
        if (currentSmoothed != null && isOutlierJump(currentSmoothed, detectedQuad)) {
            val prevOutlier = pendingOutlierQuad
            if (prevOutlier != null && QuadGeometry.maxCornerDistance(prevOutlier, detectedQuad) <= outlierJumpThreshold) {
                consecutiveOutlierFrames++
            } else {
                consecutiveOutlierFrames = 1
            }
            pendingOutlierQuad = detectedQuad

            // Hold last valid quad until outlier is confirmed as a real camera/document shift
            if (consecutiveOutlierFrames < outlierConfirmationFrames) {
                consecutiveStableFrames = (consecutiveStableFrames - 1).coerceAtLeast(0)
                val progress = currentProgress(nowMs)
                return StabilityUpdate(
                    smoothedQuad = currentSmoothed,
                    qualityState = progressToQualityState(progress, shouldCapture = false),
                    stabilityProgress = progress,
                    consecutiveStableFrames = consecutiveStableFrames,
                    shouldAutoCapture = false,
                    wasOutlierRejected = true
                )
            }

            // Confirmed scene shift: transition cleanly to the new document position
            smoothedQuad = QuadGeometry.lerpQuad(currentSmoothed, detectedQuad, alpha = 0.65f)
            lastValidQuad = smoothedQuad
            lastRawInlierQuad = detectedQuad
            pendingOutlierQuad = null
            consecutiveOutlierFrames = 0
            consecutiveStableFrames = 0
            stableStartMs = nowMs
            return StabilityUpdate(
                smoothedQuad = smoothedQuad,
                qualityState = DetectionQualityState.ALIGNING,
                stabilityProgress = 0f,
                consecutiveStableFrames = 0,
                shouldAutoCapture = false,
                wasOutlierRejected = false
            )
        }

        // Valid inlier detection: clear any pending outlier state
        pendingOutlierQuad = null
        consecutiveOutlierFrames = 0

        // EMA smoothing with micro-jitter deadband so corners glide instead of vibrating
        val nextSmoothed = if (currentSmoothed == null) {
            detectedQuad
        } else {
            val rawDelta = QuadGeometry.maxCornerDistance(currentSmoothed, detectedQuad)
            if (rawDelta <= microJitterDeadband) {
                currentSmoothed
            } else {
                QuadGeometry.lerpQuad(currentSmoothed, detectedQuad, alpha = emaAlpha)
            }
        }
        smoothedQuad = nextSmoothed

        if (brightness < minBrightness) {
            consecutiveStableFrames = (consecutiveStableFrames - 1).coerceAtLeast(0)
            stableStartMs = null
            lastValidQuad = nextSmoothed
            lastRawInlierQuad = detectedQuad
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = DetectionQualityState.LOW_LIGHT,
                stabilityProgress = 0f,
                consecutiveStableFrames = consecutiveStableFrames,
                shouldAutoCapture = false
            )
        }

        if (sharpnessVariance < minSharpnessVariance) {
            consecutiveStableFrames = (consecutiveStableFrames - 1).coerceAtLeast(0)
            stableStartMs = null
            lastValidQuad = nextSmoothed
            lastRawInlierQuad = detectedQuad
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = DetectionQualityState.BLURRY,
                stabilityProgress = 0f,
                consecutiveStableFrames = consecutiveStableFrames,
                shouldAutoCapture = false
            )
        }

        // Measure true corner movement on the raw detected corners (not just post-EMA corners)
        // so steady hand panning cannot masquerade as locked stability.
        val rawFrameMovement = lastRawInlierQuad?.let {
            QuadGeometry.maxCornerDistance(it, detectedQuad)
        } ?: 0f
        val driftFromSmoothed = QuadGeometry.maxCornerDistance(nextSmoothed, detectedQuad)
        val smoothedMovement = lastValidQuad?.let {
            QuadGeometry.maxCornerDistance(it, nextSmoothed)
        } ?: 0f
        val movement = maxOf(rawFrameMovement, driftFromSmoothed, smoothedMovement)

        lastValidQuad = nextSmoothed
        lastRawInlierQuad = detectedQuad

        if (movement > maxStableDelta) {
            // Smooth decay on moderate movement instead of snapping stability to 0 on a minor wobble
            consecutiveStableFrames = (consecutiveStableFrames - 1).coerceAtLeast(0)
            if (consecutiveStableFrames == 0) {
                stableStartMs = nowMs
            }
            val progress = currentProgress(nowMs)
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = progressToQualityState(progress, shouldCapture = false),
                stabilityProgress = progress,
                consecutiveStableFrames = consecutiveStableFrames,
                shouldAutoCapture = false
            )
        }

        // All 4 corners stayed within maxStableDelta: advance stability & hold timer
        if (stableStartMs == null) {
            stableStartMs = nowMs
        }
        consecutiveStableFrames = (consecutiveStableFrames + 1).coerceAtMost(requiredStableFrames)

        val progress = currentProgress(nowMs)
        val cooldownReady = lastCaptureMs?.let { (nowMs - it) >= captureCooldownMs } ?: true
        val isReadyToLock = consecutiveStableFrames >= requiredStableFrames && progress >= 1f
        val shouldCapture = autoCaptureEnabled && isReadyToLock && cooldownReady

        if (shouldCapture) {
            lastCaptureMs = nowMs
            stableStartMs = null
            consecutiveStableFrames = 0
        }

        return StabilityUpdate(
            smoothedQuad = nextSmoothed,
            qualityState = progressToQualityState(progress, shouldCapture = isReadyToLock),
            stabilityProgress = progress,
            consecutiveStableFrames = if (shouldCapture) requiredStableFrames else consecutiveStableFrames,
            shouldAutoCapture = shouldCapture
        )
    }

    private fun isOutlierJump(previous: QuadPoints, candidate: QuadPoints): Boolean {
        val jumpDist = QuadGeometry.maxCornerDistance(previous, candidate)
        if (jumpDist > outlierJumpThreshold) return true

        val prevArea = QuadGeometry.quadArea(previous)
        val newArea = QuadGeometry.quadArea(candidate)
        // Reject sudden collapse onto an inner text/graphic box while tracking outer paper
        return prevArea > 0.20f && newArea < prevArea * outlierAreaCollapseRatio
    }

    private fun currentProgress(nowMs: Long): Float {
        val frameProgress = (consecutiveStableFrames.toFloat() / requiredStableFrames.coerceAtLeast(1).toFloat())
            .coerceIn(0f, 1f)
        val startedAt = stableStartMs ?: return 0f
        val timeProgress = if (requiredStableMs <= 0L) {
            1f
        } else {
            ((nowMs - startedAt).coerceAtLeast(0L).toFloat() / requiredStableMs.toFloat()).coerceIn(0f, 1f)
        }
        return minOf(frameProgress, timeProgress)
    }

    private fun progressToQualityState(progress: Float, shouldCapture: Boolean): DetectionQualityState {
        return when {
            shouldCapture || progress >= 1f -> DetectionQualityState.LOCKED
            progress >= 0.15f -> DetectionQualityState.STABILIZING
            else -> DetectionQualityState.ALIGNING
        }
    }
}
