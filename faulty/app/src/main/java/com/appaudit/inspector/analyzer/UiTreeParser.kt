package com.appaudit.inspector.analyzer

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.appaudit.inspector.model.NodeBounds
import com.appaudit.inspector.model.UiNodeInfo
import java.security.MessageDigest

data class ParsedScreenSnapshot(
    val packageName: String,
    val screenSignature: String,
    val screenTitle: String,
    val nodes: List<UiNodeInfo>,
    val screenWidth: Int,
    val screenHeight: Int
)

object UiTreeParser {

    fun parse(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int
    ): ParsedScreenSnapshot? {
        if (root == null) return null
        val pkg = root.packageName?.toString() ?: return null
        val collected = mutableListOf<UiNodeInfo>()
        var nextId = 0

        fun traverse(node: AccessibilityNodeInfo, parentBounds: NodeBounds?, depth: Int) {
            if (collected.size >= 450 || depth > 28) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom)

            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()
            } else {
                null
            }

            val info = UiNodeInfo(
                id = nextId++,
                className = node.className?.toString() ?: "android.view.View",
                viewId = node.viewIdResourceName,
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                hintText = hint,
                bounds = bounds,
                parentBounds = parentBounds,
                isClickable = node.isClickable,
                isScrollable = node.isScrollable,
                isEditable = node.isEditable,
                isEnabled = node.isEnabled,
                isVisibleToUser = node.isVisibleToUser,
                isPassword = node.isPassword,
                isCheckable = node.isCheckable,
                isChecked = node.isChecked,
                childCount = node.childCount,
                depth = depth
            )
            collected.add(info)

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    traverse(child, bounds, depth + 1)
                } finally {
                    @Suppress("DEPRECATION")
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        child.recycle()
                    }
                }
            }
        }

        traverse(root, null, 0)

        val screenTitle = inferScreenTitle(collected, screenHeight)
        val signature = computeSignature(pkg, collected)

        return ParsedScreenSnapshot(
            packageName = pkg,
            screenSignature = signature,
            screenTitle = screenTitle,
            nodes = collected,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
    }

    private fun inferScreenTitle(nodes: List<UiNodeInfo>, screenHeight: Int): String {
        val topThreshold = (screenHeight * 0.22f).toInt().coerceAtLeast(180)
        val headerCandidate = nodes.firstOrNull { node ->
            node.isVisibleToUser &&
                !node.text.isNullOrBlank() &&
                node.bounds.top in 0..topThreshold &&
                !node.isEditable &&
                node.text.length in 2..45
        }
        if (headerCandidate != null) return headerCandidate.text!!.trim()

        val firstText = nodes.firstOrNull {
            it.isVisibleToUser && !it.text.isNullOrBlank() && it.text.length in 2..45
        }
        return firstText?.text?.trim() ?: "Screen (${nodes.size} views)"
    }

    /**
     * Generates a structural + key-label signature so the crawler recognizes
     * the same screen even if dynamic timestamps/counters change slightly.
     */
    private fun computeSignature(pkg: String, nodes: List<UiNodeInfo>): String {
        val tokens = nodes
            .filter { it.isVisibleToUser }
            .take(60)
            .map { node ->
                val shortClass = node.className.substringAfterLast('.')
                val idPart = node.viewId?.substringAfterLast('/') ?: ""
                val labelPart = if (node.isClickable || node.depth <= 4) {
                    (node.text ?: node.contentDescription ?: "").take(20)
                } else {
                    ""
                }
                "$shortClass#$idPart:$labelPart@${node.isClickable}"
            }
            .joinToString("|")

        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$pkg::$tokens".toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
