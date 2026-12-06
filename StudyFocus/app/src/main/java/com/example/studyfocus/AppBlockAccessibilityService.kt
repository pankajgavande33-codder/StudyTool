package com.example.studyfocus

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * While focus mode is ON, this service listens for scroll events inside blocked apps
 * and scrolls the list back, which creates the "scroll friction" effect.
 */
class AppBlockAccessibilityService : AccessibilityService() {

    companion object {
        private const val DEBOUNCE_MS = 250L
        private const val MAX_PARENT_DEPTH = 8

        @Volatile
        private var instance: AppBlockAccessibilityService? = null

        /** Used by the block overlay's "Go Home" button. Returns false if service is not running. */
        fun performGoHome(): Boolean {
            val service = instance ?: return false
            return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
    }

    private var lastEventTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        if (!Prefs.isFocusActive(this)) return

        val eventPackage = event.packageName?.toString() ?: return
        if (eventPackage == packageName) return
        if (!Prefs.getBlockedApps(this).contains(eventPackage)) return

        // Debounce: ignore events within 250ms of the last one
        val now = SystemClock.uptimeMillis()
        if (now - lastEventTime < DEBOUNCE_MS) return
        lastEventTime = now

        val source = event.source ?: return
        val scrollable = findBackwardScrollable(source) ?: return
        scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    /** Walks up from the node that scrolled until it finds one that can scroll backward. */
    private fun findBackwardScrollable(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < MAX_PARENT_DEPTH) {
            if (current.isScrollable && supportsScrollBackward(current)) {
                return current
            }
            current = current.parent
            depth++
        }
        return null
    }

    private fun supportsScrollBackward(node: AccessibilityNodeInfo): Boolean {
        for (action in node.actionList) {
            if (action.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                return true
            }
        }
        return false
    }

    override fun onInterrupt() {
        // Nothing to clean up
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
