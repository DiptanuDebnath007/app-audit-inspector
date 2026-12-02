package com.appaudit.inspector.analyzer

import com.appaudit.inspector.model.AuditIssue
import com.appaudit.inspector.model.IssueCategory
import com.appaudit.inspector.model.IssueSeverity
import com.appaudit.inspector.model.NodeBounds
import com.appaudit.inspector.model.UiNodeInfo
import java.util.UUID

object HeuristicAnalyzer {

    private val ERROR_PHRASES = listOf(
        "something went wrong",
        "unexpected error",
        "an error occurred",
        "failed to load",
        "unable to load",
        "unable to connect",
        "keeps stopping",
        "has stopped",
        "nullpointerexception",
        "illegalstateexception",
        "http 404",
        "http 500",
        "500 internal server",
        "404 not found",
        "server error",
        "no internet connection"
    )

    private val PLACEHOLDER_TEXTS = setOf(
        "textview",
        "button",
        "lorem ipsum",
        "placeholder",
        "todo",
        "tbd",
        "null",
        "undefined",
        "nan"
    )

    fun analyzeScreen(
        snapshot: ParsedScreenSnapshot,
        density: Float,
        navigationPath: List<String>
    ): List<AuditIssue> {
        val findings = mutableListOf<AuditIssue>()
        val minTouchPx = (48f * density).toInt()
        val visibleNodes = snapshot.nodes.filter { it.isVisibleToUser }

        // 1. Error / Crash / Exception messages visible to users
        visibleNodes.forEach { node ->
            val combined = listOfNotNull(node.text, node.contentDescription).joinToString(" ").trim()
            if (combined.isNotEmpty()) {
                val lower = combined.lowercase()
                val matchedError = ERROR_PHRASES.firstOrNull { lower.contains(it) }
                if (matchedError != null) {
                    findings.add(
                        AuditIssue(
                            id = UUID.randomUUID().toString(),
                            dedupeKey = "err:${snapshot.screenSignature}:$matchedError",
                            title = "Error state shown to user: \"${combined.take(48)}\"",
                            category = IssueCategory.FUNCTIONAL_BUG,
                            severity = if (matchedError.contains("exception") || matchedError.contains("stopping")) {
                                IssueSeverity.CRITICAL
                            } else {
                                IssueSeverity.HIGH
                            },
                            screenSignature = snapshot.screenSignature,
                            screenTitle = snapshot.screenTitle,
                            navigationPath = navigationPath,
                            userImpact = "A user navigating here encounters an error screen or failure message (\"${combined.take(90)}\") blocking their task.",
                            detailedExplanation = "Visible UI text matched error pattern '$matchedError' on screen '${snapshot.screenTitle}'.",
                            recommendedImprovement = "Verify backend/API error handling, add a clear recovery action (e.g. Retry button), and ensure technical exceptions are never surfaced directly to users.",
                            elementLabel = node.bestLabel,
                            elementBounds = node.bounds
                        )
                    )
                }

                // Developer placeholder / unfinished copy leaked into production UI
                if (PLACEHOLDER_TEXTS.contains(lower) || lower.contains("lorem ipsum")) {
                    findings.add(
                        AuditIssue(
                            id = UUID.randomUUID().toString(),
                            dedupeKey = "placeholder:${snapshot.screenSignature}:$lower",
                            title = "Unfinished placeholder text: \"${combined.take(40)}\"",
                            category = IssueCategory.CONTENT_COPY,
                            severity = IssueSeverity.HIGH,
                            screenSignature = snapshot.screenSignature,
                            screenTitle = snapshot.screenTitle,
                            navigationPath = navigationPath,
                            userImpact = "Users see default developer placeholder text instead of real content, making the app look broken or unfinished.",
                            detailedExplanation = "Element (${node.className.substringAfterLast('.')}) displays placeholder string \"$combined\".",
                            recommendedImprovement = "Replace placeholder text with real localized copy or bind the view properly to live data.",
                            elementLabel = node.bestLabel,
                            elementBounds = node.bounds
                        )
                    )
                }
            }
        }

        // 2. Blank / empty screen check
        val meaningfulTexts = visibleNodes.count { !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank() }
        val hasProgressSpinner = visibleNodes.any { it.className.contains("ProgressBar", ignoreCase = true) }
        if (visibleNodes.size <= 3 && meaningfulTexts == 0) {
            findings.add(
                AuditIssue(
                    id = UUID.randomUUID().toString(),
                    dedupeKey = "empty:${snapshot.screenSignature}",
                    title = "Blank or empty screen rendered",
                    category = IssueCategory.FUNCTIONAL_BUG,
                    severity = IssueSeverity.HIGH,
                    screenSignature = snapshot.screenSignature,
                    screenTitle = snapshot.screenTitle,
                    navigationPath = navigationPath,
                    userImpact = "User lands on a mostly empty screen with no visible content, instructions, or actions.",
                    detailedExplanation = "Only ${visibleNodes.size} visible views and 0 text/labeled elements were detected in the UI hierarchy.",
                    recommendedImprovement = "Add an empty-state illustration with a clear message and next-step button, or fix data loading failures on this screen."
                )
            )
        } else if (hasProgressSpinner && meaningfulTexts <= 1) {
            findings.add(
                AuditIssue(
                    id = UUID.randomUUID().toString(),
                    dedupeKey = "spinner:${snapshot.screenSignature}",
                    title = "Screen appears stuck in loading state",
                    category = IssueCategory.FUNCTIONAL_BUG,
                    severity = IssueSeverity.MEDIUM,
                    screenSignature = snapshot.screenSignature,
                    screenTitle = snapshot.screenTitle,
                    navigationPath = navigationPath,
                    userImpact = "Users may wait indefinitely on a loading spinner with no timeout message or cancel option.",
                    detailedExplanation = "A ProgressBar is visible with almost no rendered content (${meaningfulTexts} text views) after waiting for screen settle.",
                    recommendedImprovement = "Add skeleton placeholders, request timeouts with a Retry state, and cancelable loading."
                )
            )
        }

        // 3. Clickable elements inspection
        val clickableNodes = visibleNodes.filter { it.isClickable && it.isEnabled }
        clickableNodes.forEach { node ->
            val b = node.bounds

            // Zero-size / collapsed clickable target
            if (b.width <= 2 || b.height <= 2) {
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "zero:${snapshot.screenSignature}:${node.viewId ?: node.id}",
                        title = "Invisible or collapsed clickable element (${node.bestLabel})",
                        category = IssueCategory.UI_LAYOUT_BUG,
                        severity = IssueSeverity.HIGH,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "An interactive control has ${b.width}x${b.height}px bounds, making it impossible for users to see or tap.",
                        detailedExplanation = "Node ${node.className.substringAfterLast('.')} (${node.viewId ?: "no id"}) is marked clickable & enabled but has zero/collapsed area.",
                        recommendedImprovement = "Check layout constraints/visibility (GONE vs VISIBLE) or fix width/height sizing.",
                        elementLabel = node.bestLabel,
                        elementBounds = b
                    )
                )
                return@forEach
            }

