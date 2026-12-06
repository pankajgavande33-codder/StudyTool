package com.example.studyfocus

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.text.TextUtils

/**
 * Saves / reads all app settings. Every key is prefixed with "study_focus_".
 */
object Prefs {

    private const val FILE_NAME = "study_focus_prefs"

    private const val KEY_BLOCKED_APPS = "study_focus_blocked_apps"
    private const val KEY_SELECTION_SAVED = "study_focus_selection_saved"
    private const val KEY_FOCUS_ACTIVE = "study_focus_focus_active"
    private const val KEY_END_TIME = "study_focus_end_time"
    private const val KEY_MINUTES = "study_focus_minutes"

    const val DEFAULT_MINUTES = 25

    /** Instagram, TikTok, YouTube, Facebook, Twitter/X, Snapchat (+ a few common variants). */
    val DEFAULT_BLOCKED_PACKAGES: Set<String> = setOf(
        "com.instagram.android",
        "com.instagram.lite",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.google.android.youtube",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.twitter.android",
        "com.snapchat.android"
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // ---------- Blocked apps ----------

    fun getBlockedApps(context: Context): Set<String> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_SELECTION_SAVED, false)) {
            return DEFAULT_BLOCKED_PACKAGES
        }
        val saved = p.getStringSet(KEY_BLOCKED_APPS, emptySet())
        return saved?.toSet() ?: emptySet()
    }

    fun setBlockedApps(context: Context, apps: Set<String>) {
        prefs(context).edit()
            .putStringSet(KEY_BLOCKED_APPS, HashSet(apps))
            .putBoolean(KEY_SELECTION_SAVED, true)
            .apply()
    }

    // ---------- Focus session ----------

    fun isFocusActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOCUS_ACTIVE, false)

    fun getEndTime(context: Context): Long =
        prefs(context).getLong(KEY_END_TIME, 0L)

    fun startSession(context: Context, endTimeMillis: Long) {
        prefs(context).edit()
            .putBoolean(KEY_FOCUS_ACTIVE, true)
            .putLong(KEY_END_TIME, endTimeMillis)
            .apply()
    }

    fun endSession(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_FOCUS_ACTIVE, false)
            .putLong(KEY_END_TIME, 0L)
            .apply()
    }

    // ---------- Timer minutes ----------

    fun getMinutes(context: Context): Int =
        prefs(context).getInt(KEY_MINUTES, DEFAULT_MINUTES)

    fun setMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_MINUTES, minutes).apply()
    }
}

/**
 * Checks the three special permissions the app needs.
 */
object PermissionHelper {

    fun hasOverlayPermission(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasAccessibilityPermission(context: Context): Boolean {
        val expected = ComponentName(context, AppBlockAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = ComponentName.unflattenFromString(splitter.next())
            if (component != null && component == expected) {
                return true
            }
        }
        return false
    }

    fun allGranted(context: Context): Boolean =
        hasOverlayPermission(context) &&
            hasUsageAccess(context) &&
            hasAccessibilityPermission(context)
}
