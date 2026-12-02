package com.appaudit.inspector.data

import android.content.Context
import android.graphics.Bitmap
import com.appaudit.inspector.model.AuditConfig
import com.appaudit.inspector.model.AuditIssue
import com.appaudit.inspector.model.AuditSession
import com.appaudit.inspector.model.IssueCategory
import com.appaudit.inspector.model.IssueSeverity
import com.appaudit.inspector.model.NodeBounds
import com.appaudit.inspector.model.ScreenVisitSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Lightweight local JSON + PNG repository stored in app-private filesDir/audits.
 */
class AuditRepository(private val context: Context) {

    private val auditsRoot: File
        get() = File(context.filesDir, "audits").apply { mkdirs() }

    private val prefs by lazy {
        context.getSharedPreferences("app_audit_prefs", Context.MODE_PRIVATE)
    }

    fun getConfig(): AuditConfig {
        return AuditConfig(
            maxScreens = prefs.getInt("max_screens", 25),
            maxActionsPerScreen = prefs.getInt("max_actions_per_screen", 8),
            actionDelayMs = prefs.getLong("action_delay_ms", 1400L),
            safeModeSkipDestructive = prefs.getBoolean("safe_mode", true),
            enableAiVisionAudit = prefs.getBoolean("enable_ai_vision", false),
            geminiApiKey = prefs.getString("gemini_api_key", "") ?: ""
        )
    }

    fun saveConfig(config: AuditConfig) {
        prefs.edit()
            .putInt("max_screens", config.maxScreens.coerceIn(5, 100))
            .putInt("max_actions_per_screen", config.maxActionsPerScreen.coerceIn(2, 20))
            .putLong("action_delay_ms", config.actionDelayMs.coerceIn(700L, 4000L))
            .putBoolean("safe_mode", config.safeModeSkipDestructive)
            .putBoolean("enable_ai_vision", config.enableAiVisionAudit)
            .putString("gemini_api_key", config.geminiApiKey.trim())
            .apply()
    }

    fun sessionDir(sessionId: String): File =
        File(auditsRoot, sessionId).apply { mkdirs() }

