package com.appaudit.inspector.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import com.appaudit.inspector.model.AuditSession
import com.appaudit.inspector.model.IssueSeverity
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportExporter {

    fun shareHtmlReport(context: Context, session: AuditSession) {
        val html = buildHtmlReport(session)
        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = session.targetAppName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(exportsDir, "AppAudit_${safeName}_${session.startedAtMs}.html")
        file.writeText(html, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_SUBJECT, "AppAudit QA & UX Report - ${session.targetAppName}")
            putExtra(
                Intent.EXTRA_TEXT,
                "Attached is the QA & UX inspection report for ${session.targetAppName} " +
                    "(${session.issues.size} issues across ${session.screensVisited} screens)."
            )
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share QA Report"))
    }

    fun printOrSavePdfReport(context: Context, session: AuditSession) {
        val html = buildHtmlReport(session)
        val webView = WebView(context)
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val jobName = "AppAudit_${session.targetAppName}_Report"
                val adapter = webView.createPrintDocumentAdapter(jobName)
                printManager.print(
                    jobName,
                    adapter,
                    PrintAttributes.Builder().build()
                )
            }
        }
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    fun buildHtmlReport(session: AuditSession): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(session.startedAtMs))

        val criticalCount = session.issues.count { it.severity == IssueSeverity.CRITICAL }
        val highCount = session.issues.count { it.severity == IssueSeverity.HIGH }
        val mediumCount = session.issues.count { it.severity == IssueSeverity.MEDIUM }
        val lowCount = session.issues.count { it.severity == IssueSeverity.LOW }

        val sb = StringBuilder()
        sb.append(
            """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>AppAudit Report - ${esc(session.targetAppName)}</title>
              <style>
                body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; margin: 0; padding: 24px; background: #f8fafc; color: #0f172a; line-height: 1.5; }
                .header { background: #0f172a; color: #fff; padding: 24px; border-radius: 14px; margin-bottom: 20px; }
                .header h1 { margin: 0 0 6px 0; font-size: 22px; }
                .meta { color: #cbd5e1; font-size: 13px; }
                .stats { display: flex; flex-wrap: wrap; gap: 12px; margin: 16px 0 24px 0; }
                .stat { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; padding: 12px 16px; min-width: 110px; }
                .stat strong { display: block; font-size: 20px; }
                .card { background: #fff; border: 1px solid #e2e8f0; border-radius: 12px; padding: 18px; margin-bottom: 18px; page-break-inside: avoid; }
                .badge { display: inline-block; padding: 3px 10px; border-radius: 999px; font-size: 11px; font-weight: 700; color: #fff; margin-right: 6px; }
                .CRITICAL { background: #dc2626; }
                .HIGH { background: #ea580c; }
                .MEDIUM { background: #d97706; }
                .LOW { background: #2563eb; }
                .cat { background: #334155; }
                h2 { margin: 10px 0 8px 0; font-size: 17px; }
                .section-label { font-weight: 700; font-size: 12px; text-transform: uppercase; color: #475569; margin-top: 10px; }
                .path { font-size: 12px; color: #64748b; background: #f1f5f9; padding: 6px 10px; border-radius: 6px; margin-top: 6px; }
                img.shot { max-width: 300px; width: 100%; border-radius: 10px; border: 1px solid #cbd5e1; margin-top: 12px; display: block; }
              </style>
            </head>
            <body>
              <div class="header">
                <h1>QA & UX Inspection Report: ${esc(session.targetAppName)}</h1>
                <div class="meta">Package: ${esc(session.targetPackage)} • Audited: $dateStr • Screens Explored: ${session.screensVisited} • Actions: ${session.actionsPerformed}</div>
              </div>
              <div class="stats">
                <div class="stat"><span>Total Issues</span><strong>${session.issues.size}</strong></div>
                <div class="stat"><span>Critical</span><strong style="color:#dc2626">$criticalCount</strong></div>
                <div class="stat"><span>High</span><strong style="color:#ea580c">$highCount</strong></div>
                <div class="stat"><span>Medium</span><strong style="color:#d97706">$mediumCount</strong></div>
                <div class="stat"><span>Low</span><strong style="color:#2563eb">$lowCount</strong></div>
              </div>
            """.trimIndent()
        )

        if (session.issues.isEmpty()) {
            sb.append("<div class='card'><h2>No major issues detected</h2><p>AppAudit explored ${session.screensVisited} screen(s) without triggering automated functional or layout errors.</p></div>")
        } else {
            val encodedCache = mutableMapOf<String, String>()
            session.issues.forEachIndexed { idx, issue ->
                sb.append("<div class='card'>")
                sb.append("<span class='badge ${issue.severity.name}'>${issue.severity.displayName}</span>")
                sb.append("<span class='badge cat'>${esc(issue.category.displayName)}</span>")
                sb.append("<h2>#${idx + 1}: ${esc(issue.title)}</h2>")
                sb.append("<div><strong>Screen:</strong> ${esc(issue.screenTitle)}</div>")
                if (issue.navigationPath.isNotEmpty()) {
                    sb.append("<div class='path'><strong>Path:</strong> ${esc(issue.navigationPath.joinToString(" → "))}</div>")
                }
                sb.append("<div class='section-label'>User Impact (What Users Experience)</div>")
                sb.append("<div>${esc(issue.userImpact)}</div>")
                sb.append("<div class='section-label'>Detailed Explanation</div>")
                sb.append("<div>${esc(issue.detailedExplanation)}</div>")
                sb.append("<div class='section-label'>Recommended Fix / Improvement</div>")
                sb.append("<div>${esc(issue.recommendedImprovement)}</div>")

                val shotPath = issue.screenshotPath
                if (!shotPath.isNullOrBlank()) {
                    val b64 = encodedCache.getOrPut(shotPath) { encodeImageAsJpegBase64(shotPath) }
                    if (b64.isNotEmpty()) {
                        sb.append("<img class='shot' src='data:image/jpeg;base64,$b64' alt='Annotated screenshot' />")
                    }
                }
                sb.append("</div>")
            }
        }

        sb.append("</body></html>")
        return sb.toString()
    }

    private fun encodeImageAsJpegBase64(path: String): String {
        return runCatching {
            val file = File(path)
            if (!file.exists()) return ""
            val bmp = BitmapFactory.decodeFile(path) ?: return ""
            val maxW = 540
            val ratio = (maxW.toFloat() / bmp.width).coerceAtMost(1f)
            val scaled = if (ratio < 1f) {
                Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
            } else {
                bmp
            }
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 76, baos)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    private fun esc(s: String): String {
        return s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
