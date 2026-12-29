package com.riyadm.appset.session

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.riyadm.appset.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps AppSet alive while there is something to put back or to watch for, and only then. It holds
 * no wake lock and stops itself as soon as it has nothing left to do.
 */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var polling: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        scope.launch {
            graph.coordinator.serviceNeed.map { it?.polling == true }.distinctUntilChanged().collect { needed ->
                // The old one reports that it stopped, which must not arrive after the new one started.
                polling?.cancelAndJoin()
                polling = if (needed) launch { graph.poller.run() } else null
            }
        }
        scope.launch {
            graph.coordinator.serviceNeed.collectLatest { need ->
                if (need != null && !need.any) {
                    // Give a quick hand-over between two apps the chance to keep the service.
                    delay(LINGER_MILLIS)
                    // From here on a new request has to start the service again. If one already came
                    // in, Android refuses to stop and the service simply carries on.
                    foreground.value = false
                    if (!stopSelfResult(lastStartId)) foreground.value = true
                }
            }
        }
        scope.launch {
            combine(graph.coordinator.serviceNeed, graph.monitor.changes) { need, changes -> (need?.monitor == true && !need.session) to changes.firstOrNull() }
                .distinctUntilChanged()
                .collect { (monitoring, change) ->
                    if (monitoring) goForeground(graph.notifier.monitoring(change)) else goForeground()
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        goForeground()
        return START_STICKY
    }

    private fun goForeground(notification: android.app.Notification = graph.notifier.current()) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, Notifier.SESSION_ID, notification, type)
            foreground.value = true
        } catch (_: IllegalStateException) {
            // Android refuses this from the background at times. The accessibility service keeps the
            // app alive on its own, and everything needed to restore is on disk either way.
        }
    }

    override fun onDestroy() {
        foreground.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val LINGER_MILLIS = 1_500L
        private val foreground = MutableStateFlow(false)

        val isForeground: Boolean get() = foreground.value

        fun start(context: Context) {
            if (foreground.value) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            } catch (_: IllegalStateException) {
                // Not allowed from the background right now. See goForeground().
            }
        }

        suspend fun awaitForeground(timeoutMillis: Long) {
            withTimeoutOrNull(timeoutMillis) { foreground.first { it } }
        }
    }
}
