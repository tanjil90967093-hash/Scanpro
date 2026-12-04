package com.example.service.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.domain.model.OcrScript
import com.example.service.OcrService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt

data class SmartTextExtractionResult(
    val text: String,
    val secondaryText: String = "",
    val detectedLanguage: String = "",
    val engineLabel: String,
    val isAiPowered: Boolean
)

enum class OfficeExportFormat(val extension: String, val mimeType: String, val label: String) {
    WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word (.docx)"),
    EXCEL("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Excel (.xlsx)"),
    PPT("pptx", "application/vnd.presentationml.presentation", "PowerPoint (.pptx)")
}

data class StructuredOfficeContent(
    val title: String,
    val paragraphs: List<String>,
    val tableRows: List<List<String>>,
    val slides: List<Pair<String, List<String>>>,
    val engineLabel: String
)

class GeminiToolkitService(
    private val ocrService: OcrService
) {
    companion object {
        private const val TAG = "GeminiToolkitService"
        private const val MODEL_NAME = "gemini-2.5-flash"
        private const val API_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 35_000
        private const val OVERALL_TIMEOUT_MS = 40_000L

        fun hasConfiguredApiKey(): Boolean =
            GeminiDocumentCornerDetector.resolveApiKey().isNotBlank()

        /**
         * Pure helper for offline math formula formatting when Gemini API key is absent or offline.
         */
        fun formatOfflineFormulaText(rawText: String): String {
            if (rawText.isBlank()) return ""
            return rawText.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n") { line ->
                    line.replace(" * ", " × ")
                        .replace(" / ", " ÷ ")
                        .replace("<=", "≤")
                        .replace(">=", "≥")
                        .replace("!=", "≠")
                        .replace("->", "→")
                        .replace("pi", "π")
                        .replace("theta", "θ")
                        .replace("alpha", "α")
                        .replace("beta", "β")
                        .replace("delta", "Δ")
                }
        }

        /**
         * Pure parser converting structured or plain text into clean table rows for Excel exports.
         */
        fun parseRowsForSpreadsheet(rawText: String): List<List<String>> {
            val lines = rawText.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("--- Page") }
            if (lines.isEmpty()) return listOf(listOf("No readable content extracted"))

            return lines.map { line ->
                when {
                    line.contains("\t") -> line.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
                    line.contains("|") -> line.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                    line.contains(",") && line.count { it == ',' } >= 2 ->
                        line.split(',').map { it.trim() }
                    line.contains("  ") -> line.split(Regex("\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
                    else -> listOf(line)
                }.ifEmpty { listOf(line) }
            }
        }

        /**
         * Pure parser converting extracted text into presentation slides (heading + bullets).
         */
        fun parseSlidesFromText(title: String, rawText: String): List<Pair<String, List<String>>> {
            val cleanedLines = rawText.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("--- Page") }
            if (cleanedLines.isEmpty()) {
                return listOf(title to listOf("Scanned document summary", "No readable text found"))
            }
            val chunked = cleanedLines.chunked(5)
            return chunked.mapIndexed { idx, group ->
                val slideTitle = if (chunked.size == 1) title else "$title (Slide ${idx + 1})"
                val bullets = group.map { it.removePrefix("•").removePrefix("-").trim() }
                slideTitle to bullets
            }
        }
    }

    suspend fun extractFormula(
        bitmap: Bitmap,
        script: OcrScript = OcrScript.LATIN
    ): Result<SmartTextExtractionResult> = withContext(Dispatchers.IO) {
        if (hasConfiguredApiKey()) {
            val aiAttempt = callGeminiVision(
                bitmap = bitmap,
                systemInstruction = "You are a mathematical OCR engine. Extract all equations, formulas, expressions, and step labels accurately. Format mathematical equations cleanly using LaTeX blocks ($...$ or $$...$$) plus a clear readable plain-text equivalent underneath if helpful. Return ONLY the extracted equations and brief labels.",
                userPrompt = "Extract and cleanly format all math, science, or algebraic formulas in this image."
            )
            if (aiAttempt != null && aiAttempt.isNotBlank()) {
                return@withContext Result.success(
                    SmartTextExtractionResult(
                        text = aiAttempt.trim(),
                        engineLabel = "Gemini AI Formula Recognition",
                        isAiPowered = true
                    )
                )
            }
        }

        ocrService.extractTextFromBitmap(bitmap, script).map { raw ->
            val formatted = formatOfflineFormulaText(raw)
            SmartTextExtractionResult(
                text = formatted,
                engineLabel = "On-Device ML Kit Formula Parser",
                isAiPowered = false
            )
        }
    }

    suspend fun translatePhotoText(
        bitmap: Bitmap,
        targetLanguage: String,
        script: OcrScript = OcrScript.LATIN
    ): Result<SmartTextExtractionResult> = withContext(Dispatchers.IO) {
        if (hasConfiguredApiKey()) {
            val aiJson = callGeminiVision(
                bitmap = bitmap,
                systemInstruction = "You are an accurate document OCR and translator. Read ALL visible text from the image and translate it naturally into $targetLanguage while preserving paragraph structure. Reply strictly in JSON: {\"detected_language\": \"...\", \"original_text\": \"...\", \"translated_text\": \"...\"}.",
                userPrompt = "Recognize all text in this photo and translate it into $targetLanguage.",
                requireJson = true
            )
            if (!aiJson.isNullOrBlank()) {
                val parsed = parseTranslationJson(aiJson)
                if (parsed != null && parsed.text.isNotBlank()) {
                    return@withContext Result.success(parsed)
                }
            }
        }

        ocrService.extractTextFromBitmap(bitmap, script).map { extracted ->
            val note = if (!hasConfiguredApiKey()) {
                "Source text extracted offline (set GEMINI_API_KEY in AI Studio Secrets for full AI translation to $targetLanguage):\n\n$extracted"
            } else {
                "Could not reach translation service. Offline extracted text:\n\n$extracted"
            }
            SmartTextExtractionResult(
                text = if (extracted.isBlank()) "" else note,
                secondaryText = extracted,
                detectedLanguage = "Offline OCR",
                engineLabel = "On-Device ML Kit OCR Fallback",
                isAiPowered = false
            )
        }
    }

    suspend fun buildStructuredOfficeContent(
        title: String,
        sampleBitmap: Bitmap?,
        fallbackText: String,
        format: OfficeExportFormat
    ): StructuredOfficeContent = withContext(Dispatchers.IO) {
        if (sampleBitmap != null && hasConfiguredApiKey()) {
            val prompt = when (format) {
                OfficeExportFormat.WORD ->
                    "Extract clean document structure from this page for a Word (.docx) document. Return JSON: {\"title\": \"...\", \"paragraphs\": [\"...\"]}."
                OfficeExportFormat.EXCEL ->
                    "Extract tabular data or structured line items from this document for an Excel (.xlsx) spreadsheet. Return JSON: {\"title\": \"...\", \"rows\": [[\"Col1\", \"Col2\"], [\"Val1\", \"Val2\"]]}."
                OfficeExportFormat.PPT ->
                    "Summarize this document into clear PowerPoint slides with headings and concise bullet points. Return JSON: {\"title\": \"...\", \"slides\": [{\"heading\": \"...\", \"bullets\": [\"...\"]}]}."
            }
            val responseJson = callGeminiVision(
                bitmap = sampleBitmap,
                systemInstruction = "You convert document images into structured JSON for Office export. Always return valid JSON only.",
                userPrompt = prompt,
                requireJson = true
            )
            if (!responseJson.isNullOrBlank()) {
                val parsed = parseStructuredOfficeJson(title, responseJson, fallbackText, format)
                if (parsed != null) return@withContext parsed
            }
        }

        val cleanParagraphs = fallbackText.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("Document converted by ScanPro.") }
        val tableRows = parseRowsForSpreadsheet(fallbackText)
        val slides = parseSlidesFromText(title, fallbackText)
        StructuredOfficeContent(
            title = title,
            paragraphs = cleanParagraphs,
            tableRows = tableRows,
            slides = slides,
            engineLabel = "On-Device ML Kit OCR"
        )
    }

    private fun parseTranslationJson(rawJson: String): SmartTextExtractionResult? {
        return runCatching {
            val cleaned = cleanJsonFence(rawJson)
            val obj = Json.parseToJsonElement(cleaned).jsonObject
            val translated = obj["translated_text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val original = obj["original_text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val lang = obj["detected_language"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            SmartTextExtractionResult(
                text = translated,
                secondaryText = original,
                detectedLanguage = lang,
                engineLabel = "Gemini AI Translator",
                isAiPowered = true
            )
        }.getOrNull()
    }

    private fun parseStructuredOfficeJson(
        fallbackTitle: String,
        rawJson: String,
        fallbackText: String,
        format: OfficeExportFormat
    ): StructuredOfficeContent? {
        return runCatching {
            val obj = Json.parseToJsonElement(cleanJsonFence(rawJson)).jsonObject
            val resolvedTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val paragraphs = obj["paragraphs"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                ?.filter { it.isNotEmpty() }
                ?.ifEmpty { null }
                ?: fallbackText.lines().map { it.trim() }.filter { it.isNotEmpty() }

            val rows = obj["rows"]?.jsonArray?.map { rowEl ->
                rowEl.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
            }?.filter { it.isNotEmpty() }?.ifEmpty { null }
                ?: parseRowsForSpreadsheet(fallbackText)

            val slides = obj["slides"]?.jsonArray?.mapNotNull { slideEl ->
                val slideObj = slideEl.jsonObject
                val heading = slideObj["heading"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { resolvedTitle }
                val bullets = slideObj["bullets"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                heading to bullets
            }?.ifEmpty { null } ?: parseSlidesFromText(resolvedTitle, fallbackText)

            when (format) {
                OfficeExportFormat.WORD -> if (paragraphs.isEmpty()) return null
                OfficeExportFormat.EXCEL -> if (rows.isEmpty()) return null
                OfficeExportFormat.PPT -> if (slides.isEmpty()) return null
            }

            StructuredOfficeContent(
                title = resolvedTitle,
                paragraphs = paragraphs,
                tableRows = rows,
                slides = slides,
                engineLabel = "Gemini AI Structured Export"
            )
        }.getOrNull()
    }

    private fun cleanJsonFence(raw: String): String =
        raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

    private suspend fun callGeminiVision(
        bitmap: Bitmap,
        systemInstruction: String,
        userPrompt: String,
        requireJson: Boolean = false
    ): String? {
        val apiKey = GeminiDocumentCornerDetector.resolveApiKey()
        if (apiKey.isBlank() || bitmap.isRecycled) return null

        val prepared = prepareScaledBitmap(bitmap, 1280) ?: return null
        val shouldRecycle = prepared !== bitmap
        return try {
            val out = ByteArrayOutputStream()
            prepared.compress(Bitmap.CompressFormat.JPEG, 85, out)
            val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)

            val payload = buildJsonObject {
                put("system_instruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemInstruction) })
                    })
                })
                put("contents", buildJsonArray {
                    add(buildJsonObject {
                        put("parts", buildJsonArray {
                            add(buildJsonObject {
                                put("inline_data", buildJsonObject {
                                    put("mime_type", "image/jpeg")
                                    put("data", base64)
                                })
                            })
                            add(buildJsonObject { put("text", userPrompt) })
                        })
                    })
                })
                put("generationConfig", buildJsonObject {
                    put("temperature", 0.1)
                    if (requireJson) {
                        put("responseMimeType", "application/json")
                    }
                })
            }.toString()

            val responseBody = withTimeout(OVERALL_TIMEOUT_MS) {
                executePost(apiKey, payload)
            }
            val root = Json.parseToJsonElement(responseBody).jsonObject
            root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Gemini toolkit call timed out", e)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini toolkit fallback triggered: ${e.message}")
            null
        } finally {
            if (shouldRecycle && !prepared.isRecycled) prepared.recycle()
        }
    }

    private fun executePost(apiKey: String, jsonBody: String): String {
        val conn = (URL(API_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            conn.outputStream.use { out ->
                out.write(jsonBody.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException("HTTP $status")
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    private fun prepareScaledBitmap(source: Bitmap, maxDim: Int): Bitmap? {
        val longest = max(source.width, source.height)
        if (longest <= maxDim) return source
        val ratio = maxDim.toFloat() / longest.toFloat()
        val w = (source.width * ratio).roundToInt().coerceAtLeast(64)
        val h = (source.height * ratio).roundToInt().coerceAtLeast(64)
        return runCatching { Bitmap.createScaledBitmap(source, w, h, true) }.getOrNull()
    }
}
