package com.appaudit.inspector.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.appaudit.inspector.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class FloatingControlService : Service() {

    companion object {
        private const val CHANNEL_ID = "app_audit_live_channel"
        private const val NOTIF_ID = 4091
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var statusText: TextView? = null
    private var pauseBtn: Button? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Inspecting target app..."))

        if (Settings.canDrawOverlays(this)) {
            showOverlay()
        }

        serviceScope.launch {
            InspectorAccessibilityService.liveState.collectLatest { state ->
                statusText?.text =
                    "Screens: ${state.screensVisited}/${state.maxScreens} • Issues: ${state.issuesFound}"
                pauseBtn?.text = if (state.isPaused) "Resume" else "Pause"

                val notifMgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                notifMgr.notify(
                    NOTIF_ID,
                    buildNotification(
                        "${state.targetAppName ?: "App"} • ${state.screensVisited} screens • ${state.issuesFound} issues"
                    )
                )

                if (!state.isRunning) {
                    stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        overlayView?.let {
            runCatching { windowManager.removeView(it) }
        }
        overlayView = null
        super.onDestroy()
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 15, 23, 42))
                cornerRadius = 28f
                setStroke(2, Color.rgb(56, 189, 248))
            }
        }

        val title = TextView(this).apply {
            text = "AppAudit Live"
            setTextColor(Color.rgb(56, 189, 248))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        statusText = TextView(this).apply {
            text = "Screens: 0 • Issues: 0"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 4, 0, 10)
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val scanBtn = makePillButton("Scan", Color.rgb(14, 165, 233)) {
            InspectorAccessibilityService.instance?.triggerManualInspect()
        }

        pauseBtn = makePillButton("Pause", Color.rgb(217, 119, 6)) {
            InspectorAccessibilityService.instance?.togglePause()
        }

        val stopBtn = makePillButton("Stop", Color.rgb(220, 38, 38)) {
            InspectorAccessibilityService.instance?.stopAudit(openReportScreen = true)
        }

        buttonRow.addView(scanBtn)
        buttonRow.addView(pauseBtn)
        buttonRow.addView(stopBtn)

        container.addView(title)
        container.addView(statusText)
        container.addView(buttonRow)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }

        // Allow dragging the floating pill anywhere on screen
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }

                else -> false
            }
        }

        windowManager.addView(container, params)
        overlayView = container
    }

    private fun makePillButton(label: String, bgColor: Int, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            isAllCaps = false
            setPadding(18, 6, 18, 6)
            minimumHeight = 0
            minHeight = 0
            minimumWidth = 0
            minWidth = 0
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 18f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = 10
            }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AppAudit Live Inspection",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("AppAudit Inspector Running")
            .setContentText(text)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }
}
