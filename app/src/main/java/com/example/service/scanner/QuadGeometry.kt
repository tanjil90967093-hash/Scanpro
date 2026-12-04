package com.example.service.scanner

import com.example.domain.model.NormalizedPoint
import com.example.domain.model.QuadPoints
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class ScoredQuadCandidate(
    val quad: QuadPoints,
    val score: Double,
    val area: Float = QuadGeometry.quadArea(quad)
)

object QuadGeometry {

    /**
     * Filters degenerate/invalid candidates and suppresses smaller quads nested inside a larger
     * valid outer quadrilateral (e.g., tables, graphics, or text boxes inside a document page).
     */
    fun selectBestOuterCandidate(
        candidates: List<ScoredQuadCandidate>,
        minScore: Double = 0.30
    ): ScoredQuadCandidate? {
        val valid = candidates.filter { candidate ->
            candidate.score >= minScore &&
                validateDocumentQuad(candidate.quad, minAreaFraction = 0.05f, maxAreaFraction = 0.97f) &&
                minAspectRectangularity(candidate.quad) >= 0.52f
        }
        if (valid.isEmpty()) return null

        // Sort largest-first among solid candidates to identify true outer document boundaries
        val sortedByArea = valid.sortedByDescending { it.area }

        val adjusted = valid.map { candidate ->
            val enclosingOuter = sortedByArea.firstOrNull { outer ->
                outer !== candidate &&
                    outer.score >= minScore &&
                    outer.area > candidate.area * 1.20f &&
                    containsQuad(outer.quad, candidate.quad)
            }
            if (enclosingOuter != null) {
                // Heavily penalize inner boxes contained within a valid outer paper quad
                candidate.copy(score = candidate.score * 0.30)
            } else {
                candidate
            }
        }

        return adjusted.maxByOrNull { it.score }?.takeIf { it.score >= minScore }
    }

    /**
     * Orders 4 arbitrary normalized points consistently as [topLeft, topRight, bottomRight, bottomLeft].
     * When [imageWidth] and [imageHeight] are provided, ordering runs in true pixel coordinates so
     * portrait/landscape aspect ratios do not skew corner selection on tilted pages.
     */
    fun orderCorners(
        points: List<NormalizedPoint>,
        imageWidth: Int = 1000,
        imageHeight: Int = 1000
    ): QuadPoints? {
        return orderCornersInPixelSpace(points, imageWidth, imageHeight)
    }

