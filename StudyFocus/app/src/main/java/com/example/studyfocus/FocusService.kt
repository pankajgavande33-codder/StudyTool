package com.example.studyfocus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.studyfocus.databinding.OverlayBlockBinding

/**
 * Foreground service that keeps focus mode alive. Every 500ms it checks which app is
 * on screen and shows a full-screen "Focus Mode Active" overlay if that app is blocked.
 */
class FocusService : Service() {

    companion object {
        private const val CHANNEL_ID = "study_focus_channel"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MS = 500L
        private const val QUERY_WINDOW_MS = 10_000L
        private const val GO_HOME_GRACE_MS = 1500L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, FocusService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayBinding: OverlayBlockBinding? = null

    private var suppressOverlayUntil = 0L
    private var lastForegroundPackage: String? = null
    private var sawUsageEvents = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!Prefs.isFocusActive(this@FocusService)) {
                shutDown()
                return
            }
            val endTime = Prefs.getEndTime(this@FocusService)
            if (endTime > 0L && System.currentTimeMillis() >= endTime) {
                finishSession()
                return
            }
            checkForegroundApp()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startAsForeground()
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Prefs.isFocusActive(this)) {
            shutDown()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(pollRunnable)
        handler.post(pollRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        hideOverlay()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Notification / foreground
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.notification_channel_description)
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------------------------------------------------------------------
    // Session end
    // ---------------------------------------------------------------------

    private fun finishSession() {
        Prefs.endSession(this)
        Toast.makeText(applicationContext, R.string.session_complete, Toast.LENGTH_LONG).show()
        shutDown()
    }

    private fun shutDown() {
        handler.removeCallbacksAndMessages(null)
        hideOverlay()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------------
    // Detecting the app on screen
    // ---------------------------------------------------------------------

    private fun checkForegroundApp() {
        val pkg = detectForegroundPackage()
        val isBlocked = pkg != null &&
            pkg != packageName &&
            Prefs.getBlockedApps(this).contains(pkg)

        if (isBlocked) {
            if (System.currentTimeMillis() >= suppressOverlayUntil) {
                showOverlay()
            }
        } else {
            hideOverlay()
        }
    }

    /**
     * Uses UsageStatsManager. Usage events (foreground/background switches) give the most
     * accurate answer, so they are tracked first. If no events were ever seen, we fall back
     * to queryUsageStats(INTERVAL_BEST) over the last 10 seconds and take the package
     * with the highest lastTimeUsed.
     */
    private fun detectForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return lastForegroundPackage
        val now = System.currentTimeMillis()

        try {
            val events = usm.queryEvents(now - QUERY_WINDOW_MS, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        lastForegroundPackage = event.packageName
                        sawUsageEvents = true
                    }
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        if (event.packageName == lastForegroundPackage) {
                            lastForegroundPackage = null
                        }
                        sawUsageEvents = true
                    }
                }
            }
        } catch (e: Exception) {
            // Ignore and use the fallback below
        }

        if (sawUsageEvents) {
            return lastForegroundPackage
        }

        return try {
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_BEST,
                now - QUERY_WINDOW_MS,
                now
            )
            stats?.maxByOrNull { it.lastTimeUsed }?.packageName
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------------
    // Overlay
    // ---------------------------------------------------------------------

    private fun showOverlay() {
        if (overlayBinding != null) return
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return

        val themedContext = ContextThemeWrapper(this, R.style.Theme_StudyFocus)
        val binding = OverlayBlockBinding.inflate(LayoutInflater.from(themedContext))
        binding.btnGoHome.setOnClickListener { goHome() }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        try {
            wm.addView(binding.root, params)
            overlayBinding = binding
        } catch (e: Exception) {
            overlayBinding = null
        }
    }

    private fun hideOverlay() {
        val binding = overlayBinding ?: return
        try {
            windowManager?.removeView(binding.root)
        } catch (e: Exception) {
            // View was already removed
        }
        overlayBinding = null
    }

    private fun goHome() {
        suppressOverlayUntil = System.currentTimeMillis() + GO_HOME_GRACE_MS
        hideOverlay()

        val done = AppBlockAccessibilityService.performGoHome()
        if (!done) {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(homeIntent)
            } catch (e: Exception) {
                // Nothing else we can do
            }
        }
    }
}
