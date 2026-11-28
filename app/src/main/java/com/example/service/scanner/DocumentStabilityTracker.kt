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
    val shouldAutoCapture: Boolean
)

class DocumentStabilityTracker(
    private val minBrightness: Double = 36.0,
    private val minSharpnessVariance: Double = 32.0,
    private val maxStableDelta: Float = 0.032f,
    private val requiredStableMs: Long = 1100L,
    private val captureCooldownMs: Long = 2500L
) {
    private var smoothedQuad: QuadPoints? = null
    private var lastValidQuad: QuadPoints? = null
    private var stableStartMs: Long? = null
    private var lastCaptureMs: Long = 0L
    private var missedFrames: Int = 0

    fun reset() {
        smoothedQuad = null
        lastValidQuad = null
        stableStartMs = null
        missedFrames = 0
    }

    fun update(
        detectedQuad: QuadPoints?,
        brightness: Double,
        sharpnessVariance: Double,
        autoCaptureEnabled: Boolean,
        nowMs: Long
    ): StabilityUpdate {
        if (detectedQuad == null) {
            missedFrames++
            if (missedFrames >= 3) {
                smoothedQuad = null
                lastValidQuad = null
                stableStartMs = null
            }
            val quality = if (brightness < minBrightness) {
                DetectionQualityState.LOW_LIGHT
            } else {
                DetectionQualityState.NO_DOCUMENT
            }
            return StabilityUpdate(
                smoothedQuad = smoothedQuad,
                qualityState = quality,
                stabilityProgress = 0f,
                shouldAutoCapture = false
            )
        }

        missedFrames = 0
        val nextSmoothed = smoothedQuad?.let { prev ->
            QuadGeometry.lerpQuad(prev, detectedQuad, alpha = 0.45f)
        } ?: detectedQuad
        smoothedQuad = nextSmoothed

        if (brightness < minBrightness) {
            stableStartMs = null
            lastValidQuad = nextSmoothed
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = DetectionQualityState.LOW_LIGHT,
                stabilityProgress = 0f,
                shouldAutoCapture = false
            )
        }

        if (sharpnessVariance < minSharpnessVariance) {
            stableStartMs = null
            lastValidQuad = nextSmoothed
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = DetectionQualityState.BLURRY,
                stabilityProgress = 0f,
                shouldAutoCapture = false
            )
        }

        val delta = lastValidQuad?.let { QuadGeometry.maxCornerDistance(it, nextSmoothed) } ?: Float.MAX_VALUE
        lastValidQuad = nextSmoothed

        if (delta > maxStableDelta) {
            stableStartMs = nowMs
            return StabilityUpdate(
                smoothedQuad = nextSmoothed,
                qualityState = DetectionQualityState.ALIGNING,
                stabilityProgress = 0f,
                shouldAutoCapture = false
            )
        }

        val startedAt = stableStartMs ?: nowMs.also { stableStartMs = it }
        val elapsed = (nowMs - startedAt).coerceAtLeast(0L)
        val progress = (elapsed.toFloat() / requiredStableMs.toFloat()).coerceIn(0f, 1f)
        val cooldownReady = (nowMs - lastCaptureMs) >= captureCooldownMs

        val shouldCapture = autoCaptureEnabled && progress >= 1f && cooldownReady
        if (shouldCapture) {
            lastCaptureMs = nowMs
            stableStartMs = null
        }

        val state = when {
            progress >= 1f -> DetectionQualityState.LOCKED
            progress > 0.12f -> DetectionQualityState.STABILIZING
            else -> DetectionQualityState.ALIGNING
        }

        return StabilityUpdate(
            smoothedQuad = nextSmoothed,
            qualityState = state,
            stabilityProgress = progress,
            shouldAutoCapture = shouldCapture
        )
    }
}
