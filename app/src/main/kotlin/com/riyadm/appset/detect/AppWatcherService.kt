package com.riyadm.appset.detect

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.riyadm.appset.graph

/**
 * Tells AppSet which app just came to the front.
 *
 * It only subscribes to window changes and cannot read the screen: the configuration does not ask
 * for window content, and nothing but the package and class name is looked at.
 */
class AppWatcherService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        graph.tracker.onWatcherConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // Something closing inside an app says nothing about which app is in front.
        if (event.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0) return
        val packageName = event.packageName?.toString() ?: return
        graph.tracker.onWindow(packageName, event.className?.toString())
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        graph.tracker.onWatcherConnected(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        graph.tracker.onWatcherConnected(false)
        super.onDestroy()
    }
}
