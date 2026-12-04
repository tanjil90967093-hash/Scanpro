package com.example.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.domain.model.PdfCompressionLevel
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ExportedImageResult(
    val file: File,
    val galleryUri: Uri?,
    val width: Int,
    val height: Int
)

data class PdfCompressionReport(
    val outputFile: File,
    val pageCount: Int,
    val originalBytes: Long,
    val compressedBytes: Long
) {
    val savingsPercent: Int
        get() = if (originalBytes <= 0L) 0
        else (((originalBytes - compressedBytes).toFloat() / originalBytes.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 99)
}

class PdfToolkitService(private val context: Context) {

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInitialized() {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    suspend fun renderPageThumbnails(
        pdfFile: File,
        maxWidth: Int = 340,
        maxPages: Int = 60
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) return@withContext emptyList()
        val list = mutableListOf<Bitmap>()
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = min(renderer.pageCount, maxPages)
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val ratio = page.height.toFloat() / page.width.coerceAtLeast(1)
                            val w = maxWidth.coerceAtLeast(120)
                            val h = (w * ratio).roundToInt().coerceAtLeast(120)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            list.add(bmp)
                        }
                    }
                }
            }
        }
        list
    }

    suspend fun exportPdfToImages(
        pdfFile: File,
        baseName: String,
        saveToGallery: Boolean = true
    ): Result<List<ExportedImageResult>> = withContext(Dispatchers.IO) {
        runCatching {
            require(pdfFile.exists()) { "PDF file not found" }
            val exportDir = File(context.filesDir, "edited_images").apply { if (!exists()) mkdirs() }
            val safeBase = baseName.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "page" }
            val results = mutableListOf<ExportedImageResult>()

            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    require(renderer.pageCount > 0) { "PDF has no pages" }
                    for (i in 0 until renderer.pageCount) {
                        val bmp = renderer.openPage(i).use { page ->
                            val targetW = 1400
                            val targetH = (targetW * (page.height.toFloat() / page.width.coerceAtLeast(1)))
                                .roundToInt()
                                .coerceAtLeast(200)
                            Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).apply {
                                eraseColor(Color.WHITE)
                                page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                        try {
                            val file = File(exportDir, "${safeBase}_p${i + 1}_${System.currentTimeMillis()}.jpg")
                            FileOutputStream(file).use { out ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                            }
                            val galleryUri = if (saveToGallery) {
                                saveJpegToGallery(file, "${safeBase}_p${i + 1}")
                            } else null
                            results.add(
                                ExportedImageResult(
                                    file = file,
                                    galleryUri = galleryUri,
                                    width = bmp.width,
                                    height = bmp.height
                                )
                            )
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                }
            }
            results
        }
    }

    suspend fun exportPdfToLongImage(
        pdfFile: File,
        baseName: String,
        saveToGallery: Boolean = true
    ): Result<ExportedImageResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(pdfFile.exists()) { "PDF file not found" }
            val exportDir = File(context.filesDir, "edited_images").apply { if (!exists()) mkdirs() }
            val safeBase = baseName.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "long_page" }
            val renderedPages = mutableListOf<Bitmap>()
            try {
                val targetWidth = 1080
                val maxTotalHeight = 14_000
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        require(renderer.pageCount > 0) { "PDF has no pages" }
                        // Adapt per-page height if many pages so total stitched height stays OOM-safe
                        val pageLimit = min(renderer.pageCount, 24)
                        val approxRatio = 1.414f
                        val adaptiveWidth = if (pageLimit * targetWidth * approxRatio > maxTotalHeight) {
                            (maxTotalHeight / (pageLimit * approxRatio)).roundToInt().coerceIn(480, targetWidth)
                        } else {
                            targetWidth
                        }
                        for (i in 0 until pageLimit) {
                            renderer.openPage(i).use { page ->
                                val ratio = page.height.toFloat() / page.width.coerceAtLeast(1)
                                val h = (adaptiveWidth * ratio).roundToInt().coerceAtLeast(150)
                                val bmp = Bitmap.createBitmap(adaptiveWidth, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                renderedPages.add(bmp)
                            }
                        }
                    }
                }

                val separatorPx = 12
                val totalW = renderedPages.maxOf { it.width }
                val totalH = renderedPages.sumOf { it.height } + separatorPx * max(0, renderedPages.size - 1)
                val stitched = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(stitched)
                canvas.drawColor(Color.rgb(241, 245, 249))
                var curY = 0f
                renderedPages.forEach { pageBmp ->
                    canvas.drawBitmap(pageBmp, 0f, curY, null)
                    curY += pageBmp.height + separatorPx
                }

                try {
                    val file = File(exportDir, "${safeBase}_long_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(file).use { out ->
                        stitched.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                    val galleryUri = if (saveToGallery) {
                        saveJpegToGallery(file, "${safeBase}_long")
                    } else null
                    ExportedImageResult(
                        file = file,
                        galleryUri = galleryUri,
                        width = stitched.width,
                        height = stitched.height
                    )
                } finally {
                    if (!stitched.isRecycled) stitched.recycle()
                }
            } finally {
                renderedPages.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    suspend fun mergePdfFiles(
        inputFiles: List<File>,
        outputFile: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(inputFiles.size >= 2) { "Select at least 2 PDF files to merge" }
            val outDoc = PdfDocument()
            var totalPages = 0
            try {
                for (file in inputFiles) {
                    if (!file.exists()) continue
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            for (i in 0 until renderer.pageCount) {
                                totalPages++
                                val (pageW, pageH, bmp) = renderer.openPage(i).use { page ->
                                    val wPts = page.width.coerceAtLeast(300)
                                    val hPts = page.height.coerceAtLeast(300)
                                    val renderW = 1350
                                    val renderH = (renderW * (hPts.toFloat() / wPts)).roundToInt().coerceAtLeast(200)
                                    val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                                    bitmap.eraseColor(Color.WHITE)
                                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    Triple(wPts, hPts, bitmap)
                                }
                                try {
                                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, totalPages).create()
                                    val outPage = outDoc.startPage(pageInfo)
                                    outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, pageW, pageH), null)
                                    outDoc.finishPage(outPage)
                                } finally {
                                    if (!bmp.isRecycled) bmp.recycle()
                                }
                            }
                        }
                    }
                }
                require(totalPages > 0) { "No valid PDF pages found to merge" }
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { outDoc.writeTo(it) }
                totalPages
            } finally {
                outDoc.close()
            }
        }
    }

    suspend fun extractOrReorderPdfPages(
        sourcePdf: File,
        orderedZeroBasedIndices: List<Int>,
        outputFile: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourcePdf.exists()) { "Source PDF not found" }
            require(orderedZeroBasedIndices.isNotEmpty()) { "Select at least one page" }
            val outDoc = PdfDocument()
            var written = 0
            try {
                ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        orderedZeroBasedIndices.forEach { pageIdx ->
                            if (pageIdx in 0 until renderer.pageCount) {
                                written++
                                val (pageW, pageH, bmp) = renderer.openPage(pageIdx).use { page ->
                                    val wPts = page.width.coerceAtLeast(300)
                                    val hPts = page.height.coerceAtLeast(300)
                                    val renderW = 1350
                                    val renderH = (renderW * (hPts.toFloat() / wPts)).roundToInt().coerceAtLeast(200)
                                    val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                                    bitmap.eraseColor(Color.WHITE)
                                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    Triple(wPts, hPts, bitmap)
                                }
                                try {
                                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, written).create()
                                    val outPage = outDoc.startPage(pageInfo)
                                    outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, pageW, pageH), null)
                                    outDoc.finishPage(outPage)
                                } finally {
                                    if (!bmp.isRecycled) bmp.recycle()
                                }
                            }
                        }
                    }
                }
                require(written > 0) { "No valid pages selected" }
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { outDoc.writeTo(it) }
                written
            } finally {
                outDoc.close()
            }
        }
    }

    suspend fun addWatermarkToPdf(
        sourcePdf: File,
        watermarkText: String,
        opacity: Float,
        angleDegrees: Float,
        colorArgb: Int,
        fontScale: Float,
        outputFile: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourcePdf.exists()) { "PDF not found" }
            val cleanText = watermarkText.trim()
            require(cleanText.isNotEmpty()) { "Enter watermark text" }

            val outDoc = PdfDocument()
            var count = 0
            try {
                ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        count = renderer.pageCount
                        for (i in 0 until count) {
                            val (pageW, pageH, bmp) = renderer.openPage(i).use { page ->
                                val wPts = page.width.coerceAtLeast(300)
                                val hPts = page.height.coerceAtLeast(300)
                                val renderW = 1350
                                val renderH = (renderW * (hPts.toFloat() / wPts)).roundToInt().coerceAtLeast(200)
                                val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(wPts, hPts, bitmap)
                            }
                            try {
                                val canvas = Canvas(bmp)
                                val alphaInt = (opacity.coerceIn(0.08f, 0.9f) * 255).roundToInt()
                                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    color = Color.argb(
                                        alphaInt,
                                        Color.red(colorArgb),
                                        Color.green(colorArgb),
                                        Color.blue(colorArgb)
                                    )
                                    textSize = max(28f, bmp.width * 0.085f * fontScale.coerceIn(0.5f, 1.8f))
                                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                                    textAlign = Paint.Align.CENTER
                                }
                                canvas.save()
                                canvas.rotate(angleDegrees, bmp.width / 2f, bmp.height / 2f)
                                val rowStep = paint.textSize * 3.1f
                                val colStep = max(paint.measureText(cleanText) * 1.45f, bmp.width * 0.65f)
                                var y = -bmp.height * 0.25f
                                while (y < bmp.height * 1.25f) {
                                    var x = -bmp.width * 0.2f
                                    while (x < bmp.width * 1.25f) {
                                        canvas.drawText(cleanText, x, y, paint)
                                        x += colStep
                                    }
                                    y += rowStep
                                }
                                canvas.restore()

                                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create()
                                val outPage = outDoc.startPage(pageInfo)
                                outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, pageW, pageH), null)
                                outDoc.finishPage(outPage)
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                    }
                }
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { outDoc.writeTo(it) }
                count
            } finally {
                outDoc.close()
            }
        }
    }

    suspend fun signPdfPage(
        sourcePdf: File,
        targetPageIndex: Int,
        signatureBitmap: Bitmap,
        normCenterX: Float,
        normCenterY: Float,
        normWidth: Float,
        outputFile: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourcePdf.exists()) { "PDF not found" }
            val outDoc = PdfDocument()
            var count = 0
            try {
                ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        count = renderer.pageCount
                        for (i in 0 until count) {
                            val (pageW, pageH, bmp) = renderer.openPage(i).use { page ->
                                val wPts = page.width.coerceAtLeast(300)
                                val hPts = page.height.coerceAtLeast(300)
                                val renderW = 1400
                                val renderH = (renderW * (hPts.toFloat() / wPts)).roundToInt().coerceAtLeast(200)
                                val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(wPts, hPts, bitmap)
                            }
                            try {
                                if (i == targetPageIndex) {
                                    val canvas = Canvas(bmp)
                                    val sigRatio = signatureBitmap.height.toFloat() / signatureBitmap.width.coerceAtLeast(1)
                                    val drawW = bmp.width * normWidth.coerceIn(0.14f, 0.72f)
                                    val drawH = drawW * sigRatio
                                    val cx = bmp.width * normCenterX.coerceIn(0.1f, 0.9f)
                                    val cy = bmp.height * normCenterY.coerceIn(0.1f, 0.9f)
                                    val dst = RectF(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
                                    canvas.drawBitmap(signatureBitmap, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
                                }

                                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create()
                                val outPage = outDoc.startPage(pageInfo)
                                outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, pageW, pageH), null)
                                outDoc.finishPage(outPage)
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                    }
                }
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { outDoc.writeTo(it) }
                count
            } finally {
                outDoc.close()
            }
        }
    }

    suspend fun lockPdfWithPassword(
        sourcePdf: File,
        userPassword: String,
        outputFile: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourcePdf.exists()) { "PDF not found" }
            require(userPassword.isNotBlank()) { "Enter a password" }
            ensurePdfBoxInitialized()
            PDDocument.load(sourcePdf).use { doc ->
                val pageCount = doc.numberOfPages
                val accessPermission = AccessPermission().apply {
                    setCanPrint(true)
                    setCanAssembleDocument(false)
                    setCanExtractContent(true)
                }
                val policy = StandardProtectionPolicy(userPassword, userPassword, accessPermission).apply {
                    encryptionKeyLength = 128
                    permissions = accessPermission
                }
                doc.protect(policy)
                outputFile.parentFile?.mkdirs()
                doc.save(outputFile)
                pageCount
            }
        }
    }

    suspend fun compressPdf(
        sourcePdf: File,
        level: PdfCompressionLevel,
        outputFile: File
    ): Result<PdfCompressionReport> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourcePdf.exists()) { "PDF not found" }
            ensurePdfBoxInitialized()
            val originalBytes = sourcePdf.length()
            val quality = (level.jpegQuality / 100f).coerceIn(0.25f, 0.92f)
            var pageCount = 0

            PDDocument().use { outDoc ->
                ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        pageCount = renderer.pageCount
                        for (i in 0 until pageCount) {
                            val (wPts, hPts, bmp) = renderer.openPage(i).use { page ->
                                val widthPt = page.width.toFloat().coerceAtLeast(200f)
                                val heightPt = page.height.toFloat().coerceAtLeast(200f)
                                val targetW = level.maxWidthPx.coerceIn(480, 1800)
                                val targetH = (targetW * (heightPt / widthPt)).roundToInt().coerceAtLeast(200)
                                val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(widthPt, heightPt, bitmap)
                            }
                            try {
                                val pdPage = PDPage(PDRectangle(wPts, hPts))
                                outDoc.addPage(pdPage)
                                val pdImg = JPEGFactory.createFromImage(outDoc, bmp, quality)
                                PDPageContentStream(outDoc, pdPage).use { stream ->
                                    stream.drawImage(pdImg, 0f, 0f, wPts, hPts)
                                }
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        }
                    }
                }
                outputFile.parentFile?.mkdirs()
                outDoc.save(outputFile)
            }
            PdfCompressionReport(
                outputFile = outputFile,
                pageCount = pageCount,
                originalBytes = originalBytes,
                compressedBytes = outputFile.length()
            )
        }
    }

    fun shareImageFiles(files: List<File>, subject: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(
            files.filter { it.exists() }.map { file ->
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
        )
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_SUBJECT, subject)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(
            Intent.createChooser(intent, "Share Images").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    private fun saveJpegToGallery(sourceFile: File, displayBase: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${displayBase}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ScanPro")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }
}
