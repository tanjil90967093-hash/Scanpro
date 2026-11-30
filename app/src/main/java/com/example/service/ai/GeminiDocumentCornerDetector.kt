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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface GeminiCornerResult {
    data class Success(val corners: QuadPoints, val rawJson: String) : GeminiCornerResult
    data class FallbackRequired(val reason: String) : GeminiCornerResult
}

/**
 * Uses Firebase AI Logic (Gemini vision with strict structured JSON output) to detect the
 * 4 outer corner coordinates of a document/page on a 0..1000 normalized scale, ignoring
 * desks, bedsheets, hands, and background clutter.
 *
 * Authentication flows via Firebase App Check (`configureAppCheck` in `MainActivity.onCreate`),
 * so no client-side `GEMINI_API_KEY` or `local.properties` entry is required.
 */
class GeminiDocumentCornerDetector {

    companion object {
        private const val TAG = "GeminiCornerDetector"
        private const val MODEL_NAME = "gemini-3.8-flash"
        private const val AI_INPUT_MAX_DIM = 1024
        private const val TIMEOUT_MS = 45_000L

        private const val SYSTEM_INSTRUCTION =
            "You are a precision document boundary detector. " +
                "Given an upright photo of a physical document, notebook, receipt, passport, or ID card, " +
                "identify the EXACT 4 outermost corners of the foreground paper or card boundary so a perspective warp " +
                "can straighten the entire page cleanly into a flat rectangle. " +
                "Ignore desks, bedsheets, tables, keyboards, hands, fingers holding edges, shadows, " +
                "and inner text boxes or printed graphics. " +
                "Return ONLY valid JSON matching the schema with integer coordinates x (0=left to 1000=right) " +
                "and y (0=top to 1000=bottom)."

        /**
         * Parses Gemini JSON supporting both `{"top_left": {"x": 120, "y": 90}, ...}` and
         * `{"top_left": [120, 90], ...}` on a 0..1000 scale, maps through image pixel dimensions
         * ([imageWidth] x [imageHeight]), orders consistently as [topLeft, topRight, bottomRight, bottomLeft],
         * and validates that the 4 corners form a valid non-degenerate quadrilateral.
         */
        fun parseCornersJson(
            jsonString: String,
            imageWidth: Int = 1000,
            imageHeight: Int = 1000
        ): QuadPoints? {
            return runCatching {
                val obj = Json.parseToJsonElement(jsonString.trim()).jsonObject
                val tl = parseCornerElement(obj["top_left"]) ?: return null
                val tr = parseCornerElement(obj["top_right"]) ?: return null
                val br = parseCornerElement(obj["bottom_right"]) ?: return null
                val bl = parseCornerElement(obj["bottom_left"]) ?: return null

                val rawQuad = QuadPoints(topLeft = tl, topRight = tr, bottomRight = br, bottomLeft = bl)
                val ordered = if (QuadGeometry.validateDocumentQuad(rawQuad, 0.04f, 0.99f)) {
                    QuadGeometry.ensureClockwiseOrOrderInPixels(rawQuad, imageWidth, imageHeight)
                } else {
                    QuadGeometry.orderCornersInPixelSpace(
                        points = listOf(tl, tr, br, bl),
                        imageWidth = imageWidth,
                        imageHeight = imageHeight
                    ) ?: return null
                }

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

        private fun parseCornerElement(element: JsonElement?): NormalizedPoint? {
            return when (element) {
                is JsonObject -> {
                    val rawX = element["x"]?.jsonPrimitive?.doubleOrNull ?: return null
                    val rawY = element["y"]?.jsonPrimitive?.doubleOrNull ?: return null
                    if (rawX.isNaN() || rawY.isNaN()) return null
                    NormalizedPoint(
                        x = (rawX.toFloat().coerceIn(0f, 1000f)) / 1000f,
                        y = (rawY.toFloat().coerceIn(0f, 1000f)) / 1000f
                    )
                }
                is JsonArray -> {
                    if (element.size < 2) return null
                    val rawX = element[0].jsonPrimitive.doubleOrNull ?: return null
                    val rawY = element[1].jsonPrimitive.doubleOrNull ?: return null
                    if (rawX.isNaN() || rawY.isNaN()) return null
                    NormalizedPoint(
                        x = (rawX.toFloat().coerceIn(0f, 1000f)) / 1000f,
                        y = (rawY.toFloat().coerceIn(0f, 1000f)) / 1000f
                    )
                }
                else -> null
            }
        }
    }

    private fun pointSchema(cornerLabel: String): Schema = Schema.obj(
        properties = mapOf(
            "x" to Schema.integer(description = "Horizontal position for $cornerLabel from 0 (left) to 1000 (right)"),
            "y" to Schema.integer(description = "Vertical position for $cornerLabel from 0 (top) to 1000 (bottom)")
        )
    )

    private val cornerSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "top_left" to pointSchema("top-left outer paper corner"),
                "top_right" to pointSchema("top-right outer paper corner"),
                "bottom_right" to pointSchema("bottom-right outer paper corner"),
                "bottom_left" to pointSchema("bottom-left outer paper corner")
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
     * Detects the 4 outer corners using Firebase AI Logic (`Firebase.ai` + App Check) and returns
     * either [GeminiCornerResult.Success] or [GeminiCornerResult.FallbackRequired] with a clear reason.
     */
    suspend fun detectCornersDetailed(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): GeminiCornerResult = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return@withContext GeminiCornerResult.FallbackRequired("Invalid source image")
        }

        val prepared = prepareScaledSoftwareBitmap(bitmap, AI_INPUT_MAX_DIM)
            ?: return@withContext GeminiCornerResult.FallbackRequired("Could not prepare image for AI detection")
        val shouldRecycle = prepared !== bitmap

        try {
            val modeHint = when (scanMode) {
                ScanMode.DOCUMENT -> "a document page or notebook sheet"
                ScanMode.ID_CARD -> "an ID card or rectangular card"
                ScanMode.PASSPORT -> "a passport booklet or bio page"
                ScanMode.RECEIPT -> "a paper receipt"
            }

            Log.i(
                TAG,
                "Running Firebase AI Logic ($MODEL_NAME via App Check; no GEMINI_API_KEY needed) " +
                    "on ${prepared.width}x${prepared.height} upright image"
            )

            val response = withTimeout(TIMEOUT_MS) {
                model.generateContent(
                    content {
                        image(prepared)
                        text(
                            "Image dimensions: ${prepared.width}x${prepared.height} (upright). " +
                                "Locate the 4 outermost corners of $modeHint so it can be perspective-straightened. " +
                                "Return x (0..1000) and y (0..1000) for top_left, top_right, bottom_right, bottom_left."
                        )
                    }
                )
            }

            val jsonText = response.text
            if (jsonText.isNullOrBlank()) {
                Log.w(TAG, "Gemini returned an empty response for corner detection")
                return@withContext GeminiCornerResult.FallbackRequired("Gemini returned empty response")
            }

            val parsed = parseCornersJson(jsonText, bitmap.width, bitmap.height)
            if (parsed == null) {
                Log.w(TAG, "Gemini returned invalid/degenerate quad JSON: $jsonText")
                return@withContext GeminiCornerResult.FallbackRequired("AI returned invalid corner coordinates")
            }

            Log.i(TAG, "Gemini AI corner detection succeeded: $jsonText")
            GeminiCornerResult.Success(corners = parsed, rawJson = jsonText)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini corner detection timed out after ${TIMEOUT_MS}ms", e)
            GeminiCornerResult.FallbackRequired("AI detection timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI Logic detection failed (${e.javaClass.simpleName}): ${e.message}", e)
            val detail = e.localizedMessage?.take(64)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            GeminiCornerResult.FallbackRequired("AI unavailable ($detail)")
        } finally {
            if (shouldRecycle && !prepared.isRecycled) {
                prepared.recycle()
            }
        }
    }

    suspend fun detectCorners(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): QuadPoints? = (detectCornersDetailed(bitmap, scanMode) as? GeminiCornerResult.Success)?.corners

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
