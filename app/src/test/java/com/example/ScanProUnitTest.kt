package com.example

import com.example.data.local.DocumentEntity
import com.example.data.local.FolderEntity
import com.example.data.local.toEntity
import com.example.domain.model.CapturePreset
import com.example.domain.model.IdPhotoAspect
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfCompressionLevel
import com.example.domain.model.PdfPageSize
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.service.OfficeExportService
import com.example.service.ai.GeminiDocumentCornerDetector
import com.example.service.ai.GeminiToolkitService
import com.example.service.ai.StructuredOfficeContent
import com.example.service.scanner.DetectionQualityState
import com.example.service.scanner.DocumentStabilityTracker
import com.example.service.scanner.QuadGeometry
import com.example.service.scanner.ScoredQuadCandidate
import com.example.ui.screens.ToolkitToolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class ScanProUnitTest {

    @Test
    fun entityDomainRoundTrip_preservesAllDocumentFields() {
        val domain = ScannedDocument(
            id = 42L,
            title = "Tax Invoice 2026",
            pdfPath = "/data/user/0/com.aistudio.scanpro.kqmrtx/files/documents/tax.pdf",
            thumbnailPath = "/data/user/0/com.aistudio.scanpro.kqmrtx/files/thumbnails/tax.jpg",
            pageCount = 3,
            fileSizeBytes = 245_120L,
            folderId = 7L,
            scanMode = ScanMode.RECEIPT,
            isFavorite = true,
            ocrText = "Subtotal $120.00\nTax $12.00",
            ocrScript = OcrScript.LATIN,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_005_000L
        )

        val entity: DocumentEntity = domain.toEntity()
        val restored = entity.toDomain()
        assertEquals(domain, restored)
    }

    @Test
    fun folderEntity_mapsToDomain() {
        val entity = FolderEntity(id = 5L, name = "Travel Passports", createdAt = 123456L)
        val domain = entity.toDomain()
        assertEquals(5L, domain.id)
        assertEquals("Travel Passports", domain.name)
        assertEquals(123456L, domain.createdAt)
    }

    @Test
    fun quadGeometry_ordersScrambledCornersAndValidatesRectangularDocument() {
        val scrambled = listOf(
            NormalizedPoint(0.85f, 0.88f), // BR
            NormalizedPoint(0.14f, 0.12f), // TL
            NormalizedPoint(0.12f, 0.86f), // BL
            NormalizedPoint(0.88f, 0.14f)  // TR
        )
        val ordered = QuadGeometry.orderCorners(scrambled)
        assertNotNull(ordered)
        assertEquals(0.14f, ordered!!.topLeft.x, 0.001f)
        assertEquals(0.88f, ordered.topRight.x, 0.001f)
        assertEquals(0.85f, ordered.bottomRight.x, 0.001f)
        assertEquals(0.12f, ordered.bottomLeft.x, 0.001f)
        assertTrue(QuadGeometry.validateDocumentQuad(ordered))
    }

    @Test
    fun quadGeometry_rejectsTinyOrSeverelyDistortedBackgroundContours() {
        val tinyQuad = QuadPoints(
            topLeft = NormalizedPoint(0.42f, 0.42f),
            topRight = NormalizedPoint(0.55f, 0.42f),
            bottomRight = NormalizedPoint(0.55f, 0.55f),
            bottomLeft = NormalizedPoint(0.42f, 0.55f)
        )
        assertFalse(QuadGeometry.validateDocumentQuad(tinyQuad))

        val collapsedBowtie = QuadPoints(
            topLeft = NormalizedPoint(0.1f, 0.1f),
            topRight = NormalizedPoint(0.9f, 0.9f),
            bottomRight = NormalizedPoint(0.9f, 0.1f),
            bottomLeft = NormalizedPoint(0.1f, 0.9f)
        )
        assertFalse(QuadGeometry.validateDocumentQuad(collapsedBowtie))
    }

    @Test
    fun quadGeometry_mapsImageCoordinatesToFillCenterPreview() {
        val imageQuad = QuadPoints(
            topLeft = NormalizedPoint(0.25f, 0.2f),
            topRight = NormalizedPoint(0.75f, 0.2f),
            bottomRight = NormalizedPoint(0.75f, 0.8f),
            bottomLeft = NormalizedPoint(0.25f, 0.8f)
        )
        // Image 4:3 (1200x900) inside narrower 9:16 (1080x1920) preview crops horizontally
        val mapped = QuadGeometry.mapImageQuadToPreviewFillCenter(
            quad = imageQuad,
            imageWidth = 1200,
            imageHeight = 900,
            previewWidth = 1080,
            previewHeight = 1920
        )
        assertTrue(mapped.topLeft.x < 0.25f)
        assertTrue(mapped.topRight.x > 0.75f)
        assertEquals(0.2f, mapped.topLeft.y, 0.001f)
    }

    @Test
    fun stabilityTracker_handlesLowLightBlurMovementAndAutoCapture() {
        val tracker = DocumentStabilityTracker(
            minBrightness = 40.0,
            minSharpnessVariance = 35.0,
            maxStableDelta = 0.03f,
            requiredStableMs = 1000L,
            captureCooldownMs = 2000L,
            requiredStableFrames = 3
        )
        val steadyQuad = QuadPoints(
            topLeft = NormalizedPoint(0.12f, 0.14f),
            topRight = NormalizedPoint(0.88f, 0.14f),
            bottomRight = NormalizedPoint(0.88f, 0.86f),
            bottomLeft = NormalizedPoint(0.12f, 0.86f)
        )

        // Low light blocks auto capture
        val lowLight = tracker.update(steadyQuad, brightness = 20.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 100L)
        assertEquals(DetectionQualityState.LOW_LIGHT, lowLight.qualityState)
        assertFalse(lowLight.shouldAutoCapture)

        // Blurry frame blocks auto capture
        val blurry = tracker.update(steadyQuad, brightness = 120.0, sharpnessVariance = 15.0, autoCaptureEnabled = true, nowMs = 200L)
        assertEquals(DetectionQualityState.BLURRY, blurry.qualityState)
        assertFalse(blurry.shouldAutoCapture)

        // Steady clear sequence builds stability and triggers auto capture after 3 frames & 1000ms
        val firstSteady = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 95.0, autoCaptureEnabled = true, nowMs = 3000L)
        assertEquals(DetectionQualityState.ALIGNING, firstSteady.qualityState)
        assertFalse(firstSteady.shouldAutoCapture)

        val midSteady = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 95.0, autoCaptureEnabled = true, nowMs = 3550L)
        assertEquals(DetectionQualityState.STABILIZING, midSteady.qualityState)
        assertTrue(midSteady.stabilityProgress > 0.4f)
        assertFalse(midSteady.shouldAutoCapture)

        val locked = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 95.0, autoCaptureEnabled = true, nowMs = 4050L)
        assertEquals(DetectionQualityState.LOCKED, locked.qualityState)
        assertTrue(locked.shouldAutoCapture)

        // 3 missed frames clear the overlay so no ghost rectangle stays on screen
        tracker.update(null, brightness = 120.0, sharpnessVariance = 80.0, autoCaptureEnabled = true, nowMs = 4200L)
        tracker.update(null, brightness = 120.0, sharpnessVariance = 80.0, autoCaptureEnabled = true, nowMs = 4350L)
        val cleared = tracker.update(null, brightness = 120.0, sharpnessVariance = 80.0, autoCaptureEnabled = true, nowMs = 4500L)
        assertNull(cleared.smoothedQuad)
        assertEquals(DetectionQualityState.NO_DOCUMENT, cleared.qualityState)
    }

    @Test
    fun stabilityTracker_respectsAutoCaptureToggleAndCooldown() {
        val tracker = DocumentStabilityTracker(
            minBrightness = 40.0,
            minSharpnessVariance = 35.0,
            maxStableDelta = 0.03f,
            requiredStableMs = 500L,
            captureCooldownMs = 2000L,
            requiredStableFrames = 2
        )
        val steadyQuad = QuadPoints(
            topLeft = NormalizedPoint(0.15f, 0.15f),
            topRight = NormalizedPoint(0.85f, 0.15f),
            bottomRight = NormalizedPoint(0.85f, 0.85f),
            bottomLeft = NormalizedPoint(0.15f, 0.85f)
        )

        // With autoCaptureEnabled = false, tracker reaches LOCKED but never triggers shouldAutoCapture
        tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = false, nowMs = 3000L)
        val lockedManual = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = false, nowMs = 3600L)
        assertEquals(DetectionQualityState.LOCKED, lockedManual.qualityState)
        assertFalse(lockedManual.shouldAutoCapture)

        // Enabling autoCapture triggers once, then cooldown blocks immediate re-trigger
        val firstTrigger = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 3650L)
        assertTrue(firstTrigger.shouldAutoCapture)

        tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 4000L)
        val insideCooldown = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 4600L)
        assertFalse(insideCooldown.shouldAutoCapture)

        // After cooldown expires (3650 + 2000 = 5650), auto capture can fire again
        tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 5200L)
        val afterCooldown = tracker.update(steadyQuad, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 5750L)
        assertTrue(afterCooldown.shouldAutoCapture)
    }

    @Test
    fun quadGeometry_ordersTiltedAndPerspectiveSkewedCornersWithoutBowtie() {
        // Rotated / strongly skewed paper sheet in scrambled vertex order
        val tilted = listOf(
            NormalizedPoint(0.45f, 0.90f), // bottom-ish
            NormalizedPoint(0.86f, 0.42f), // right-ish
            NormalizedPoint(0.14f, 0.56f), // left-ish
            NormalizedPoint(0.54f, 0.12f)  // top-ish
        )
        val ordered = QuadGeometry.orderCorners(tilted)
        assertNotNull(ordered)
        assertTrue(QuadGeometry.validateDocumentQuad(ordered!!))
        assertTrue(QuadGeometry.isValidManualQuad(ordered))
    }

    @Test
    fun quadGeometry_manualCropAllowsCrossCenterConvexDragAndDetectsScreenBorderHugging() {
        // Top-left dragged past x=0.55 while remaining a valid convex quad
        val freeDragQuad = QuadPoints(
            topLeft = NormalizedPoint(0.55f, 0.20f),
            topRight = NormalizedPoint(0.90f, 0.22f),
            bottomRight = NormalizedPoint(0.88f, 0.85f),
            bottomLeft = NormalizedPoint(0.52f, 0.80f)
        )
        assertTrue(QuadGeometry.isValidManualQuad(freeDragQuad))

        // Border-hugging full-screen frame detection
        assertEquals(4, QuadGeometry.countBorderHuggingCorners(QuadPoints.FULL))
        assertEquals(0, QuadGeometry.countBorderHuggingCorners(freeDragQuad))

        // Aspect-matched ViewPort mapping preserves coordinates as identity
        val mapped = QuadGeometry.mapImageQuadToPreviewFillCenter(
            quad = freeDragQuad,
            imageWidth = 720,
            imageHeight = 1280,
            previewWidth = 1080,
            previewHeight = 1920
        )
        assertEquals(freeDragQuad.topLeft.x, mapped.topLeft.x, 0.0001f)
        assertEquals(freeDragQuad.bottomRight.y, mapped.bottomRight.y, 0.0001f)
    }

    @Test
    fun pdfPageSizeAndOcrScripts_haveExpectedDimensionsAndCount() {
        assertEquals(595, PdfPageSize.A4.widthPoints)
        assertEquals(842, PdfPageSize.A4.heightPoints)
        assertEquals(612, PdfPageSize.LETTER.widthPoints)
        assertEquals(792, PdfPageSize.LETTER.heightPoints)
        assertEquals(5, OcrScript.entries.size)
        assertEquals(5, ScanFilter.entries.size)
        assertTrue(ScanFilter.entries.contains(ScanFilter.AUTO_ENHANCE))
        assertEquals(4, ScanMode.entries.size)
    }

    @Test
    fun quadGeometry_defaultInsetAndTranslateEdgeStayConvexAndOrdered() {
        val inset = QuadGeometry.defaultInsetCorners()
        assertTrue(QuadGeometry.validateDocumentQuad(inset))
        assertTrue(QuadGeometry.isValidManualQuad(inset))

        val movedTop = QuadGeometry.translateEdge(inset, edgeIndex = 0, dx = 0f, dy = 0.08f)
        assertTrue(QuadGeometry.isValidManualQuad(movedTop))
        assertEquals(inset.topLeft.y + 0.08f, movedTop.topLeft.y, 0.0001f)
        assertEquals(inset.topRight.y + 0.08f, movedTop.topRight.y, 0.0001f)
        assertEquals(inset.bottomLeft.y, movedTop.bottomLeft.y, 0.0001f)
    }

    @Test
    fun quadGeometry_selectBestOuterCandidateSuppressesNestedInnerBox() {
        val outerPaper = QuadPoints(
            topLeft = NormalizedPoint(0.10f, 0.10f),
            topRight = NormalizedPoint(0.90f, 0.10f),
            bottomRight = NormalizedPoint(0.90f, 0.90f),
            bottomLeft = NormalizedPoint(0.10f, 0.90f)
        )
        val innerGraphicBox = QuadPoints(
            topLeft = NormalizedPoint(0.24f, 0.28f),
            topRight = NormalizedPoint(0.76f, 0.28f),
            bottomRight = NormalizedPoint(0.76f, 0.58f),
            bottomLeft = NormalizedPoint(0.24f, 0.58f)
        )
        val winner = QuadGeometry.selectBestOuterCandidate(
            listOf(
                ScoredQuadCandidate(innerGraphicBox, score = 0.85),
                ScoredQuadCandidate(outerPaper, score = 0.62)
            )
        )
        assertNotNull(winner)
        assertEquals(outerPaper, winner!!.quad)
    }

    @Test
    fun quadGeometry_mirrorHorizontallyPreservesCornerOrder() {
        val quad = QuadPoints(
            topLeft = NormalizedPoint(0.15f, 0.20f),
            topRight = NormalizedPoint(0.75f, 0.22f),
            bottomRight = NormalizedPoint(0.80f, 0.85f),
            bottomLeft = NormalizedPoint(0.18f, 0.82f)
        )
        val mirrored = QuadGeometry.mirrorHorizontally(quad)
        assertEquals(0.25f, mirrored.topLeft.x, 0.0001f)
        assertEquals(0.85f, mirrored.topRight.x, 0.0001f)
        assertEquals(0.82f, mirrored.bottomRight.x, 0.0001f)
        assertEquals(0.20f, mirrored.bottomLeft.x, 0.0001f)
        assertTrue(QuadGeometry.validateDocumentQuad(mirrored))
    }

    @Test
    fun stabilityTracker_rejectsSingleFrameOutliersAppliesEmaAndRequiresNConsecutiveFrames() {
        val tracker = DocumentStabilityTracker(
            minBrightness = 40.0,
            minSharpnessVariance = 35.0,
            maxStableDelta = 0.03f,
            requiredStableMs = 400L,
            captureCooldownMs = 2000L,
            emaAlpha = 0.30f,
            outlierJumpThreshold = 0.14f,
            outlierConfirmationFrames = 3,
            requiredStableFrames = 5
        )
        val outer = QuadPoints(
            topLeft = NormalizedPoint(0.10f, 0.12f),
            topRight = NormalizedPoint(0.90f, 0.12f),
            bottomRight = NormalizedPoint(0.90f, 0.88f),
            bottomLeft = NormalizedPoint(0.10f, 0.88f)
        )
        val slightShift = QuadPoints(
            topLeft = NormalizedPoint(0.12f, 0.14f),
            topRight = NormalizedPoint(0.92f, 0.14f),
            bottomRight = NormalizedPoint(0.92f, 0.90f),
            bottomLeft = NormalizedPoint(0.12f, 0.90f)
        )
        val innerOutlier = QuadPoints(
            topLeft = NormalizedPoint(0.30f, 0.30f),
            topRight = NormalizedPoint(0.70f, 0.30f),
            bottomRight = NormalizedPoint(0.70f, 0.60f),
            bottomLeft = NormalizedPoint(0.30f, 0.60f)
        )

        // Frame 1: initializes smoothed quad
        val f1 = tracker.update(outer, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1000L)
        assertEquals(1, f1.consecutiveStableFrames)

        // Frame 2: EMA moves 30% toward slightShift (0.10 -> 0.106) instead of snapping to 0.12
        val f2 = tracker.update(slightShift, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1120L)
        assertEquals(0.106f, f2.smoothedQuad!!.topLeft.x, 0.0005f)
        assertEquals(2, f2.consecutiveStableFrames)

        // Frame 3: single-frame inner-box outlier is rejected and does NOT pull smoothedQuad
        val outlierUpdate = tracker.update(innerOutlier, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1240L)
        assertTrue(outlierUpdate.wasOutlierRejected)
        assertEquals(0.106f, outlierUpdate.smoothedQuad!!.topLeft.x, 0.0005f)

        // Frames 4..7: 4 more steady frames reach N=5 consecutive stable frames & lock
        tracker.update(slightShift, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1360L)
        tracker.update(slightShift, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1480L)
        tracker.update(slightShift, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1600L)
        val locked = tracker.update(slightShift, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1720L)
        assertEquals(DetectionQualityState.LOCKED, locked.qualityState)
        assertTrue(locked.shouldAutoCapture)
    }

    @Test
    fun stabilityTracker_rejectsPanningMaskedByEmaAndHoldsSingleFrameGraceBuffer() {
        val tracker = DocumentStabilityTracker(
            minBrightness = 40.0,
            minSharpnessVariance = 35.0,
            maxStableDelta = 0.024f,
            requiredStableMs = 400L,
            captureCooldownMs = 2000L,
            emaAlpha = 0.25f,
            requiredStableFrames = 4,
            maxMissedFramesHold = 3
        )
        // Continuous panning by 0.035 per frame: EMA step is only ~0.00875 < 0.024,
        // but raw corner movement exceeds maxStableDelta so it must NOT advance toward lock.
        val q0 = QuadPoints(
            topLeft = NormalizedPoint(0.10f, 0.12f),
            topRight = NormalizedPoint(0.80f, 0.12f),
            bottomRight = NormalizedPoint(0.80f, 0.80f),
            bottomLeft = NormalizedPoint(0.10f, 0.80f)
        )
        val q1 = QuadPoints(
            topLeft = NormalizedPoint(0.135f, 0.12f),
            topRight = NormalizedPoint(0.835f, 0.12f),
            bottomRight = NormalizedPoint(0.835f, 0.80f),
            bottomLeft = NormalizedPoint(0.135f, 0.80f)
        )
        val q2 = QuadPoints(
            topLeft = NormalizedPoint(0.17f, 0.12f),
            topRight = NormalizedPoint(0.87f, 0.12f),
            bottomRight = NormalizedPoint(0.87f, 0.80f),
            bottomLeft = NormalizedPoint(0.17f, 0.80f)
        )

        tracker.update(q0, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1000L)
        val pan1 = tracker.update(q1, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1200L)
        val pan2 = tracker.update(q2, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1500L)
        assertFalse(pan1.shouldAutoCapture)
        assertFalse(pan2.shouldAutoCapture)
        assertEquals(0, pan2.consecutiveStableFrames)

        // Hold steady on q2: first ~2 frames finish EMA catch-up, next 2 frames advance stable count to 2
        tracker.update(q2, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1600L)
        tracker.update(q2, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1720L)
        tracker.update(q2, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1840L)
        val beforeDrop = tracker.update(q2, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 1960L)
        assertEquals(2, beforeDrop.consecutiveStableFrames)

        val singleGraceDrop = tracker.update(null, brightness = 130.0, sharpnessVariance = 90.0, autoCaptureEnabled = true, nowMs = 2080L)
        assertNotNull(singleGraceDrop.smoothedQuad)
        assertEquals(2, singleGraceDrop.consecutiveStableFrames)
        assertFalse(singleGraceDrop.shouldAutoCapture)

        // While a capture is already in progress, autoCapture never re-fires
        val duringCapture = tracker.update(
            q2,
            brightness = 130.0,
            sharpnessVariance = 90.0,
            autoCaptureEnabled = true,
            nowMs = 2300L,
            isCaptureInProgress = true
        )
        assertFalse(duringCapture.shouldAutoCapture)
    }

    @Test
    fun quadGeometry_squarenessScoreRewardsRectanglesOverSkewedNoise() {
        val cleanPage = QuadPoints(
            topLeft = NormalizedPoint(0.12f, 0.10f),
            topRight = NormalizedPoint(0.88f, 0.11f),
            bottomRight = NormalizedPoint(0.89f, 0.89f),
            bottomLeft = NormalizedPoint(0.11f, 0.88f)
        )
        val heavySkew = QuadPoints(
            topLeft = NormalizedPoint(0.28f, 0.15f),
            topRight = NormalizedPoint(0.86f, 0.22f),
            bottomRight = NormalizedPoint(0.92f, 0.85f),
            bottomLeft = NormalizedPoint(0.12f, 0.72f)
        )
        assertTrue(QuadGeometry.squarenessScore(cleanPage) > 0.90f)
        assertTrue(QuadGeometry.squarenessScore(cleanPage) > QuadGeometry.squarenessScore(heavySkew))
    }

    @Test
    fun geminiCornerParser_supportsObjectAndArraySchemasAndPixelOrdering() {
        val objectJson = """
            {
              "top_left": {"x": 140, "y": 95},
              "top_right": {"x": 890, "y": 135},
              "bottom_right": {"x": 855, "y": 930},
              "bottom_left": {"x": 105, "y": 895}
            }
        """.trimIndent()
        val parsedObj = GeminiDocumentCornerDetector.parseCornersJson(objectJson, imageWidth = 1080, imageHeight = 1920)
        assertNotNull(parsedObj)
        assertEquals(0.14f, parsedObj!!.topLeft.x, 0.0001f)
        assertEquals(0.095f, parsedObj.topLeft.y, 0.0001f)
        assertEquals(0.89f, parsedObj.topRight.x, 0.0001f)
        assertEquals(0.855f, parsedObj.bottomRight.x, 0.0001f)

        val validArrayJson = """
            {
              "top_left": [120, 90],
              "top_right": [880, 110],
              "bottom_right": [895, 920],
              "bottom_left": [105, 905]
            }
        """.trimIndent()
        val parsed = GeminiDocumentCornerDetector.parseCornersJson(validArrayJson, imageWidth = 1080, imageHeight = 1920)
        assertNotNull(parsed)
        assertEquals(0.12f, parsed!!.topLeft.x, 0.0001f)
        assertEquals(0.09f, parsed.topLeft.y, 0.0001f)

        // Clamps out-of-bounds values cleanly and reorders scrambled labels
        val scrambledAndClamped = """
            {
              "top_left": [920, 910],
              "top_right": [-40, 80],
              "bottom_right": [110, 940],
              "bottom_left": [1040, 90]
            }
        """.trimIndent()
        val ordered = GeminiDocumentCornerDetector.parseCornersJson(scrambledAndClamped, imageWidth = 1080, imageHeight = 1920)
        assertNotNull(ordered)
        assertEquals(0.0f, ordered!!.topLeft.x, 0.0001f)
        assertEquals(0.08f, ordered.topLeft.y, 0.0001f)
        assertEquals(1.0f, ordered.topRight.x, 0.0001f)

        // Rejects tiny inner boxes and malformed JSON
        val tinyBoxJson = """
            {
              "top_left": {"x": 450, "y": 450},
              "top_right": {"x": 520, "y": 450},
              "bottom_right": {"x": 520, "y": 520},
              "bottom_left": {"x": 450, "y": 520}
            }
        """.trimIndent()
        assertNull(GeminiDocumentCornerDetector.parseCornersJson(tinyBoxJson))
        assertNull(GeminiDocumentCornerDetector.parseCornersJson("{not valid json"))
    }

    @Test
    fun quadGeometry_ordersTiltedPortraitDocumentInPixelSpaceWithoutRotating90Degrees() {
        // Portrait 1080x1920 image of a notebook tilted clockwise ~20 degrees:
        // topLeft=(0.24, 0.14), topRight=(0.88, 0.28), bottomRight=(0.74, 0.90), bottomLeft=(0.10, 0.76)
        val scrambled = listOf(
            NormalizedPoint(0.74f, 0.90f),
            NormalizedPoint(0.10f, 0.76f),
            NormalizedPoint(0.88f, 0.28f),
            NormalizedPoint(0.24f, 0.14f)
        )
        val ordered = QuadGeometry.orderCornersInPixelSpace(scrambled, imageWidth = 1080, imageHeight = 1920)
        assertNotNull(ordered)
        assertEquals(0.24f, ordered!!.topLeft.x, 0.0001f)
        assertEquals(0.14f, ordered.topLeft.y, 0.0001f)
        assertEquals(0.88f, ordered.topRight.x, 0.0001f)
        assertEquals(0.28f, ordered.topRight.y, 0.0001f)
        assertEquals(0.74f, ordered.bottomRight.x, 0.0001f)
        assertEquals(0.10f, ordered.bottomLeft.x, 0.0001f)
    }

    @Test
    fun officeExportService_buildsValidOpenXmlArchivesForWordExcelAndPpt() {
        val sample = StructuredOfficeContent(
            title = "Q4 Invoice & Summary <2026>",
            paragraphs = listOf("Total due: $450.00", "Thank you for your business."),
            tableRows = listOf(listOf("Item", "Amount"), listOf("Scanner Paper", "450")),
            slides = listOf("Executive Summary" to listOf("Revenue grew 22%", "Expenses reduced")),
            engineLabel = "UnitTest"
        )

        fun collectZipPaths(bytes: ByteArray): Set<String> {
            val paths = mutableSetOf<String>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    paths.add(entry.name)
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            return paths
        }

        val docxEntries = collectZipPaths(OfficeExportService.buildDocxBytes(sample))
        assertTrue(docxEntries.containsAll(listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml")))

        val xlsxEntries = collectZipPaths(OfficeExportService.buildXlsxBytes(sample))
        assertTrue(
            xlsxEntries.containsAll(
                listOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/styles.xml")
            )
        )

        val pptxEntries = collectZipPaths(OfficeExportService.buildPptxBytes(sample))
        assertTrue(
            pptxEntries.containsAll(
                listOf("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml", "ppt/slides/slide1.xml")
            )
        )
        assertEquals("A", OfficeExportService.columnLetters(0))
        assertEquals("AA", OfficeExportService.columnLetters(26))
        assertEquals("A &amp; B &lt;C&gt;", OfficeExportService.xmlEscape("A & B <C>"))
    }

    @Test
    fun toolkitParsersAndEnums_coverAll26ToolsAndModes() {
        assertEquals(26, ToolkitToolId.entries.size)
        assertEquals(5, CapturePreset.entries.size)
        assertEquals(3, IdPhotoAspect.entries.size)
        assertEquals(3, PdfCompressionLevel.entries.size)

        val formattedMath = GeminiToolkitService.formatOfflineFormulaText("x * y >= 10 -> alpha + beta")
        assertTrue(formattedMath.contains("×"))
        assertTrue(formattedMath.contains("≥"))
        assertTrue(formattedMath.contains("→"))

        val rows = GeminiToolkitService.parseRowsForSpreadsheet("Item | Qty | Price\nPen | 2 | 5")
        assertEquals(2, rows.size)
        assertEquals(listOf("Item", "Qty", "Price"), rows[0])

        val slides = GeminiToolkitService.parseSlidesFromText("Deck", "• Point A\n• Point B\n• Point C")
        assertEquals(1, slides.size)
        assertEquals(listOf("Point A", "Point B", "Point C"), slides[0].second)
    }

    @Test
    fun geminiDetector_resolvesDirectOrBuildConfigKeyAndValidatesTiltedPortraitQuadInPixels() {
        assertEquals(
            "secret-direct-key",
            GeminiDocumentCornerDetector.resolveApiKey(
                directKey = "secret-direct-key",
                buildConfigKey = "secret-buildconfig-key"
            )
        )
        assertEquals(
            "secret-buildconfig-key",
            GeminiDocumentCornerDetector.resolveApiKey(
                directKey = "PASTE_YOUR_GEMINI_API_KEY_HERE",
                buildConfigKey = "secret-buildconfig-key"
            )
        )
        assertEquals(
            "",
            GeminiDocumentCornerDetector.resolveApiKey(
                directKey = "PASTE_YOUR_GEMINI_API_KEY_HERE",
                buildConfigKey = "PASTE_YOUR_GEMINI_API_KEY_HERE"
            )
        )

        // Tilted notebook on a 1080x1920 portrait photo over patterned background
        val tiltedNotebookJson = """
            {
              "top_left": [320, 140],
              "top_right": [910, 290],
              "bottom_right": [730, 890],
              "bottom_left": [130, 740]
            }
        """.trimIndent()
        val parsed = GeminiDocumentCornerDetector.parseCornersJson(
            jsonString = tiltedNotebookJson,
            imageWidth = 1080,
            imageHeight = 1920
        )
        assertNotNull(parsed)
        assertTrue(QuadGeometry.validateDocumentQuadInPixels(parsed!!, 1080, 1920))
    }
}
