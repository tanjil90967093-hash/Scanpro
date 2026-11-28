package com.example.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import com.example.domain.model.PdfPageSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

class PdfService(private val context: Context) {

    suspend fun exportBitmapsToPdf(
        bitmaps: List<Bitmap>,
        outputFile: File,
        pageSize: PdfPageSize
    ): File = withContext(Dispatchers.IO) {
        require(bitmaps.isNotEmpty()) { "At least one page is required to export PDF" }
        val document = PdfDocument()
        try {
            bitmaps.forEachIndexed { index, bitmap ->
                val (pageW, pageH) = resolvePageDimensions(bitmap, pageSize)
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val margin = if (pageSize == PdfPageSize.AUTO) 0 else 18
                val availW = (pageW - margin * 2).coerceAtLeast(1)
                val availH = (pageH - margin * 2).coerceAtLeast(1)
                val scale = min(availW.toFloat() / bitmap.width, availH.toFloat() / bitmap.height)
                val drawW = (bitmap.width * scale).roundToInt()
                val drawH = (bitmap.height * scale).roundToInt()
                val left = (pageW - drawW) / 2
                val top = (pageH - drawH) / 2
                val dstRect = Rect(left, top, left + drawW, top + drawH)

                canvas.drawBitmap(bitmap, null, dstRect, null)
                document.finishPage(page)
            }
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { out ->
                document.writeTo(out)
            }
            outputFile
        } finally {
            document.close()
        }
    }

    suspend fun getPdfPageCount(pdfFile: File): Int = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) return@withContext 0
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            }
        }.getOrDefault(0)
    }

    suspend fun renderPdfPageBitmap(
        pdfFile: File,
        pageIndex: Int,
        maxWidth: Int = 1400
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) return@withContext null
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withContext null
                    renderer.openPage(pageIndex).use { page ->
                        val ratio = page.height.toFloat() / page.width.coerceAtLeast(1)
                        val targetW = maxWidth.coerceAtLeast(200)
                        val targetH = (targetW * ratio).roundToInt().coerceAtLeast(200)
                        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        }.getOrNull()
    }

    fun sharePdf(pdfFile: File, title: String) {
        if (!pdfFile.exists()) return
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Share PDF").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun shareOcrTextFile(title: String, text: String) {
        val exportsDir = File(context.cacheDir, "exports").apply { if (!exists()) mkdirs() }
        val safeName = title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifBlank { "scanpro_ocr" }
        val txtFile = File(exportsDir, "${safeName}_ocr.txt")
        txtFile.writeText(text)
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            txtFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "$title - Extracted Text")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Export Text").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun resolvePageDimensions(bitmap: Bitmap, pageSize: PdfPageSize): Pair<Int, Int> {
        return when (pageSize) {
            PdfPageSize.AUTO -> {
                val baseW = 792
                val h = (baseW * (bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1))).roundToInt()
                    .coerceIn(300, 1600)
                baseW to h
            }
            PdfPageSize.A4, PdfPageSize.LETTER -> {
                val w = pageSize.widthPoints ?: 595
                val h = pageSize.heightPoints ?: 842
                if (bitmap.width > bitmap.height) h to w else w to h
            }
        }
    }
}
