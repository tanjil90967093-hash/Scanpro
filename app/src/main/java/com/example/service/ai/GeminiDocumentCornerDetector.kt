package com.example.service.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.QuadPoints
import com.example.domain.model.ScanMode
import com.example.service.scanner.QuadGeometry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface GeminiCornerResult {
    data class Success(val corners: QuadPoints, val rawJson: String) : GeminiCornerResult
    data class FallbackRequired(val reason: String) : GeminiCornerResult
}

/**
 * Direct Gemini REST API document corner detector (`gemini-2.5-flash`).
 *
 * Works standalone in built APKs without Firebase initialization.
 * Configure `GEMINI_API_KEY` in the **Secrets panel in AI Studio** (or `.env` for local builds),
 * which injects it cleanly into [BuildConfig.GEMINI_API_KEY] via the Secrets Gradle Plugin.
 */
class GeminiDocumentCornerDetector {

    companion object {
        private const val TAG = "GeminiCornerDetector"
        private const val MODEL_NAME = "gemini-2.5-flash"
        private const val API_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent"
        private const val PLACEHOLDER_KEY = "PASTE_YOUR_GEMINI_API_KEY_HERE"
        private const val AI_INPUT_MAX_DIM = 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val OVERALL_TIMEOUT_MS = 35_000L

        // Reads GEMINI_API_KEY injected by the Secrets Gradle Plugin from AI Studio Secrets / .env
        private val GEMINI_API_KEY: String = BuildConfig.GEMINI_API_KEY

        private const val SYSTEM_INSTRUCTION =
            "You are a precision document boundary detector. " +
                "Given an upright photo of a physical document, notebook, paper sheet, receipt, passport, or ID card, " +
                "detect ONLY the EXACT 4 outermost corners of the document/notebook/paper boundary so a perspective warp " +
                "can crop out the background and straighten it into a flat rectangle. " +
                "Strictly ignore bedsheets, blankets, tables, desks, floor tiles, hands, fingers holding edges, shadows, " +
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
                val cleaned = jsonString
                    .trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
                val obj = Json.parseToJsonElement(cleaned).jsonObject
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

    /**
     * Detects the 4 outer corners directly via the Gemini REST API (`gemini-2.5-flash`).
     * Never throws on missing key, network error, or invalid JSON; always returns a structured
     * [GeminiCornerResult] with diagnostic reason.
     */
    suspend fun detectCornersDetailed(
        bitmap: Bitmap,
        scanMode: ScanMode = ScanMode.DOCUMENT
    ): GeminiCornerResult = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return@withContext GeminiCornerResult.FallbackRequired("Invalid source image")
        }

        val apiKey = GEMINI_API_KEY.trim()
        if (apiKey.isBlank() || apiKey == PLACEHOLDER_KEY) {
            Log.w(TAG, "GEMINI_API_KEY is not configured; set it in AI Studio Secrets or .env")
            return@withContext GeminiCornerResult.FallbackRequired("GEMINI_API_KEY not configured")
        }

        val prepared = prepareScaledSoftwareBitmap(bitmap, AI_INPUT_MAX_DIM)
            ?: return@withContext GeminiCornerResult.FallbackRequired("Could not prepare image")
        val shouldRecycle = prepared !== bitmap

        try {
            val base64Jpeg = encodeBitmapBase64Jpeg(prepared)
            val modeHint = when (scanMode) {
                ScanMode.DOCUMENT -> "a document page or notebook sheet"
                ScanMode.ID_CARD -> "an ID card or rectangular card"
                ScanMode.PASSPORT -> "a passport booklet or bio page"
                ScanMode.RECEIPT -> "a paper receipt"
            }

            val payloadJson = buildRequestPayloadJson(
                base64Jpeg = base64Jpeg,
                width = prepared.width,
                height = prepared.height,
                modeHint = modeHint
            )

            Log.i(TAG, "Calling Gemini REST API ($MODEL_NAME) on ${prepared.width}x${prepared.height} upright image")

            val responseBody = withTimeout(OVERALL_TIMEOUT_MS) {
                executePostRequest(apiKey = apiKey, jsonBody = payloadJson)
            }

            val modelText = extractCandidateText(responseBody)
            if (modelText.isNullOrBlank()) {
                Log.w(TAG, "Gemini REST API returned empty candidate text: ${responseBody.take(300)}")
                return@withContext GeminiCornerResult.FallbackRequired("Empty AI response")
            }

            val parsed = parseCornersJson(modelText, bitmap.width, bitmap.height)
            if (parsed == null) {
                Log.w(TAG, "Gemini REST JSON failed quad validation: $modelText")
                return@withContext GeminiCornerResult.FallbackRequired("AI returned invalid corner coordinates")
            }

            Log.i(TAG, "Gemini REST API corner detection succeeded: $modelText")
            GeminiCornerResult.Success(corners = parsed, rawJson = modelText)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini REST API timed out after ${OVERALL_TIMEOUT_MS}ms", e)
            GeminiCornerResult.FallbackRequired("AI request timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini REST API detection failed: ${e.message}", e)
            val detail = e.localizedMessage?.take(56)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            GeminiCornerResult.FallbackRequired(detail)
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

    private fun executePostRequest(apiKey: String, jsonBody: String): String {
        val url = URL(API_ENDPOINT)
        val conn = (url.openConnection() as HttpURLConnection).apply {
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
                val apiMsg = extractApiErrorMessage(body)
                throw IllegalStateException("HTTP $status: ${apiMsg ?: "Request failed"}")
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    private fun extractCandidateText(responseBody: String): String? {
        return runCatching {
            val root = Json.parseToJsonElement(responseBody).jsonObject
            val candidates = root["candidates"]?.jsonArray ?: return null
            val first = candidates.firstOrNull()?.jsonObject ?: return null
            val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray ?: return null
            parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }

    private fun extractApiErrorMessage(errorBody: String): String? {
        return runCatching {
            val root = Json.parseToJsonElement(errorBody).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }

    private fun buildRequestPayloadJson(
        base64Jpeg: String,
        width: Int,
        height: Int,
        modeHint: String
    ): String {
        fun cornerSchemaObj() = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("x", buildJsonObject { put("type", "INTEGER") })
                put("y", buildJsonObject { put("type", "INTEGER") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("x")); add(JsonPrimitive("y")) })
        }

        val payload = buildJsonObject {
            put("system_instruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", SYSTEM_INSTRUCTION) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("inline_data", buildJsonObject {
                                put("mime_type", "image/jpeg")
                                put("data", base64Jpeg)
                            })
                        })
                        add(buildJsonObject {
                            put(
                                "text",
                                "Upright image size: ${width}x${height}. " +
                                    "Locate ONLY the 4 outermost corners of $modeHint (ignore bedsheets, tables, floor, hands). " +
                                    "Return x (0..1000) and y (0..1000) for top_left, top_right, bottom_right, bottom_left."
                            )
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.0)
                put("responseMimeType", "application/json")
                put("responseSchema", buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {
                        put("top_left", cornerSchemaObj())
                        put("top_right", cornerSchemaObj())
                        put("bottom_right", cornerSchemaObj())
                        put("bottom_left", cornerSchemaObj())
                    })
                    put("required", buildJsonArray {
                        add(JsonPrimitive("top_left"))
                        add(JsonPrimitive("top_right"))
                        add(JsonPrimitive("bottom_right"))
                        add(JsonPrimitive("bottom_left"))
                    })
                })
            })
        }
        return payload.toString()
    }

    private fun encodeBitmapBase64Jpeg(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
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