            // Small touch target (< 48dp)
            if (b.width < minTouchPx || b.height < minTouchPx) {
                val widthDp = (b.width / density).toInt()
                val heightDp = (b.height / density).toInt()
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "touch:${snapshot.screenSignature}:${node.bestLabel}:${widthDp}x${heightDp}",
                        title = "Touch target too small (${widthDp}x${heightDp}dp) on \"${node.bestLabel.take(28)}\"",
                        category = IssueCategory.UX_IMPROVEMENT,
                        severity = if (widthDp < 32 || heightDp < 32) IssueSeverity.HIGH else IssueSeverity.MEDIUM,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "Users with average thumb size will mis-tap or struggle to press this control reliably.",
                        detailedExplanation = "Material Design and Android Accessibility require at least 48x48dp touch targets; this control measures ${widthDp}x${heightDp}dp.",
                        recommendedImprovement = "Increase padding or apply minWidth=\"48dp\" and minHeight=\"48dp\" (or TouchDelegate) without necessarily enlarging the visual icon.",
                        elementLabel = node.bestLabel,
                        elementBounds = b
                    )
                )
            }

            // Missing accessibility label on image/icon buttons
            val isImageControl = node.className.contains("Image", ignoreCase = true)
            if (isImageControl && node.text.isNullOrBlank() && node.contentDescription.isNullOrBlank()) {
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "a11y:${snapshot.screenSignature}:${node.viewId ?: "${b.left},${b.top}"}",
                        title = "Icon/Image button missing descriptive label",
                        category = IssueCategory.ACCESSIBILITY,
                        severity = IssueSeverity.MEDIUM,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "Screen-reader (TalkBack) users hear \"Unlabeled button\" and cannot tell what tapping this icon does.",
                        detailedExplanation = "Clickable ${node.className.substringAfterLast('.')} (${node.viewId ?: "no viewId"}) has neither text nor contentDescription.",
                        recommendedImprovement = "Add a concise android:contentDescription describing the action (e.g. \"Close\", \"Share\", \"Filter results\").",
                        elementLabel = node.bestLabel,
                        elementBounds = b
                    )
                )
            }

            // Off-screen / clipped element check
            if (b.left < -12 || b.top < -12 || b.right > snapshot.screenWidth + 12 || b.bottom > snapshot.screenHeight + 12) {
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "clip:${snapshot.screenSignature}:${node.bestLabel}:${b.left},${b.top}",
                        title = "Control clipped outside screen bounds: \"${node.bestLabel.take(28)}\"",
                        category = IssueCategory.UI_LAYOUT_BUG,
                        severity = IssueSeverity.MEDIUM,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "Parts of this button or control are cut off by the screen edge, obscuring labels or making it hard to tap.",
                        detailedExplanation = "Control bounds [${b.left}, ${b.top}, ${b.right}, ${b.bottom}] exceed viewport ${snapshot.screenWidth}x${snapshot.screenHeight}.",
                        recommendedImprovement = "Review horizontal constraints, margins, or wrap content inside a responsive layout / HorizontalScrollView.",
                        elementLabel = node.bestLabel,
                        elementBounds = b
                    )
                )
            }
        }

        // 4. Overlapping clickable elements (could cause accidental taps)
        val filteredClickables = clickableNodes.filter { it.bounds.width > 4 && it.bounds.height > 4 }
        for (i in filteredClickables.indices) {
            val a = filteredClickables[i]
            for (j in (i + 1) until filteredClickables.size) {
                val b = filteredClickables[j]
                // Skip parent-child containment
                val aContainsB = a.bounds.left <= b.bounds.left && a.bounds.top <= b.bounds.top &&
                    a.bounds.right >= b.bounds.right && a.bounds.bottom >= b.bounds.bottom
                val bContainsA = b.bounds.left <= a.bounds.left && b.bounds.top <= a.bounds.top &&
                    b.bounds.right >= a.bounds.right && b.bounds.bottom >= a.bounds.bottom
                if (aContainsB || bContainsA) continue

                val overlap = a.bounds.overlapsRatio(b.bounds)
                if (overlap >= 0.35f) {
                    findings.add(
                        AuditIssue(
                            id = UUID.randomUUID().toString(),
                            dedupeKey = "overlap:${snapshot.screenSignature}:${a.bestLabel}:${b.bestLabel}",
                            title = "Overlapping interactive controls: \"${a.bestLabel.take(18)}\" & \"${b.bestLabel.take(18)}\"",
                            category = IssueCategory.UI_LAYOUT_BUG,
                            severity = IssueSeverity.HIGH,
                            screenSignature = snapshot.screenSignature,
                            screenTitle = snapshot.screenTitle,
                            navigationPath = navigationPath,
                            userImpact = "Two clickable elements overlap by ${(overlap * 100).toInt()}%, causing users to accidentally trigger the wrong action.",
                            detailedExplanation = "Bounds of '${a.bestLabel}' and '${b.bestLabel}' intersect significantly in the layout.",
                            recommendedImprovement = "Separate sibling controls with proper spacing/constraints or remove duplicate clickable wrappers.",
                            elementLabel = "${a.bestLabel} / ${b.bestLabel}",
                            elementBounds = a.bounds
                        )
                    )
                    break
                }
            }
        }

        // 5. Editable inputs without hints or labels
        visibleNodes.filter { it.isEditable && it.isEnabled }.forEach { input ->
            if (input.hintText.isNullOrBlank() && input.contentDescription.isNullOrBlank() && input.text.isNullOrBlank()) {
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "input:${snapshot.screenSignature}:${input.viewId ?: input.id}",
                        title = "Text input field has no hint or label",
                        category = IssueCategory.UX_IMPROVEMENT,
                        severity = IssueSeverity.MEDIUM,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "Users see an empty input box without knowing what information or format to type.",
                        detailedExplanation = "Editable ${input.className.substringAfterLast('.')} lacks hintText, text, and contentDescription.",
                        recommendedImprovement = "Provide a clear hint/label (e.g., \"Email address\" or \"Search products...\") and helper validation text.",
                        elementLabel = input.bestLabel,
                        elementBounds = input.bounds
                    )
                )
            }
        }

        // 6. Truncated text / ellipsis in visible labels or buttons
        visibleNodes.filter { !it.text.isNullOrBlank() }.forEach { node ->
            val t = node.text!!.trim()
            if ((t.endsWith("...") || t.endsWith("…")) && (node.isClickable || t.length < 28)) {
                findings.add(
                    AuditIssue(
                        id = UUID.randomUUID().toString(),
                        dedupeKey = "trunc:${snapshot.screenSignature}:${t.take(24)}",
                        title = "Truncated UI text: \"$t\"",
                        category = IssueCategory.UI_LAYOUT_BUG,
                        severity = IssueSeverity.LOW,
                        screenSignature = snapshot.screenSignature,
                        screenTitle = snapshot.screenTitle,
                        navigationPath = navigationPath,
                        userImpact = "Important label or button copy is cut off with an ellipsis, forcing users to guess the full wording.",
                        detailedExplanation = "Visible text ends with ellipsis ('$t') on a clickable or short UI label.",
                        recommendedImprovement = "Allow multi-line wrapping (maxLines=2), shorten copy, or adjust font/container width.",
                        elementLabel = node.bestLabel,
                        elementBounds = node.bounds
                    )
                )
            }
        }

        // 7. Excessive visual density / clutter check
        if (clickableNodes.size >= 28) {
            findings.add(
                AuditIssue(
                    id = UUID.randomUUID().toString(),
                    dedupeKey = "density:${snapshot.screenSignature}",
                    title = "High interaction clutter (${clickableNodes.size} clickable controls on one screen)",
                    category = IssueCategory.UX_IMPROVEMENT,
                    severity = IssueSeverity.LOW,
                    screenSignature = snapshot.screenSignature,
                    screenTitle = snapshot.screenTitle,
                    navigationPath = navigationPath,
                    userImpact = "Users may feel overwhelmed by too many competing buttons and links on a single viewport.",
                    detailedExplanation = "Detected ${clickableNodes.size} simultaneous clickable elements on '${snapshot.screenTitle}'.",
                    recommendedImprovement = "Group secondary actions into an overflow menu, cards, or progressive disclosure sections."
                )
            )
        }

        return findings.distinctBy { it.dedupeKey }
    }

    fun createDeadTapIssue(
        snapshot: ParsedScreenSnapshot,
        tappedNode: UiNodeInfo,
        navigationPath: List<String>
    ): AuditIssue {
        return AuditIssue(
            id = UUID.randomUUID().toString(),
            dedupeKey = "deadtap:${snapshot.screenSignature}:${tappedNode.bestLabel}:${tappedNode.viewId ?: tappedNode.id}",
            title = "Unresponsive button/control: \"${tappedNode.bestLabel.take(32)}\"",
            category = IssueCategory.FUNCTIONAL_BUG,
            severity = IssueSeverity.HIGH,
            screenSignature = snapshot.screenSignature,
            screenTitle = snapshot.screenTitle,
            navigationPath = navigationPath,
            userImpact = "When a user taps \"${tappedNode.bestLabel}\", nothing happens — no screen change, no dialog, and no visual feedback.",
            detailedExplanation = "Control is marked clickable=true and enabled=true (${tappedNode.className.substringAfterLast('.')}, id=${tappedNode.viewId ?: "none"}), but dispatching a click produced zero UI state or window change.",
            recommendedImprovement = "Wire up the missing click listener, disable the control with visual feedback if inactive, or display a clear loading/validation message.",
            elementLabel = tappedNode.bestLabel,
            elementBounds = tappedNode.bounds
        )
    }
}
