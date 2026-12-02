package com.appaudit.inspector.analyzer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.appaudit.inspector.model.AuditIssue
import com.appaudit.inspector.model.IssueSeverity

object ScreenshotAnnotator {

    fun annotate(source: Bitmap, issues: List<AuditIssue>): Bitmap {
        val mutable = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(mutable)

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (mutable.width * 0.007f).coerceAtLeast(5f)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (mutable.width * 0.032f).coerceIn(26f, 44f)
            isFakeBoldText = true
        }

        val bannerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 15, 23, 42)
            style = Paint.Style.FILL
        }

        val bannerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (mutable.width * 0.030f).coerceIn(24f, 40f)
            isFakeBoldText = true
        }

        issues.forEachIndexed { index, issue ->
            val bounds = issue.elementBounds ?: return@forEachIndexed
            if (bounds.width <= 0 || bounds.height <= 0) return@forEachIndexed

            val color = severityColor(issue.severity)
            boxPaint.color = color
            fillPaint.color = Color.argb(42, Color.red(color), Color.green(color), Color.blue(color))

            val rect = RectF(
                bounds.left.toFloat().coerceIn(4f, mutable.width - 4f),
                bounds.top.toFloat().coerceIn(4f, mutable.height - 4f),
                bounds.right.toFloat().coerceIn(4f, mutable.width - 4f),
                bounds.bottom.toFloat().coerceIn(4f, mutable.height - 4f)
            )
            canvas.drawRoundRect(rect, 12f, 12f, fillPaint)
            canvas.drawRoundRect(rect, 12f, 12f, boxPaint)

            // Numbered badge
            val badgeLabel = "#${index + 1}"
            val badgeWidth = textPaint.measureText(badgeLabel) + 22f
            val badgeHeight = textPaint.textSize + 16f
            val badgeLeft = rect.left.coerceAtMost(mutable.width - badgeWidth - 8f)
            val badgeTop = (rect.top - badgeHeight - 4f).coerceAtLeast(8f)

            fillPaint.color = color
            canvas.drawRoundRect(
                RectF(badgeLeft, badgeTop, badgeLeft + badgeWidth, badgeTop + badgeHeight),
                10f,
                10f,
                fillPaint
            )
            canvas.drawText(
                badgeLabel,
                badgeLeft + 11f,
                badgeTop + badgeHeight - 10f,
                textPaint
            )
        }

        // Top summary strip
        val summary = "AppAudit: ${issues.size} issue${if (issues.size == 1) "" else "s"} flagged on this screen"
        val stripHeight = bannerTextPaint.textSize + 28f
        canvas.drawRect(0f, 0f, mutable.width.toFloat(), stripHeight, bannerPaint)
        canvas.drawText(summary, 20f, stripHeight - 14f, bannerTextPaint)

        return mutable
    }

    private fun severityColor(severity: IssueSeverity): Int {
        return when (severity) {
            IssueSeverity.CRITICAL -> Color.rgb(220, 38, 38)
            IssueSeverity.HIGH -> Color.rgb(234, 88, 12)
            IssueSeverity.MEDIUM -> Color.rgb(217, 119, 6)
            IssueSeverity.LOW -> Color.rgb(37, 99, 235)
        }
    }
}
