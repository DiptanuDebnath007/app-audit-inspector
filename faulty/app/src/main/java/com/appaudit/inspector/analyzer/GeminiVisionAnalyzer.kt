package com.appaudit.inspector.analyzer

import android.graphics.Bitmap
import android.util.Base64
import com.appaudit.inspector.model.AuditIssue
import com.appaudit.inspector.model.IssueCategory
import com.appaudit.inspector.model.IssueSeverity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Optional AI visual UX & bug analyzer powered by Gemini when the user supplies an API key.
 * Falls back cleanly (returns empty list) if disabled, offline, or unconfigured.
 */
object GeminiVisionAnalyzer {

    fun analyzeScreenshot(
        apiKey: String,
        bitmap: Bitmap,
        snapshot: ParsedScreenSnapshot,
        navigationPath: List<String>,
        screenshotPath: String?
    ): List<AuditIssue> {
        if (apiKey.isBlank()) return emptyList()

        return runCatching {
            val scaled = scaleBitmap(bitmap, maxDim = 900)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
            val base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

            val uiSummary = snapshot.nodes
                .filter { it.isVisibleToUser && (!it.text.isNullOrBlank() || it.isClickable) }
                .take(40)
                .joinToString("\n") { "- ${it.className.substringAfterLast('.')}: \"${it.bestLabel}\" clickable=${it.isClickable}" }

            val prompt = """
                You are an expert mobile QA engineer and UX product designer reviewing a screenshot of an Android app.
                Screen title: ${snapshot.screenTitle}
                Visible UI elements:
                $uiSummary

                Find up to 3 concrete user-facing bugs, visual/layout glitches, confusing UX flows, or high-impact product improvements visible in this screenshot.
                Return ONLY a valid JSON array (no markdown fences) where each item has:
                - "title": short issue title
                - "category": one of FUNCTIONAL_BUG, UI_LAYOUT_BUG, UX_IMPROVEMENT, ACCESSIBILITY, CONTENT_COPY
                - "severity": one of CRITICAL, HIGH, MEDIUM, LOW
                - "userImpact": 1-2 sentences on what a normal user experiences
                - "detailedExplanation": 1-2 sentences explaining the problem on this screen
                - "recommendedImprovement": 1-2 sentences telling the app team how to fix or improve it
            """.trimIndent()

            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                        put(JSONObject().apply {
                            put("inline_data", JSONObject().apply {
                                put("mime_type", "image/jpeg")
                                put("data", base64Img)
                            })
                        })
                    })
                }))
            }

            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${apiKey.trim()}"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return emptyList()
            }

            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val rootJson = JSONObject(raw)
            val textOut = rootJson.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?: return emptyList()

            val cleaned = textOut
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val arr = JSONArray(cleaned)
            val results = mutableListOf<AuditIssue>()
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val title = item.optString("title").takeIf { it.isNotBlank() } ?: continue
                val cat = runCatching { IssueCategory.valueOf(item.optString("category")) }
                    .getOrDefault(IssueCategory.UX_IMPROVEMENT)
                val sev = runCatching { IssueSeverity.valueOf(item.optString("severity")) }
                    .getOrDefault(IssueSeverity.MEDIUM)
                results.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "ai:${snapshot.screenSignature}:$title",
                        title = title,
                        category = cat,
                        severity = sev,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = item.optString("userImpact"),
                        detailedExplanation = item.optString("detailedExplanation"),
                        recommendedImprovement = item.optString("recommendedImprovement"),
                        screenshotPath = screenshotPath,
                        source = "AI Visual Review"
                    )
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val ratio = minOf(maxDim.toFloat() / src.width, maxDim.toFloat() / src.height, 1f)
        if (ratio >= 1f) return src
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}