    fun saveBitmap(sessionId: String, fileName: String, bitmap: Bitmap): String {
        val dir = File(sessionDir(sessionId), "screenshots").apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 92, out)
        }
        return file.absolutePath
    }

    @Synchronized
    fun saveSession(session: AuditSession) {
        val dir = sessionDir(session.id)
        val file = File(dir, "session.json")
        file.writeText(serializeSession(session).toString(2))
    }

    @Synchronized
    fun loadAllSessions(): List<AuditSession> {
        val dirs = auditsRoot.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val file = File(dir, "session.json")
            if (!file.exists()) return@mapNotNull null
            runCatching { deserializeSession(JSONObject(file.readText())) }.getOrNull()
        }.sortedByDescending { it.startedAtMs }
    }

    @Synchronized
    fun loadSession(sessionId: String): AuditSession? {
        val file = File(sessionDir(sessionId), "session.json")
        if (!file.exists()) return null
        return runCatching { deserializeSession(JSONObject(file.readText())) }.getOrNull()
    }

    @Synchronized
    fun deleteSession(sessionId: String) {
        sessionDir(sessionId).deleteRecursively()
    }

    private fun serializeSession(session: AuditSession): JSONObject {
        return JSONObject().apply {
            put("id", session.id)
            put("targetPackage", session.targetPackage)
            put("targetAppName", session.targetAppName)
            put("startedAtMs", session.startedAtMs)
            put("finishedAtMs", session.finishedAtMs ?: JSONObject.NULL)
            put("screensVisited", session.screensVisited)
            put("actionsPerformed", session.actionsPerformed)
            put("status", session.status)

            val issuesArr = JSONArray()
            session.issues.forEach { issue ->
                issuesArr.put(JSONObject().apply {
                    put("id", issue.id)
                    put("dedupeKey", issue.dedupeKey)
                    put("title", issue.title)
                    put("category", issue.category.name)
                    put("severity", issue.severity.name)
                    put("screenSignature", issue.screenSignature)
                    put("screenTitle", issue.screenTitle)
                    put("navigationPath", JSONArray(issue.navigationPath))
                    put("userImpact", issue.userImpact)
                    put("detailedExplanation", issue.detailedExplanation)
                    put("recommendedImprovement", issue.recommendedImprovement)
                    put("elementLabel", issue.elementLabel ?: JSONObject.NULL)
                    put("elementBounds", issue.elementBounds?.let { b ->
                        JSONObject().apply {
                            put("left", b.left)
                            put("top", b.top)
                            put("right", b.right)
                            put("bottom", b.bottom)
                        }
                    } ?: JSONObject.NULL)
                    put("screenshotPath", issue.screenshotPath ?: JSONObject.NULL)
                    put("rawScreenshotPath", issue.rawScreenshotPath ?: JSONObject.NULL)
                    put("detectedAtMs", issue.detectedAtMs)
                    put("source", issue.source)
                })
            }
            put("issues", issuesArr)

            val screensArr = JSONArray()
            session.visitedScreens.forEach { s ->
                screensArr.put(JSONObject().apply {
                    put("signature", s.signature)
                    put("title", s.title)
                    put("visitedAtMs", s.visitedAtMs)
                    put("interactiveCount", s.interactiveCount)
                    put("issueCount", s.issueCount)
                    put("screenshotPath", s.screenshotPath ?: JSONObject.NULL)
                })
            }
            put("visitedScreens", screensArr)
        }
    }

    private fun deserializeSession(json: JSONObject): AuditSession {
        val issues = mutableListOf<AuditIssue>()
        val issuesArr = json.optJSONArray("issues") ?: JSONArray()
        for (i in 0 until issuesArr.length()) {
            val obj = issuesArr.getJSONObject(i)
            val navArr = obj.optJSONArray("navigationPath") ?: JSONArray()
            val navPath = List(navArr.length()) { idx -> navArr.optString(idx) }
            val boundsObj = obj.optJSONObject("elementBounds")
            val bounds = boundsObj?.let {
                NodeBounds(
                    left = it.optInt("left"),
                    top = it.optInt("top"),
                    right = it.optInt("right"),
                    bottom = it.optInt("bottom")
                )
            }
            issues.add(
                AuditIssue(
                    id = obj.getString("id"),
                    dedupeKey = obj.optString("dedupeKey", obj.getString("id")),
                    title = obj.getString("title"),
                    category = runCatching { IssueCategory.valueOf(obj.getString("category")) }
                        .getOrDefault(IssueCategory.UX_IMPROVEMENT),
                    severity = runCatching { IssueSeverity.valueOf(obj.getString("severity")) }
                        .getOrDefault(IssueSeverity.MEDIUM),
                    screenSignature = obj.optString("screenSignature", ""),
                    screenTitle = obj.optString("screenTitle", "Unknown Screen"),
                    navigationPath = navPath,
                    userImpact = obj.optString("userImpact", ""),
                    detailedExplanation = obj.optString("detailedExplanation", ""),
                    recommendedImprovement = obj.optString("recommendedImprovement", ""),
                    elementLabel = obj.optString("elementLabel").takeIf { it.isNotEmpty() && it != "null" },
                    elementBounds = bounds,
                    screenshotPath = obj.optString("screenshotPath").takeIf { it.isNotEmpty() && it != "null" },
                    rawScreenshotPath = obj.optString("rawScreenshotPath").takeIf { it.isNotEmpty() && it != "null" },
                    detectedAtMs = obj.optLong("detectedAtMs", 0L),
                    source = obj.optString("source", "On-Device QA Engine")
                )
            )
        }

        val screens = mutableListOf<ScreenVisitSummary>()
        val screensArr = json.optJSONArray("visitedScreens") ?: JSONArray()
        for (i in 0 until screensArr.length()) {
            val obj = screensArr.getJSONObject(i)
            screens.add(
                ScreenVisitSummary(
                    signature = obj.optString("signature", ""),
                    title = obj.optString("title", "Screen"),
                    visitedAtMs = obj.optLong("visitedAtMs", 0L),
                    interactiveCount = obj.optInt("interactiveCount", 0),
                    issueCount = obj.optInt("issueCount", 0),
                    screenshotPath = obj.optString("screenshotPath").takeIf { it.isNotEmpty() && it != "null" }
                )
            )
        }

        return AuditSession(
            id = json.getString("id"),
            targetPackage = json.getString("targetPackage"),
            targetAppName = json.getString("targetAppName"),
            startedAtMs = json.getLong("startedAtMs"),
            finishedAtMs = if (json.isNull("finishedAtMs")) null else json.optLong("finishedAtMs"),
            screensVisited = json.optInt("screensVisited", 0),
            actionsPerformed = json.optInt("actionsPerformed", 0),
            status = json.optString("status", "COMPLETED"),
            issues = issues,
            visitedScreens = screens
        )
    }
}
