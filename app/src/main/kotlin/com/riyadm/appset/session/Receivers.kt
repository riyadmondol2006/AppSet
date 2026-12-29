package com.riyadm.appset.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.riyadm.appset.Graph
import com.riyadm.appset.data.now
import com.riyadm.appset.graph
import kotlinx.coroutines.launch
import java.security.MessageDigest

private fun BroadcastReceiver.runAsync(context: Context, task: suspend Graph.() -> Unit) {
    val pending = goAsync()
    val graph = context.graph
    graph.scope.launch {
        try {
            graph.task()
        } finally {
            pending.finish()
        }
    }
}

/** Notification buttons. Only AppSet itself can reach this. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        runAsync(context) {
            when (action) {
                RESTORE_ALL -> coordinator.restoreAll()
                RETRY -> coordinator.retry()
                PAUSE -> coordinator.pause(PAUSE_MILLIS)
                STOP_MONITOR -> monitor.stop()
            }
        }
    }

    companion object {
        const val RESTORE_ALL = "restore_all"
        const val PAUSE = "pause"
        const val RETRY = "retry"
        const val STOP_MONITOR = "stop_monitor"
        private const val PAUSE_MILLIS = 30 * 60_000L
    }
}

/** Puts back anything that was still applied when the phone went off. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> runAsync(context) { coordinator.onBoot() }
            // Starting the app is enough: it recovers by itself.
            Intent.ACTION_MY_PACKAGE_REPLACED -> context.graph
        }
    }
}

/**
 * Lets Tasker, MacroDroid and similar apps control AppSet. Off until the user switches it on, and
 * every request has to carry the token shown in the settings.
 */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action?.removePrefix(PREFIX) ?: return
        runAsync(context) {
            val expected = stores.secrets.data.now().automationToken ?: return@runAsync
            val request = readRequest(intent) ?: return@runAsync
            if (!MessageDigest.isEqual(expected.encodeToByteArray(), request.token.encodeToByteArray())) return@runAsync
            val packageName = request.packageName
            when (action) {
                "APPLY" -> packageName?.let { stores.profiles.data.now()[it] }?.let { coordinator.applyForAutomation(it) }
                "RESTORE" -> if (packageName == null) coordinator.restoreAll() else coordinator.restore(packageName)
                "PAUSE" -> coordinator.pause(request.minutes.takeIf { it in 1..MAX_MINUTES }?.times(60_000), packageName)
                "RESUME" -> coordinator.resume(packageName)
            }
        }
    }

    private class Request(val token: String, val packageName: String?, val minutes: Long)

    /** Anyone can send anything here, including extras that cannot even be unpacked. */
    private fun readRequest(intent: Intent): Request? = try {
        Request(
            token = intent.getStringExtra(EXTRA_TOKEN).orEmpty(),
            packageName = intent.getStringExtra(EXTRA_PACKAGE)?.takeIf(String::isNotBlank),
            minutes = intent.getStringExtra(EXTRA_MINUTES)?.toLongOrNull() ?: intent.getIntExtra(EXTRA_MINUTES, 0).toLong(),
        )
    } catch (_: RuntimeException) {
        null
    }

    companion object {
        const val PREFIX = "com.riyadm.appset.action."
        const val EXTRA_TOKEN = "token"
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_MINUTES = "minutes"
        private const val MAX_MINUTES = 60L * 24 * 30
    }
}
