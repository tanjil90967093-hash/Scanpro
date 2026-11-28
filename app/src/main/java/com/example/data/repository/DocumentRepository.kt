package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.DocumentDao
import com.example.data.local.FolderDao
import com.example.data.local.FolderEntity
import com.example.data.local.toEntity
import com.example.domain.model.DocumentFolder
import com.example.domain.model.OcrScript
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument
import com.example.service.PdfService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class DocumentRepository(
    private val context: Context,
    private val documentDao: DocumentDao,
    private val folderDao: FolderDao,
    private val pdfService: PdfService
) {
    private val documentsDir: File
        get() = File(context.filesDir, "documents").apply { if (!exists()) mkdirs() }

    private val thumbnailsDir: File
        get() = File(context.filesDir, "thumbnails").apply { if (!exists()) mkdirs() }

    val draftDir: File
        get() = File(context.cacheDir, "scan_drafts").apply { if (!exists()) mkdirs() }

    fun observeDocuments(): Flow<List<ScannedDocument>> =
        documentDao.observeAllDocuments().map { list -> list.map { it.toDomain() } }

    fun observeDocumentById(id: Long): Flow<ScannedDocument?> =
        documentDao.observeDocumentById(id).map { it?.toDomain() }

    fun observeFolders(): Flow<List<DocumentFolder>> =
        folderDao.observeAllFolders().map { list -> list.map { it.toDomain() } }

    suspend fun createFolder(name: String): Long {
        val cleaned = name.trim().take(48)
        if (cleaned.isEmpty()) return -1L
        return folderDao.insertFolder(FolderEntity(name = cleaned))
    }

    suspend fun deleteFolder(folderId: Long) {
        documentDao.clearFolderFromDocuments(folderId)
        folderDao.deleteFolderById(folderId)
    }

    suspend fun saveExportedDocument(
        title: String,
        pdfFile: File,
        firstPageBitmap: Bitmap?,
        pageCount: Int,
        folderId: Long?,
        scanMode: ScanMode,
        ocrText: String,
        ocrScript: OcrScript
    ): ScannedDocument = withContext(Dispatchers.IO) {
        val safeTitle = sanitizeTitle(title)
        val thumbFile = if (firstPageBitmap != null) {
            File(thumbnailsDir, "thumb_${UUID.randomUUID()}.jpg").also { file ->
                saveThumbnail(firstPageBitmap, file)
            }
        } else null

        val document = ScannedDocument(
            title = safeTitle,
            pdfPath = pdfFile.absolutePath,
            thumbnailPath = thumbFile?.absolutePath,
            pageCount = pageCount,
            fileSizeBytes = pdfFile.length(),
            folderId = folderId,
            scanMode = scanMode,
            ocrText = ocrText,
            ocrScript = ocrScript
        )
        val insertedId = documentDao.insertDocument(document.toEntity())
        document.copy(id = insertedId)
    }

    suspend fun importExternalPdf(uri: Uri): Result<ScannedDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = resolveDisplayName(uri)
                ?.removeSuffix(".pdf")
                ?.removeSuffix(".PDF")
                ?.takeIf { it.isNotBlank() }
                ?: "Imported PDF"
            val targetFile = File(documentsDir, "doc_${UUID.randomUUID()}.pdf")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open selected PDF file")

            val pageCount = pdfService.getPdfPageCount(targetFile).coerceAtLeast(1)
            val previewBitmap = pdfService.renderPdfPageBitmap(targetFile, pageIndex = 0, maxWidth = 480)
            val thumbFile = previewBitmap?.let { bmp ->
                File(thumbnailsDir, "thumb_${UUID.randomUUID()}.jpg").also {
                    saveThumbnail(bmp, it)
                    bmp.recycle()
                }
            }

            val doc = ScannedDocument(
                title = sanitizeTitle(displayName),
                pdfPath = targetFile.absolutePath,
                thumbnailPath = thumbFile?.absolutePath,
                pageCount = pageCount,
                fileSizeBytes = targetFile.length(),
                scanMode = ScanMode.DOCUMENT
            )
            val id = documentDao.insertDocument(doc.toEntity())
            doc.copy(id = id)
        }
    }

    fun allocateNewPdfFile(prefix: String = "scanpro"): File {
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifBlank { "scanpro" }
        return File(documentsDir, "${safePrefix}_${System.currentTimeMillis()}.pdf")
    }

    suspend fun renameDocument(id: Long, newTitle: String) {
        val cleaned = sanitizeTitle(newTitle)
        if (cleaned.isNotBlank()) {
            documentDao.renameDocument(id, cleaned)
        }
    }

    suspend fun toggleFavorite(id: Long, isFavorite: Boolean) {
        documentDao.updateFavorite(id, isFavorite)
    }

    suspend fun moveToFolder(id: Long, folderId: Long?) {
        documentDao.moveToFolder(id, folderId)
    }

    suspend fun updateOcrText(id: Long, text: String, script: OcrScript) {
        documentDao.updateOcrText(id, text, script.name)
    }

    suspend fun deleteDocument(id: Long) = withContext(Dispatchers.IO) {
        val existing = documentDao.getDocumentById(id)
        if (existing != null) {
            runCatching { File(existing.pdfPath).delete() }
            existing.thumbnailPath?.let { path -> runCatching { File(path).delete() } }
        }
        documentDao.deleteDocumentById(id)
    }

    suspend fun calculateStorageBytes(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val docsBytes = (documentsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }) +
            (thumbnailsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() })
        val cacheBytes = draftDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } +
            File(context.cacheDir, "exports").walkTopDown().filter { it.isFile }.sumOf { it.length() }
        docsBytes to cacheBytes
    }

    suspend fun clearTempCache(): Long = withContext(Dispatchers.IO) {
        var cleared = 0L
        listOf(draftDir, File(context.cacheDir, "exports")).forEach { dir ->
            if (dir.exists()) {
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    cleared += file.length()
                    file.delete()
                }
            }
        }
        cleared
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
    }

    private fun saveThumbnail(source: Bitmap, outFile: File) {
        val maxDim = 420
        val scale = minOf(maxDim.toFloat() / source.width, maxDim.toFloat() / source.height, 1f)
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val thumb = if (scale < 1f) Bitmap.createScaledBitmap(source, w, h, true) else source
        FileOutputStream(outFile).use { out ->
            thumb.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        if (thumb !== source) thumb.recycle()
    }

    private fun sanitizeTitle(raw: String): String {
        return raw.trim()
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .take(80)
            .ifBlank { "Scanned Document" }
    }
}
