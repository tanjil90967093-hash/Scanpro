package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.model.DocumentFolder
import com.example.domain.model.OcrScript
import com.example.domain.model.ScanMode
import com.example.domain.model.ScannedDocument

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toDomain() = DocumentFolder(id = id, name = name, createdAt = createdAt)
}

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val pdfPath: String,
    val thumbnailPath: String?,
    val pageCount: Int,
    val fileSizeBytes: Long,
    val folderId: Long? = null,
    val scanMode: String = ScanMode.DOCUMENT.name,
    val isFavorite: Boolean = false,
    val ocrText: String = "",
    val ocrScript: String = OcrScript.LATIN.name,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toDomain(): ScannedDocument {
        val mode = runCatching { ScanMode.valueOf(scanMode) }.getOrDefault(ScanMode.DOCUMENT)
        val script = runCatching { OcrScript.valueOf(ocrScript) }.getOrDefault(OcrScript.LATIN)
        return ScannedDocument(
            id = id,
            title = title,
            pdfPath = pdfPath,
            thumbnailPath = thumbnailPath,
            pageCount = pageCount,
            fileSizeBytes = fileSizeBytes,
            folderId = folderId,
            scanMode = mode,
            isFavorite = isFavorite,
            ocrText = ocrText,
            ocrScript = script,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }
}

fun ScannedDocument.toEntity(): DocumentEntity = DocumentEntity(
    id = id,
    title = title,
    pdfPath = pdfPath,
    thumbnailPath = thumbnailPath,
    pageCount = pageCount,
    fileSizeBytes = fileSizeBytes,
    folderId = folderId,
    scanMode = scanMode.name,
    isFavorite = isFavorite,
    ocrText = ocrText,
    ocrScript = ocrScript.name,
    createdAt = createdAt,
    updatedAt = updatedAt
)
