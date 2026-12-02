package com.appaudit.inspector.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.appaudit.inspector.MainActivity
import com.appaudit.inspector.analyzer.GeminiVisionAnalyzer
import com.appaudit.inspector.analyzer.HeuristicAnalyzer
import com.appaudit.inspector.analyzer.ParsedScreenSnapshot
import com.appaudit.inspector.analyzer.ScreenshotAnnotator
import com.appaudit.inspector.analyzer.UiTreeParser
import com.appaudit.inspector.data.AuditRepository
import com.appaudit.inspector.model.AuditConfig
import com.appaudit.inspector.model.AuditIssue
import com.appaudit.inspector.model.AuditSession
import com.appaudit.inspector.model.LiveAuditState
import com.appaudit.inspector.model.ScreenVisitSummary
import com.appaudit.inspector.model.UiNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

class InspectorAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: InspectorAccessibilityService? = null
            private set

        private val _liveState = MutableStateFlow(LiveAuditState())
        val liveState: StateFlow<LiveAuditState> = _liveState.asStateFlow()

        private val _completedSessionId = MutableStateFlow<String?>(null)
        val completedSessionId: StateFlow<String?> = _completedSessionId.asStateFlow()

        fun clearCompletedSignal() {
            _completedSessionId.value = null
        }

        private val DESTRUCTIVE_KEYWORDS = listOf(
            "delete", "remove", "logout", "log out", "sign out",
            "pay ", "purchase", "buy now", "checkout", "confirm order",
            "uninstall", "deactivate", "erase", "factory reset", "cancel subscription"
        )
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var crawlJob: Job? = null
    private lateinit var repository: AuditRepository

    private val lastToastText = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val lastUiEventMs = AtomicLong(0L)

    @Volatile
    private var isPaused = false

    @Volatile
    private var stopRequested = false

    private var activeSession: AuditSession? = null
    private val collectedIssues = mutableListOf<AuditIssue>()
    private val seenDedupeKeys = mutableSetOf<String>()
    private val visitedScreensMap = linkedMapOf<String, ScreenVisitSummary>()
    private val clickedElementsPerScreen = mutableMapOf<String, MutableSet<String>>()
    private val scrolledScreens = mutableSetOf<String>()
    private val navTrail = mutableListOf<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        repository = AuditRepository(applicationContext)
    }

    override fun onDestroy() {
        crawlJob?.cancel()
        serviceScope.cancel()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        stopAudit()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        lastUiEventMs.set(System.currentTimeMillis())

        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val text = event.text.joinToString(" ").trim()
            if (text.isNotEmpty()) {
                lastToastText.set(text)
            }
        }
    }

    fun startAudit(packageName: String, appName: String, config: AuditConfig) {
        if (crawlJob?.isActive == true) {
            crawlJob?.cancel()
        }

        isPaused = false
        stopRequested = false
        collectedIssues.clear()
        seenDedupeKeys.clear()
        visitedScreensMap.clear()
        clickedElementsPerScreen.clear()
        scrolledScreens.clear()
        navTrail.clear()
        navTrail.add("Launched $appName")

        val sessionId = "audit_${System.currentTimeMillis()}"
        activeSession = AuditSession(
            id = sessionId,
            targetPackage = packageName,
            targetAppName = appName,
            startedAtMs = System.currentTimeMillis(),
            status = "RUNNING"
        )
        repository.saveSession(activeSession!!)

        _liveState.value = LiveAuditState(
            isRunning = true,
            isPaused = false,
            sessionId = sessionId,
            targetPackage = packageName,
            targetAppName = appName,
            screensVisited = 0,
            maxScreens = config.maxScreens,
            actionsPerformed = 0,
            issuesFound = 0,
            currentActionLabel = "Launching $appName...",
            recentLogs = listOf("Starting audit of $appName ($packageName)")
        )

        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, FloatingControlService::class.java))
        }

        crawlJob = serviceScope.launch {
            runCrawlLoop(packageName, appName, config, sessionId)
        }
    }

    fun togglePause() {
        isPaused = !isPaused
        _liveState.value = _liveState.value.copy(
            isPaused = isPaused,
            currentActionLabel = if (isPaused) "Paused (navigate manually or resume)" else "Resuming audit..."
        )
        appendLog(if (isPaused) "Audit paused by user" else "Audit resumed")
    }

    fun triggerManualInspect() {
        val current = activeSession ?: return
        serviceScope.launch {
            appendLog("Manual screen inspection triggered")
            val config = repository.getConfig()
            val (w, h, density) = getDisplayMetricsInfo()
            val root = rootInActiveWindow ?: return@launch
            val snapshot = UiTreeParser.parse(root, w, h) ?: return@launch
            inspectSnapshot(snapshot, density, config, current.id, forceScreenshot = true)
        }
    }

    fun stopAudit(openReportScreen: Boolean = false) {
        stopRequested = true
        isPaused = false
        crawlJob?.cancel()
        finalizeSession(status = "STOPPED")

        if (openReportScreen) {
            val sessionId = activeSession?.id
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (sessionId != null) {
                    putExtra("open_session_id", sessionId)
                }
            }
            startActivity(intent)
        }
    }

    private suspend fun runCrawlLoop(
        targetPkg: String,
        appName: String,
        config: AuditConfig,
        sessionId: String
    ) {
        try {
            launchTargetApp(targetPkg)
            delay(1800L)

            val (screenWidth, screenHeight, density) = getDisplayMetricsInfo()
            var actionsCount = 0
            var consecutiveOutOfApp = 0
            var idleBackCount = 0

            while (!stopRequested && visitedScreensMap.size < config.maxScreens) {
                while (isPaused && !stopRequested) {
                    delay(350L)
                }
                if (stopRequested) break

                val root = withContext(Dispatchers.Main) { rootInActiveWindow }
                if (root == null) {
                    delay(500L)
                    continue
                }

                val currentPkg = root.packageName?.toString() ?: ""
                if (currentPkg != targetPkg) {
                    // Ignore our own floating overlay or system permission popups briefly
                    if (currentPkg == packageName) {
                        delay(450L)
                        continue
                    }
                    consecutiveOutOfApp++
                    appendLog("Left target app ($currentPkg) — pressing Back")
                    updateActionLabel("Returning to $appName...")
                    if (consecutiveOutOfApp <= 2) {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        delay(1100L)
                    } else {
                        launchTargetApp(targetPkg)
                        consecutiveOutOfApp = 0
                        delay(1700L)
                    }
                    continue
                }
                consecutiveOutOfApp = 0

                val snapshot = UiTreeParser.parse(root, screenWidth, screenHeight)
                if (snapshot == null) {
                    delay(400L)
                    continue
                }

                // Inspect this screen if new
                if (!visitedScreensMap.containsKey(snapshot.screenSignature)) {
                    updateActionLabel("Inspecting: ${snapshot.screenTitle}")
                    inspectSnapshot(snapshot, density, config, sessionId, forceScreenshot = false)
                }

                if (visitedScreensMap.size >= config.maxScreens) break

                // Decide next exploration action on this screen
                val triedSet = clickedElementsPerScreen.getOrPut(snapshot.screenSignature) { mutableSetOf() }
                val candidates = selectInteractiveCandidates(snapshot, triedSet, config)

                if (candidates.isNotEmpty() && triedSet.size < config.maxActionsPerScreen) {
                    val target = candidates.first()
                    val key = nodeActionKey(target)
                    triedSet.add(key)

                    val actionText = "Tapping \"${target.bestLabel.take(28)}\""
                    updateActionLabel(actionText)
                    appendLog("[${snapshot.screenTitle}] $actionText")

                    val beforeHash = quickContentHash(snapshot)
                    lastToastText.set(null)

                    val clicked = performClickOnNode(target)
                    actionsCount++
                    _liveState.value = _liveState.value.copy(actionsPerformed = actionsCount)

                    delay(config.actionDelayMs)

                    // Re-check UI after tap
                    val afterRoot = withContext(Dispatchers.Main) { rootInActiveWindow }
                    val afterSnap = UiTreeParser.parse(afterRoot, screenWidth, screenHeight)
                    val toast = lastToastText.getAndSet(null)

                    if (afterSnap != null && afterSnap.packageName == targetPkg) {
                        val afterHash = quickContentHash(afterSnap)
                        if (afterSnap.screenSignature == snapshot.screenSignature &&
                            afterHash == beforeHash &&
                            toast.isNullOrBlank() &&
                            clicked
                        ) {
                            // Unresponsive / dead tap detected!
                            val deadIssue = HeuristicAnalyzer.createDeadTapIssue(
                                snapshot = snapshot,
                                tappedNode = target,
                                navigationPath = navTrail.takeLast(6)
                            )
                            recordIssuesWithScreenshot(
                                issues = listOf(deadIssue),
                                snapshot = snapshot,
                                sessionId = sessionId,
                                config = config
                            )
                        } else if (afterSnap.screenSignature != snapshot.screenSignature) {
                            navTrail.add("Tapped \"${target.bestLabel.take(24)}\" -> ${afterSnap.screenTitle}")
                            if (navTrail.size > 20) navTrail.removeAt(0)
                        }
                    }
                    idleBackCount = 0
                } else if (!scrolledScreens.contains(snapshot.screenSignature) &&
                    snapshot.nodes.any { it.isScrollable && it.isVisibleToUser }
                ) {
                    scrolledScreens.add(snapshot.screenSignature)
                    updateActionLabel("Scrolling \"${snapshot.screenTitle}\"...")
                    appendLog("[${snapshot.screenTitle}] Scrolling down to inspect more content")
                    performScrollForward()
                    actionsCount++
                    _liveState.value = _liveState.value.copy(actionsPerformed = actionsCount)
                    delay(config.actionDelayMs)

                    // Inspect newly revealed content after scroll
                    val postScrollRoot = withContext(Dispatchers.Main) { rootInActiveWindow }
                    val postScrollSnap = UiTreeParser.parse(postScrollRoot, screenWidth, screenHeight)
                    if (postScrollSnap != null && postScrollSnap.packageName == targetPkg) {
                        inspectSnapshot(postScrollSnap, density, config, sessionId, forceScreenshot = false)
                    }
                } else {
                    // Exhausted current screen — go back to explore sibling branches
                    updateActionLabel("Exploring back from \"${snapshot.screenTitle}\"")
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    idleBackCount++
                    delay(1100L)

                    if (idleBackCount >= 4) {
                        // Back at root and nothing left to click — stop cleanly
                        appendLog("Finished exploring reachable screens")
                        break
                    }
                }
            }

            finalizeSession(status = if (stopRequested) "STOPPED" else "COMPLETED")
            val sessionIdDone = activeSession?.id
            if (sessionIdDone != null) {
                val intent = Intent(this@InspectorAccessibilityService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("open_session_id", sessionIdDone)
                }
                startActivity(intent)
            }
        } catch (e: Exception) {
            appendLog("Crawl stopped: ${e.message ?: "interrupted"}")
            finalizeSession(status = "COMPLETED")
        }
    }

    private suspend fun inspectSnapshot(
        snapshot: ParsedScreenSnapshot,
        density: Float,
        config: AuditConfig,
        sessionId: String,
        forceScreenshot: Boolean
    ) {
        val rawIssues = HeuristicAnalyzer.analyzeScreen(
            snapshot = snapshot,
            density = density,
            navigationPath = navTrail.takeLast(6)
        )

        val newIssues = rawIssues.filter { !seenDedupeKeys.contains(it.dedupeKey) }

        val rawBitmap = if (newIssues.isNotEmpty() || forceScreenshot || visitedScreensMap.isEmpty() || config.enableAiVisionAudit) {
            captureScreenBitmap()
        } else {
            null
        }

        var rawPath: String? = null
        var annotatedPath: String? = null

        if (rawBitmap != null) {
            val idx = visitedScreensMap.size + 1
            rawPath = repository.saveBitmap(sessionId, "screen_${idx}_raw.png", rawBitmap)
            if (newIssues.isNotEmpty()) {
                val annotated = ScreenshotAnnotator.annotate(rawBitmap, newIssues)
                annotatedPath = repository.saveBitmap(sessionId, "screen_${idx}_annotated.png", annotated)
                annotated.recycle()
            }
        }

        val attachedIssues = newIssues.map {
            it.copy(
                screenshotPath = annotatedPath ?: rawPath,
                rawScreenshotPath = rawPath
            )
        }

        attachedIssues.forEach { issue ->
            if (seenDedupeKeys.add(issue.dedupeKey)) {
                collectedIssues.add(issue)
            }
        }

        // Optional Gemini Vision deep UX review
        if (config.enableAiVisionAudit && config.geminiApiKey.isNotBlank() && rawBitmap != null) {
            val aiIssues = withContext(Dispatchers.IO) {
                GeminiVisionAnalyzer.analyzeScreenshot(
                    apiKey = config.geminiApiKey,
                    bitmap = rawBitmap,
                    snapshot = snapshot,
                    navigationPath = navTrail.takeLast(6),
                    screenshotPath = rawPath
                )
            }
            aiIssues.forEach { issue ->
                if (seenDedupeKeys.add(issue.dedupeKey)) {
                    collectedIssues.add(issue)
                }
            }
        }

        rawBitmap?.recycle()

        val summary = ScreenVisitSummary(
            signature = snapshot.screenSignature,
            title = snapshot.screenTitle,
            visitedAtMs = System.currentTimeMillis(),
            interactiveCount = snapshot.nodes.count { it.isClickable && it.isVisibleToUser },
            issueCount = newIssues.size,
            screenshotPath = annotatedPath ?: rawPath
        )
        visitedScreensMap[snapshot.screenSignature] = summary

        if (newIssues.isNotEmpty()) {
            appendLog("Found ${newIssues.size} issue(s) on \"${snapshot.screenTitle}\"")
        }

        persistLiveProgress()
    }

    private suspend fun recordIssuesWithScreenshot(
        issues: List<AuditIssue>,
        snapshot: ParsedScreenSnapshot,
        sessionId: String,
        config: AuditConfig
    ) {
        val unseen = issues.filter { !seenDedupeKeys.contains(it.dedupeKey) }
        if (unseen.isEmpty()) return

        val bitmap = captureScreenBitmap()
        var rawPath: String? = null
        var annotatedPath: String? = null

        if (bitmap != null) {
            val stamp = System.currentTimeMillis()
            rawPath = repository.saveBitmap(sessionId, "issue_${stamp}_raw.png", bitmap)
            val annotated = ScreenshotAnnotator.annotate(bitmap, unseen)
            annotatedPath = repository.saveBitmap(sessionId, "issue_${stamp}_annotated.png", annotated)
            annotated.recycle()
            bitmap.recycle()
        }

        unseen.forEach { issue ->
            if (seenDedupeKeys.add(issue.dedupeKey)) {
                collectedIssues.add(
                    issue.copy(
                        screenshotPath = annotatedPath ?: rawPath,
                        rawScreenshotPath = rawPath
                    )
                )
                appendLog("Flagged: ${issue.title}")
            }
        }
        persistLiveProgress()
    }

    private fun selectInteractiveCandidates(
        snapshot: ParsedScreenSnapshot,
        triedSet: Set<String>,
        config: AuditConfig
    ): List<UiNodeInfo> {
        return snapshot.nodes.filter { node ->
            if (!node.isVisibleToUser || !node.isClickable || !node.isEnabled || node.isEditable) return@filter false
            if (node.bounds.width < 8 || node.bounds.height < 8) return@filter false
            if (node.bounds.top < 40 || node.bounds.bottom > snapshot.screenHeight - 20) return@filter false

            val key = nodeActionKey(node)
            if (triedSet.contains(key)) return@filter false

            if (config.safeModeSkipDestructive) {
                val label = "${node.text ?: ""} ${node.contentDescription ?: ""} ${node.viewId ?: ""}".lowercase()
                if (DESTRUCTIVE_KEYWORDS.any { label.contains(it) }) return@filter false
            }
            true
        }
    }

    private fun nodeActionKey(node: UiNodeInfo): String {
        return "${node.viewId ?: ""}|${node.bestLabel}|${node.bounds.left},${node.bounds.top}"
    }

    private fun quickContentHash(snapshot: ParsedScreenSnapshot): String {
        return snapshot.nodes
            .filter { it.isVisibleToUser && !it.text.isNullOrBlank() }
            .take(30)
            .joinToString("|") { it.text ?: "" }
            .hashCode()
            .toString()
    }

    private suspend fun performClickOnNode(target: UiNodeInfo): Boolean {
        val clickedViaNode = withContext(Dispatchers.Main) {
            val root = rootInActiveWindow ?: return@withContext false
            val matched = findMatchingAccessibilityNode(root, target)
            matched?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        }
        if (clickedViaNode) return true

        // Fallback: dispatch tap gesture at element center
        return dispatchTapGesture(target.bounds.centerX.toFloat(), target.bounds.centerY.toFloat())
    }

    private fun findMatchingAccessibilityNode(
        root: AccessibilityNodeInfo,
        target: UiNodeInfo
    ): AccessibilityNodeInfo? {
        val rect = Rect()
        root.getBoundsInScreen(rect)
        if (rect.left == target.bounds.left &&
            rect.top == target.bounds.top &&
            rect.right == target.bounds.right &&
            rect.bottom == target.bounds.bottom &&
            root.isClickable
        ) {
            return root
        }
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val found = findMatchingAccessibilityNode(child, target)
            if (found != null) return found
        }
        return null
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    private suspend fun performScrollForward(): Boolean {
        val scrolledViaNode = withContext(Dispatchers.Main) {
            val root = rootInActiveWindow ?: return@withContext false
            val scrollable = findFirstScrollable(root)
            scrollable?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
        }
        if (scrolledViaNode) return true

        val (w, h, _) = getDisplayMetricsInfo()
        return suspendCancellableCoroutine { cont ->
            val path = Path().apply {
                moveTo(w / 2f, h * 0.72f)
                lineTo(w / 2f, h * 0.28f)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!ok && cont.isActive) cont.resume(false)
        }
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstScrollable(child)
            if (found != null) return found
        }
        return null
    }

    private suspend fun captureScreenBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val bitmap = runCatching {
                            val hw = Bitmap.wrapHardwareBuffer(
                                screenshot.hardwareBuffer,
                                screenshot.colorSpace
                            )
                            val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hw?.recycle()
                            screenshot.hardwareBuffer.close()
                            copy
                        }.getOrNull()
                        if (cont.isActive) cont.resume(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    private fun launchTargetApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun persistLiveProgress() {
        val current = activeSession ?: return
        val updated = current.copy(
            screensVisited = visitedScreensMap.size,
            actionsPerformed = _liveState.value.actionsPerformed,
            issues = collectedIssues.toList(),
            visitedScreens = visitedScreensMap.values.toList()
        )
        activeSession = updated
        repository.saveSession(updated)
        _liveState.value = _liveState.value.copy(
            screensVisited = updated.screensVisited,
            issuesFound = updated.issues.size
        )
    }

    private fun finalizeSession(status: String) {
        val current = activeSession ?: return
        val finalSession = current.copy(
            finishedAtMs = System.currentTimeMillis(),
            screensVisited = visitedScreensMap.size,
            actionsPerformed = _liveState.value.actionsPerformed,
            status = status,
            issues = collectedIssues.toList(),
            visitedScreens = visitedScreensMap.values.toList()
        )
        activeSession = finalSession
        repository.saveSession(finalSession)
        _completedSessionId.value = finalSession.id
        _liveState.value = _liveState.value.copy(
            isRunning = false,
            isPaused = false,
            screensVisited = finalSession.screensVisited,
            issuesFound = finalSession.issues.size,
            currentActionLabel = "Finished (${finalSession.issues.size} issues found)"
        )
        stopService(Intent(this, FloatingControlService::class.java))
    }

    private fun updateActionLabel(label: String) {
        _liveState.value = _liveState.value.copy(currentActionLabel = label)
    }

    private fun appendLog(entry: String) {
        val current = _liveState.value.recentLogs
        _liveState.value = _liveState.value.copy(
            recentLogs = (listOf(entry) + current).take(35)
        )
    }

    private fun getDisplayMetricsInfo(): Triple<Int, Int, Float> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return Triple(metrics.widthPixels, metrics.heightPixels, metrics.density)
    }
}
