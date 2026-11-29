package com.example.service.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanMode
import com.example.service.scanner.QuadGeometry
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Uses Firebase AI Logic (Gemini vision with strict structured JSON output) to detect the
 * 4 outer corner coordinates of a document/page on a 0..1000 normalized scale, ignoring
 * desks, bedsheets, hands, and background clutter.
 *
 * Authentication flows via Firebase App Check (no client-side GEMINI_API_KEY needed).
 */
class GeminiDocumentCornerDetector {

    companion object {
        private const val TAG = "GeminiCornerDetector"
        private const val MODEL_NAME = "gemini-3.8-flash"
        private const val AI_INPUT_MAX_DIM = 1024
        private const val TIMEOUT_MS = 30_000L

        private const val SYSTEM_INSTRUCTION =
            "You are a precision document boundary detector. " +
                "Given a photo of a physical document, notebook, receipt, passport, or ID card, " +
                "identify the EXACT 4 outermost corners of the foreground paper/card boundary. " +
                "Ignore desks, bedsheets, tables, keyboards, hands, fingers holding edges, shadows, " +
                "and inner text boxes or printed graphics. " +
                "Return ONLY JSON matching the schema with [x, y] integer coordinates on a 0 to 1000 normalized scale " +
                "where (0, 0) is the top-left corner of the image and (1000, 1000) is the bottom-right corner."

        /**
         * Parses raw JSON matching:
         * {"top_left": [x, y], "top_right": [x, y], "bottom_right": [x, y], "bottom_left": [x, y]}
         * where coordinates are in 0..1000 normalized scale, converting and validating into [QuadPoints].
         */
        fun parseCornersJson(jsonString: String): QuadPoints? {
            return runCatching {
                val clean = jsonString
                    .trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
                val obj = Json.parseToJsonElement(clean).jsonObject
                val tl = parsePointPair(obj["top_left"]?.jsonArray) ?: return null
                val tr = parsePointPair(obj["top_right"]?.jsonArray) ?: return null
                val br = parsePointPair(obj["bottom_right"]?.jsonArray) ?: return null
                val bl = parsePointPair(obj["bottom_left"]?.jsonArray) ?: return null

                val ordered = QuadGeometry.orderCorners(listOf(tl, tr, br, bl)) ?: return null
                if (!QuadGeometry.validateDocumentQuad(
                        quad = ordered,
                        minAreaFraction = 0.04f,
                        maxAreaFraction = 0.99f
                    )
                ) {
                    return null
                }
                ordered
            }.getOrNull()
        }

        private fun parsePointPair(array: JsonArray?): NormalizedPoint? {
            if (array == null || array.size < 2) return null
            val rawX = array[0].jsonPrimitive.doubleOrNull ?: return null
            val rawY = array[1].jsonPrimitive.doubleOrNull ?: return null
            if (rawX.isNaN() || rawY.isNaN()) return null
            return NormalizedPoint(
                x = (rawX.toFloat().coerceIn(0f, 1000f)) / 1000f,
                y = (rawY.toFloat().coerceIn(0f, 1000f)) / 1000f
            )
        }
    }

    private val cornerSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "top_left" to Schema.array(
                    items = Schema.integer(description = "Coordinate integer from 0 to 1000"),
                    description = "Top-left outer corner [x, y] on 0..1000 scale"
                ),
                "top_right" to Schema.array(
                    items = Schema.integer(description = "Coordinate integer from 0 to 1000"),
                    description = "Top-right outer corner [x, y] on 0..1000 scale"
                ),
                "bottom_right" to Schema.array(
                    items = Schema.integer(description = "Coordinate integer from 0 to 1000"),
                    description = "Bottom-right outer corner [x, y] on 0..1000 scale"
                ),
                "bottom_left" to Schema.array(
                    items = Schema.integer(description = "Coordinate integer from 0 to 1000"),
                    description = "Bottom-left outer corner [x, y] on 0..1000 scale"
                )
            )
        )
    }

    private val model by lazy {
        val config = generationConfig {
            responseMimeType = "application/json"
            responseSchema = cornerSchema
            temperature = 0.0f
        }
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = config,
            systemInstruction = content { text(SYSTEM_INSTRUCTION) }
        )
    }

    /**
     * Detects the 4 document corners via Gemini vision. Returns null safely on offline mode,
     * timeout, API error, or invalid coordinates so the caller can apply a clean fallback.
     */
    suspend fun detectCorners(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): QuadPoints? = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@withContext null

        val prepared = prepareScaledSoftwareBitmap(bitmap, AI_INPUT_MAX_DIM) ?: return@withContext null
        val shouldRecycle = prepared !== bitmap

        try {
            val modeHint = when (scanMode) {
                ScanMode.DOCUMENT -> "a document page or notebook sheet"
                ScanMode.ID_CARD -> "an ID card or rectangular card"
                ScanMode.PASSPORT -> "a passport booklet or bio page"
                ScanMode.RECEIPT -> "a paper receipt"
            }

            val response = withTimeout(TIMEOUT_MS) {
                model.generateContent(
                    content {
                        image(prepared)
                        text(
                            "Detect the 4 outermost corners of $modeHint in this photo. " +
                                "Return [x, y] coordinates on a 0 to 1000 scale."
                        )
                    }
                )
            }

            val jsonText = response.text
            if (jsonText.isNullOrBlank()) {
                Log.w(TAG, "Gemini returned empty response text for corner detection")
                return@withContext null
            }

            parseCornersJson(jsonText).also { parsed ->
                if (parsed == null) {
                    Log.w(TAG, "Gemini JSON failed quad validation: $jsonText")
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini corner detection timed out after ${TIMEOUT_MS}ms", e)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini corner detection failed safely, using fallback", e)
            null
        } finally {
            if (shouldRecycle && !prepared.isRecycled) {
                prepared.recycle()
            }
        }
    }

    private fun prepareScaledSoftwareBitmap(source: Bitmap, maxDim: Int): Bitmap? {
        return try {
            val longest = max(source.width, source.height)
            val swSource = if (source.config == Bitmap.Config.ARGB_8888) {
                source
            } else {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            if (longest <= maxDim) return swSource

            val ratio = maxDim.toFloat() / longest.toFloat()
            val targetW = (swSource.width * ratio).roundToInt().coerceAtLeast(64)
            val targetH = (swSource.height * ratio).roundToInt().coerceAtLeast(64)
            val scaled = Bitmap.createScaledBitmap(swSource, targetW, targetH, true)
            if (swSource !== source && scaled !== swSource && !swSource.isRecycled) {
                swSource.recycle()
            }
            scaled
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM preparing bitmap for Gemini corner detection", oom)
            null
        }
    }
}