    /**
     * Orders 4 arbitrary normalized [0..1] points in true pixel coordinates (`x in 0..imageWidth`,
     * `y in 0..imageHeight`) as `[topLeft, topRight, bottomRight, bottomLeft]`.
     */
    fun orderCornersInPixelSpace(
        points: List<NormalizedPoint>,
        imageWidth: Int,
        imageHeight: Int
    ): QuadPoints? {
        if (points.size != 4) return null
        val w = imageWidth.coerceAtLeast(1).toFloat()
        val h = imageHeight.coerceAtLeast(1).toFloat()

        val clamped = points.map {
            NormalizedPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f))
        }

        // Verify all 4 points are distinct in normalized space
        for (i in 0 until 4) {
            for (j in i + 1 until 4) {
                if (distance(clamped[i], clamped[j]) < 0.005f) return null
            }
        }

        // Convert to true pixel coordinates (px in 0..w, py in 0..h)
        data class PxPt(val norm: NormalizedPoint, val px: Float, val py: Float)
        val pxPts = clamped.map { PxPt(it, it.x * w, it.y * h) }

        // Primary upright / tilted (<45 deg) top-2 / bottom-2 heuristic in pixel space:
        // avoids aspect-ratio distortion when a portrait page is tilted 15-35 degrees.
        val byY = pxPts.sortedBy { it.py }
        val topTwo = byY.take(2).sortedBy { it.px }
        val bottomTwo = byY.drop(2).sortedBy { it.px }
        val yOrderedCandidate = QuadPoints(
            topLeft = topTwo[0].norm,
            topRight = topTwo[1].norm,
            bottomRight = bottomTwo[1].norm,
            bottomLeft = bottomTwo[0].norm
        )
        val yOrderedNormPts = listOf(
            yOrderedCandidate.topLeft,
            yOrderedCandidate.topRight,
            yOrderedCandidate.bottomRight,
            yOrderedCandidate.bottomLeft
        )
        if (isClockwiseConvex(yOrderedNormPts)) {
            return yOrderedCandidate
        }

        // Fallback for >45-degree diamond orientations: centroid clockwise angle + pixel min(px + py)
        val cx = pxPts.sumOf { it.px.toDouble() } / 4.0
        val cy = pxPts.sumOf { it.py.toDouble() } / 4.0
        val clockwise = pxPts.sortedBy { pt ->
            atan2((pt.py - cy), (pt.px - cx))
        }
        val tlIndex = clockwise.indices.minByOrNull { idx ->
            val p = clockwise[idx]
            p.px + p.py
        } ?: return null

        val ordered = List(4) { offset -> clockwise[(tlIndex + offset) % 4].norm }
        return QuadPoints(
            topLeft = ordered[0],
            topRight = ordered[1],
            bottomRight = ordered[2],
            bottomLeft = ordered[3]
        )
    }

    /**
     * Preserves an already-valid clockwise convex [QuadPoints] (for example from Gemini vision or
     * manual user corner dragging), reverses if wound counter-clockwise around the same corners, or
     * falls back to [orderCornersInPixelSpace] if twisted.
     */
    fun ensureClockwiseOrOrderInPixels(
        quad: QuadPoints,
        imageWidth: Int,
        imageHeight: Int
    ): QuadPoints {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        if (isClockwiseConvex(pts)) return quad
        val reversed = listOf(quad.topLeft, quad.bottomLeft, quad.bottomRight, quad.topRight)
        if (isClockwiseConvex(reversed)) {
            return QuadPoints(
                topLeft = reversed[0],
                topRight = reversed[1],
                bottomRight = reversed[2],
                bottomLeft = reversed[3]
            )
        }
        return orderCornersInPixelSpace(pts, imageWidth, imageHeight) ?: quad
    }

    private fun isClockwiseConvex(pts: List<NormalizedPoint>): Boolean {
        if (pts.size != 4) return false
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            // In image coordinates (+x right, +y down), clockwise turns have positive 2D cross product
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross <= 0.0002f) return false
        }
        return true
    }

    fun validateDocumentQuad(
        quad: QuadPoints,
        minAreaFraction: Float = 0.06f,
        maxAreaFraction: Float = 0.95f
    ): Boolean {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        val area = polygonArea(pts)
        if (area < minAreaFraction || area > maxAreaFraction) return false

        if (!isConvexAndNonCrossing(pts)) return false

        // Validate interior angles within [38°, 142°] to handle perspective skew while rejecting spikes
        for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val curr = pts[i]
            val next = pts[(i + 1) % 4]
            val angleDeg = interiorAngleDegrees(prev, curr, next)
            if (angleDeg < 38.0 || angleDeg > 142.0) return false
        }

        val topW = distance(quad.topLeft, quad.topRight)
        val bottomW = distance(quad.bottomLeft, quad.bottomRight)
        val leftH = distance(quad.topLeft, quad.bottomLeft)
        val rightH = distance(quad.topRight, quad.bottomRight)

        if (minOf(topW, bottomW, leftH, rightH) < 0.11f) return false

        val widthRatio = min(topW, bottomW) / max(topW, bottomW).coerceAtLeast(1e-4f)
        val heightRatio = min(leftH, rightH) / max(leftH, rightH).coerceAtLeast(1e-4f)
        if (widthRatio < 0.35f || heightRatio < 0.35f) return false

        val avgW = (topW + bottomW) * 0.5f
        val avgH = (leftH + rightH) * 0.5f
        val aspect = avgW / avgH.coerceAtLeast(0.01f)
        if (aspect < 0.22f || aspect > 4.4f) return false

        return true
    }

    /**
     * Validates a candidate quad in true image pixel dimensions ([imageWidth] x [imageHeight]).
     * Prevents false rejections when a tilted document sits on a tall portrait (e.g., 9:16 or 3:4) photo
     * where normalized [0..1] geometry distorts angles and edge lengths.
     */
    fun validateDocumentQuadInPixels(
        quad: QuadPoints,
        imageWidth: Int,
        imageHeight: Int,
        minAreaFraction: Float = 0.04f,
        maxAreaFraction: Float = 0.99f
    ): Boolean {
        val w = imageWidth.coerceAtLeast(1).toFloat()
        val h = imageHeight.coerceAtLeast(1).toFloat()

        val normPts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        val area = polygonArea(normPts)
        if (area < minAreaFraction || area > maxAreaFraction) return false
        if (!isConvexAndNonCrossing(normPts)) return false

        val pxPts = normPts.map { NormalizedPoint(it.x * w, it.y * h) }
        for (i in 0 until 4) {
            val angleDeg = interiorAngleDegrees(
                pxPts[(i + 3) % 4],
                pxPts[i],
                pxPts[(i + 1) % 4]
            )
            if (angleDeg < 34.0 || angleDeg > 146.0) return false
        }

        val minDim = min(w, h)
        val topW = distance(pxPts[0], pxPts[1])
        val bottomW = distance(pxPts[3], pxPts[2])
        val leftH = distance(pxPts[0], pxPts[3])
        val rightH = distance(pxPts[1], pxPts[2])

        if (minOf(topW, bottomW, leftH, rightH) < minDim * 0.10f) return false

        val widthRatio = min(topW, bottomW) / max(topW, bottomW).coerceAtLeast(1f)
        val heightRatio = min(leftH, rightH) / max(leftH, rightH).coerceAtLeast(1f)
        if (widthRatio < 0.30f || heightRatio < 0.30f) return false

        val avgW = (topW + bottomW) * 0.5f
        val avgH = (leftH + rightH) * 0.5f
        val aspect = avgW / avgH.coerceAtLeast(1f)
        return aspect in 0.20f..5.0f
    }

    /**
     * Permissive convexity check for manual corner adjustment so users can freely drag corners
     * anywhere in [0..1] without twisting the quad into a self-intersecting bowtie.
     */
    fun isValidManualQuad(quad: QuadPoints): Boolean {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        if (polygonArea(pts) < 0.01f) return false
        if (!isConvexAndNonCrossing(pts)) return false
        val minEdge = minOf(
            distance(quad.topLeft, quad.topRight),
            distance(quad.topRight, quad.bottomRight),
            distance(quad.bottomRight, quad.bottomLeft),
            distance(quad.bottomLeft, quad.topLeft)
        )
        return minEdge >= 0.04f
    }

    fun defaultInsetCorners(marginX: Float = 0.06f, marginY: Float = 0.08f): QuadPoints {
        val mx = marginX.coerceIn(0.01f, 0.25f)
        val my = marginY.coerceIn(0.01f, 0.25f)
        return QuadPoints(
            topLeft = NormalizedPoint(mx, my),
            topRight = NormalizedPoint(1f - mx, my),
            bottomRight = NormalizedPoint(1f - mx, 1f - my),
            bottomLeft = NormalizedPoint(mx, 1f - my)
        )
    }

    /**
     * Moves one edge (0=top, 1=right, 2=bottom, 3=left) by (dx, dy) in normalized [0..1] space
     * while preserving a valid convex quad if possible.
     */
    fun translateEdge(quad: QuadPoints, edgeIndex: Int, dx: Float, dy: Float): QuadPoints {
        fun shift(p: NormalizedPoint) = NormalizedPoint(
            x = (p.x + dx).coerceIn(0f, 1f),
            y = (p.y + dy).coerceIn(0f, 1f)
        )
        return when (edgeIndex) {
            0 -> quad.copy(topLeft = shift(quad.topLeft), topRight = shift(quad.topRight))
            1 -> quad.copy(topRight = shift(quad.topRight), bottomRight = shift(quad.bottomRight))
            2 -> quad.copy(bottomRight = shift(quad.bottomRight), bottomLeft = shift(quad.bottomLeft))
            3 -> quad.copy(bottomLeft = shift(quad.bottomLeft), topLeft = shift(quad.topLeft))
            else -> quad
        }
    }

    fun countBorderHuggingCorners(quad: QuadPoints, margin: Float = 0.016f): Int {
        return listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft).count { p ->
            p.x <= margin || p.x >= (1f - margin) || p.y <= margin || p.y >= (1f - margin)
        }
    }

    fun lerpQuad(from: QuadPoints, to: QuadPoints, alpha: Float): QuadPoints {
        val t = alpha.coerceIn(0f, 1f)
        fun lerpPt(a: NormalizedPoint, b: NormalizedPoint) = NormalizedPoint(
            x = a.x + (b.x - a.x) * t,
            y = a.y + (b.y - a.y) * t
        )
        return QuadPoints(
            topLeft = lerpPt(from.topLeft, to.topLeft),
            topRight = lerpPt(from.topRight, to.topRight),
            bottomRight = lerpPt(from.bottomRight, to.bottomRight),
            bottomLeft = lerpPt(from.bottomLeft, to.bottomLeft)
        )
    }

    fun maxCornerDistance(a: QuadPoints, b: QuadPoints): Float {
        return maxOf(
            distance(a.topLeft, b.topLeft),
            distance(a.topRight, b.topRight),
            distance(a.bottomRight, b.bottomRight),
            distance(a.bottomLeft, b.bottomLeft)
        )
    }

    /**
     * Maps normalized [0..1] coordinates from the rotated camera buffer into normalized [0..1]
     * coordinates of a PreviewView using ScaleType.FILL_CENTER.
     * When UseCaseGroup + ViewPort already aligned imageProxy.cropRect to PreviewView's aspect ratio,
     * imageAspect == previewAspect so this simplifies cleanly to identity.
     */
    fun mapImageQuadToPreviewFillCenter(
        quad: QuadPoints,
        imageWidth: Int,
        imageHeight: Int,
        previewWidth: Int,
        previewHeight: Int
    ): QuadPoints {
        if (imageWidth <= 0 || imageHeight <= 0 || previewWidth <= 0 || previewHeight <= 0) {
            return quad
        }
        val imageAspect = imageWidth.toFloat() / imageHeight.toFloat()
        val previewAspect = previewWidth.toFloat() / previewHeight.toFloat()
        if (abs(imageAspect - previewAspect) < 0.015f) {
            return quad
        }

        fun mapPt(pt: NormalizedPoint): NormalizedPoint {
            return if (imageAspect > previewAspect) {
                val visibleWidthFraction = previewAspect / imageAspect
                val offset = (1f - visibleWidthFraction) * 0.5f
                NormalizedPoint(
                    x = ((pt.x - offset) / visibleWidthFraction).coerceIn(-0.25f, 1.25f),
                    y = pt.y.coerceIn(-0.25f, 1.25f)
                )
            } else {
                val visibleHeightFraction = imageAspect / previewAspect
                val offset = (1f - visibleHeightFraction) * 0.5f
                NormalizedPoint(
                    x = pt.x.coerceIn(-0.25f, 1.25f),
                    y = ((pt.y - offset) / visibleHeightFraction).coerceIn(-0.25f, 1.25f)
                )
            }
        }

        return QuadPoints(
            topLeft = mapPt(quad.topLeft),
            topRight = mapPt(quad.topRight),
            bottomRight = mapPt(quad.bottomRight),
            bottomLeft = mapPt(quad.bottomLeft)
        )
    }

    /**
     * Mirrors a quad horizontally (x -> 1 - x) while preserving (TL, TR, BR, BL) winding order.
     * Used to align unmirrored sensor coordinates with a mirrored front-camera PreviewView.
     */
    fun mirrorHorizontally(quad: QuadPoints): QuadPoints {
        fun flip(p: NormalizedPoint) = NormalizedPoint(x = 1f - p.x, y = p.y)
        return QuadPoints(
            topLeft = flip(quad.topRight),
            topRight = flip(quad.topLeft),
            bottomRight = flip(quad.bottomLeft),
            bottomLeft = flip(quad.bottomRight)
        )
    }

    /**
     * Returns true when [inner] is significantly smaller than [outer] and sits inside [outer]'s boundary,
     * indicating [inner] is likely an inner graphic, photo, or text box inside a larger document.
     */
    fun containsQuad(outer: QuadPoints, inner: QuadPoints): Boolean {
        val outerPts = listOf(outer.topLeft, outer.topRight, outer.bottomRight, outer.bottomLeft)
        val innerPts = listOf(inner.topLeft, inner.topRight, inner.bottomRight, inner.bottomLeft)
        val outerArea = polygonArea(outerPts)
        val innerArea = polygonArea(innerPts)
        if (outerArea <= 1e-4f || innerArea >= outerArea * 0.78f) return false

        val centroid = NormalizedPoint(
            x = innerPts.sumOf { it.x.toDouble() }.toFloat() / 4f,
            y = innerPts.sumOf { it.y.toDouble() }.toFloat() / 4f
        )
        if (!isPointInConvexQuad(centroid, outerPts)) return false

        val cornersInside = innerPts.count { isPointInConvexQuad(it, outerPts, margin = 0.01f) }
        return cornersInside >= 3
    }

    fun quadArea(quad: QuadPoints): Float {
        return polygonArea(listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft))
    }

    fun polygonArea(pts: List<NormalizedPoint>): Float {
        if (pts.size < 3) return 0f
        var sum = 0f
        for (i in pts.indices) {
            val j = (i + 1) % pts.size
            sum += pts[i].x * pts[j].y - pts[j].x * pts[i].y
        }
        return abs(sum) * 0.5f
    }

    fun minAspectRectangularity(quad: QuadPoints): Float {
        val area = polygonArea(listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft))
        val minX = minOf(quad.topLeft.x, quad.topRight.x, quad.bottomRight.x, quad.bottomLeft.x)
        val maxX = maxOf(quad.topLeft.x, quad.topRight.x, quad.bottomRight.x, quad.bottomLeft.x)
        val minY = minOf(quad.topLeft.y, quad.topRight.y, quad.bottomRight.y, quad.bottomLeft.y)
        val maxY = maxOf(quad.topLeft.y, quad.topRight.y, quad.bottomRight.y, quad.bottomLeft.y)
        val bboxArea = ((maxX - minX) * (maxY - minY)).coerceAtLeast(1e-4f)
        return (area / bboxArea).coerceIn(0f, 1f)
    }

    /**
     * Combines opposite-side symmetry and corner orthogonality to distinguish true rectangular
     * pages from skewed desk clutter or trapezoidal background noise.
     */
    fun squarenessScore(quad: QuadPoints): Float {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        var maxDeviation = 0.0
        var sumDeviation = 0.0
        for (i in 0 until 4) {
            val angle = interiorAngleDegrees(pts[(i + 3) % 4], pts[i], pts[(i + 1) % 4])
            val dev = abs(angle - 90.0)
            sumDeviation += dev
            if (dev > maxDeviation) maxDeviation = dev
        }
        val angleScore = (1.0 - (sumDeviation / 4.0) / 48.0).coerceIn(0.0, 1.0)
        val topW = distance(quad.topLeft, quad.topRight)
        val bottomW = distance(quad.bottomLeft, quad.bottomRight)
        val leftH = distance(quad.topLeft, quad.bottomLeft)
        val rightH = distance(quad.topRight, quad.bottomRight)
        val wBal = min(topW, bottomW) / max(topW, bottomW).coerceAtLeast(1e-4f)
        val hBal = min(leftH, rightH) / max(leftH, rightH).coerceAtLeast(1e-4f)
        val balanceScore = ((wBal + hBal) * 0.5f).coerceIn(0f, 1f)
        val worstAnglePenalty = if (maxDeviation > 42.0) 0.15f else 0f
        return (0.55f * angleScore.toFloat() + 0.45f * balanceScore - worstAnglePenalty).coerceIn(0f, 1f)
    }

    private fun isPointInConvexQuad(
        pt: NormalizedPoint,
        quadPts: List<NormalizedPoint>,
        margin: Float = 0f
    ): Boolean {
        var hasPos = false
        var hasNeg = false
        for (i in 0 until 4) {
            val a = quadPts[i]
            val b = quadPts[(i + 1) % 4]
            val cross = (b.x - a.x) * (pt.y - a.y) - (b.y - a.y) * (pt.x - a.x)
            if (cross > margin) hasPos = true
            if (cross < -margin) hasNeg = true
            if (hasPos && hasNeg) return false
        }
        return true
    }

    private fun isConvexAndNonCrossing(pts: List<NormalizedPoint>): Boolean {
        val crossSigns = (0 until 4).map { i ->
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val abx = b.x - a.x
            val aby = b.y - a.y
            val bcx = c.x - b.x
            val bcy = c.y - b.y
            abx * bcy - aby * bcx
        }
        val allPos = crossSigns.all { it > 0.0003f }
        val allNeg = crossSigns.all { it < -0.0003f }
        return allPos || allNeg
    }

    private fun interiorAngleDegrees(
        a: NormalizedPoint,
        b: NormalizedPoint,
        c: NormalizedPoint
    ): Double {
        val bax = (a.x - b.x).toDouble()
        val bay = (a.y - b.y).toDouble()
        val bcx = (c.x - b.x).toDouble()
        val bcy = (c.y - b.y).toDouble()
        val mag1 = hypot(bax, bay)
        val mag2 = hypot(bcx, bcy)
        if (mag1 < 1e-5 || mag2 < 1e-5) return 0.0
        val cosTheta = ((bax * bcx + bay * bcy) / (mag1 * mag2)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cosTheta))
    }

    private fun distance(a: NormalizedPoint, b: NormalizedPoint): Float {
        return hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
    }
}
