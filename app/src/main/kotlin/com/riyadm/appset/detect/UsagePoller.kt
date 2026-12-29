package com.riyadm.appset.detect

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.riyadm.appset.core.ForegroundPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * Finds the front app through usage access. It reacts a moment later than the accessibility service,
 * but it never misses an app and is invisible to apps that refuse to run next to such a service.
 * Does nothing at all while the screen is off.
 */
class UsagePoller(private val context: Context, private val tracker: ForegroundTracker) {
    private val usage = context.getSystemService(UsageStatsManager::class.java)

    suspend fun run(): Unit = withContext(Dispatchers.IO) {
        val screenOn = MutableStateFlow(context.getSystemService(PowerManager::class.java).isInteractive)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        tracker.onPolling(true)
        try {
            val start = System.currentTimeMillis()
            // With the accessibility service already on the case, only what happens from now on is news.
            var seen = if (tracker.front.value != null) start else 0L
            var since = if (seen > 0) start - OVERLAP_MILLIS else start - LOOK_BACK_MILLIS
            screenOn.collectLatest { on ->
                while (on) {
                    val until = System.currentTimeMillis()
                    if (until < since) {
                        // The clock was set back. Old timestamps would hide everything new.
                        since = until - OVERLAP_MILLIS
                        seen = since
                    }
                    val screen = latestScreen(since, until)
                    if (screen != null && screen.time > seen) {
                        seen = screen.time
                        tracker.onScreenResumed(screen.packageName)
                    }
                    // Overlap a little: Android files events slightly after they happen.
                    since = until - OVERLAP_MILLIS
                    delay(INTERVAL_MILLIS)
                }
            }
        } finally {
            context.unregisterReceiver(receiver)
            tracker.onPolling(false)
        }
    }

    /** The app in front right now, or null when Android has nothing recent to say. */
    suspend fun current(): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // Nothing from before the last reboot can still be in front.
        val bootedAt = now - SystemClock.elapsedRealtime()
        latestScreen(maxOf(now - LOOK_BACK_MILLIS, bootedAt), now)?.packageName
    }

    private class Screen(val packageName: String, val time: Long)

    @Suppress("DEPRECATION") // The new name for the same event only exists from Android 10 on.
    private fun latestScreen(since: Long, until: Long): Screen? = try {
        val events = usage.queryEvents(since, until)
        val event = UsageEvents.Event()
        var latest: Screen? = null
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND) continue
            // A permission question or a sign-in sheet covers an app without replacing it.
            if (event.packageName !in ForegroundPolicy.TRANSIENT) latest = Screen(event.packageName, event.timeStamp)
        }
        latest
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        const val INTERVAL_MILLIS = 600L
        const val OVERLAP_MILLIS = 2_000L
        const val LOOK_BACK_MILLIS = 6 * 60 * 60 * 1_000L
    }
}
