package com.example.service

import android.graphics.Bitmap
import com.example.domain.model.OcrScript
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OcrService(private val pdfService: PdfService) {

    suspend fun extractTextFromBitmap(
        bitmap: Bitmap,
        script: OcrScript = OcrScript.LATIN
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val recognizer = createRecognizer(script)
            try {
                val image = InputImage.fromBitmap(bitmap, 0)
                awaitRecognition(recognizer, image)
            } finally {
                recognizer.close()
            }
        }
    }

    suspend fun extractTextFromBitmaps(
        bitmaps: List<Bitmap>,
        script: OcrScript = OcrScript.LATIN
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            if (bitmaps.isEmpty()) return@runCatching ""
            val recognizer = createRecognizer(script)
            try {
                val builder = StringBuilder()
                bitmaps.forEachIndexed { index, bitmap ->
                    val text = awaitRecognition(recognizer, InputImage.fromBitmap(bitmap, 0)).trim()
                    if (text.isNotEmpty()) {
                        if (bitmaps.size > 1) {
                            if (builder.isNotEmpty()) builder.append("\n\n")
                            builder.append("--- Page ${index + 1} ---\n").append(text)
                        } else {
                            builder.append(text)
                        }
                    }
                }
                builder.toString().trim()
            } finally {
                recognizer.close()
            }
        }
    }

    suspend fun extractTextFromPdf(
        pdfFile: File,
        script: OcrScript = OcrScript.LATIN
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val pageCount = pdfService.getPdfPageCount(pdfFile)
            if (pageCount <= 0) return@runCatching ""
            val recognizer = createRecognizer(script)
            try {
                val builder = StringBuilder()
                for (i in 0 until pageCount) {
                    val bitmap = pdfService.renderPdfPageBitmap(pdfFile, i, maxWidth = 1400) ?: continue
                    try {
                        val pageText = awaitRecognition(recognizer, InputImage.fromBitmap(bitmap, 0)).trim()
                        if (pageText.isNotEmpty()) {
                            if (pageCount > 1) {
                                if (builder.isNotEmpty()) builder.append("\n\n")
                                builder.append("--- Page ${i + 1} ---\n").append(pageText)
                            } else {
                                builder.append(pageText)
                            }
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                builder.toString().trim()
            } finally {
                recognizer.close()
            }
        }
    }

    private fun createRecognizer(script: OcrScript): TextRecognizer {
        return when (script) {
            OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            OcrScript.DEVANAGARI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        }
    }

    private suspend fun awaitRecognition(
        recognizer: TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result.text ?: "")
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }
}
