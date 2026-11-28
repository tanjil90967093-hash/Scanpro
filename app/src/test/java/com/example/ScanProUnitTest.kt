package com.example

import com.example.data.local.DocumentEntity
import com.example.data.local.FolderEntity
import com.example.data.local.toEntity
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfPageSize
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanFilter
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.service.scanner.DetectionQualityState
import com.example.service.scanner.DocumentStabilityTracker
import com.example.service.scanner.QuadGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
            captureCooldownMs = 2000L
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

        // Steady clear sequence builds stability and triggers auto capture after 1000ms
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
            captureCooldownMs = 2000L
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
}
