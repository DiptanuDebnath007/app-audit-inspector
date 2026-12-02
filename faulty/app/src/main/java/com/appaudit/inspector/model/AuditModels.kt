package com.appaudit.inspector.model

import android.graphics.Rect

enum class IssueCategory(val displayName: String) {
    FUNCTIONAL_BUG("Functional Bug"),
    UI_LAYOUT_BUG("UI / Layout Bug"),
    UX_IMPROVEMENT("UX Improvement"),
    ACCESSIBILITY("Accessibility"),
    CONTENT_COPY("Copy & Clarity")
}

enum class IssueSeverity(val displayName: String, val weight: Int) {
    CRITICAL("Critical", 4),
    HIGH("High", 3),
    MEDIUM("Medium", 2),
    LOW("Low", 1)
}

data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun toRect(): Rect = Rect(left, top, right, bottom)

    fun overlapsRatio(other: NodeBounds): Float {
        val iLeft = maxOf(left, other.left)
        val iTop = maxOf(top, other.top)
        val iRight = minOf(right, other.right)
        val iBottom = minOf(bottom, other.bottom)
        if (iRight <= iLeft || iBottom <= iTop) return 0f
        val intersection = (iRight - iLeft).toLong() * (iBottom - iTop).toLong()
        val smallerArea = minOf(area, other.area).coerceAtLeast(1L)
        return intersection.toFloat() / smallerArea.toFloat()
    }
}

data class UiNodeInfo(
    val id: Int,
    val className: String,
    val viewId: String?,
    val text: String?,
    val contentDescription: String?,
    val hintText: String?,
    val bounds: NodeBounds,
    val parentBounds: NodeBounds?,
    val isClickable: Boolean,
    val isScrollable: Boolean,
    val isEditable: Boolean,
    val isEnabled: Boolean,
    val isVisibleToUser: Boolean,
    val isPassword: Boolean,
    val isCheckable: Boolean,
    val isChecked: Boolean,
    val childCount: Int,
    val depth: Int
) {
    val bestLabel: String
        get() = listOfNotNull(
            text?.takeIf { it.isNotBlank() },
            contentDescription?.takeIf { it.isNotBlank() },
            hintText?.takeIf { it.isNotBlank() },
            viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ).firstOrNull()?.take(80) ?: className.substringAfterLast('.')
}

data class AuditIssue(
    val id: String,
    val dedupeKey: String,
    val title: String,
    val category: IssueCategory,
    val severity: IssueSeverity,
    val screenSignature: String,
    val screenTitle: String,
    val navigationPath: List<String>,
    val userImpact: String,
    val detailedExplanation: String,
    val recommendedImprovement: String,
    val elementLabel: String? = null,
    val elementBounds: NodeBounds? = null,
    val screenshotPath: String? = null,
    val rawScreenshotPath: String? = null,
    val detectedAtMs: Long = System.currentTimeMillis(),
    val source: String = "On-Device QA Engine"
)

data class ScreenVisitSummary(
    val signature: String,
    val title: String,
    val visitedAtMs: Long,
    val interactiveCount: Int,
    val issueCount: Int,
    val screenshotPath: String? = null
)

data class AuditSession(
    val id: String,
    val targetPackage: String,
    val targetAppName: String,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val screensVisited: Int = 0,
    val actionsPerformed: Int = 0,
    val status: String = "COMPLETED",
    val issues: List<AuditIssue> = emptyList(),
    val visitedScreens: List<ScreenVisitSummary> = emptyList()
)

data class AuditConfig(
    val maxScreens: Int = 25,
    val maxActionsPerScreen: Int = 8,
    val actionDelayMs: Long = 1400L,
    val safeModeSkipDestructive: Boolean = true,
    val enableAiVisionAudit: Boolean = false,
    val geminiApiKey: String = ""
)

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isSystemApp: Boolean
)

data class LiveAuditState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val sessionId: String? = null,
    val targetPackage: String? = null,
    val targetAppName: String? = null,
    val screensVisited: Int = 0,
    val maxScreens: Int = 25,
    val actionsPerformed: Int = 0,
    val issuesFound: Int = 0,
    val currentActionLabel: String = "Idle",
    val recentLogs: List<String> = emptyList()
)
