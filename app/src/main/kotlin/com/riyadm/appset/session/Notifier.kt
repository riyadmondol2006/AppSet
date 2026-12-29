package com.riyadm.appset.session

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.riyadm.appset.R
import com.riyadm.appset.core.Ledger
import com.riyadm.appset.core.Problem
import com.riyadm.appset.core.Session
import com.riyadm.appset.core.SettingProblem
import com.riyadm.appset.core.Trigger
import com.riyadm.appset.system.SettingChange
import com.riyadm.appset.system.ShizukuShell
import com.riyadm.appset.ui.MainActivity

@StringRes
fun messageOf(problem: Problem): Int =
    when (problem) {
        Problem.NO_PERMISSION -> R.string.problem_no_permission
        Problem.NEEDS_SHIZUKU -> R.string.problem_needs_shizuku
        Problem.UNKNOWN_KEY -> R.string.problem_unknown_key
        Problem.REJECTED -> R.string.problem_rejected
        Problem.UNREADABLE -> R.string.problem_unreadable
        Problem.NOT_SAVED -> R.string.problem_not_saved
    }

class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Volatile
    private var sessionNotification: Notification = idle()

    fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(SESSIONS, context.getString(R.string.channel_sessions), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.channel_sessions_about)
                    setShowBadge(false)
                },
                NotificationChannel(PROBLEMS, context.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.channel_problems_about)
                },
                NotificationChannel(UPDATES, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.channel_updates_about)
                },
            ),
        )
    }

    /** What the background service shows. Always reflects the latest state. */
    fun current(): Notification = sessionNotification

    @SuppressLint("MissingPermission")
    fun showSessions(ledger: Ledger, canDetect: Boolean) {
        val visible = ledger.sessions.filter { it.trigger != Trigger.SWITCH }
        if (visible.isEmpty()) {
            sessionNotification = idle()
            // The service takes its own notification down. This covers the case where there is none.
            manager.cancel(SESSION_ID)
            if (SessionService.isForeground) manager.notify(SESSION_ID, sessionNotification)
            return
        }
        sessionNotification = active(visible, ledger, canDetect)
        manager.notify(SESSION_ID, sessionNotification)
    }

    private fun base(channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(context.getColor(R.color.brand))
        .setContentIntent(openApp())

    private fun idle(): Notification = base(SESSIONS)
        .setContentTitle(context.getString(R.string.notification_idle_title))
        .setContentText(context.getString(R.string.notification_idle_text))
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun active(sessions: List<Session>, ledger: Ledger, canDetect: Boolean): Notification {
        val session = sessions.last()
        val count = ledger.held.size
        val automatic = canDetect && sessions.all { it.restoreOnLeave }
        return base(SESSIONS)
            .setContentTitle(
                if (sessions.size == 1) {
                    context.getString(R.string.notification_active_title, session.label)
                } else {
                    context.resources.getQuantityString(R.plurals.notification_active_many, sessions.size, sessions.size)
                },
            )
            .setContentText(
                context.resources.getQuantityString(if (automatic) R.plurals.notification_until_leave else R.plurals.notification_by_hand, count, count),
            )
            .setStyle(NotificationCompat.BigTextStyle())
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .addAction(0, context.getString(R.string.restore_now), action(ActionReceiver.RESTORE_ALL))
            .addAction(0, context.getString(R.string.pause_30), action(ActionReceiver.PAUSE))
            .build()
    }

    fun monitoring(change: SettingChange?): Notification = base(SESSIONS)
        .setContentTitle(context.getString(R.string.monitor_running))
        .setContentText(change?.let { "${it.key} = ${it.to ?: context.getString(R.string.no_value)}" } ?: context.getString(R.string.monitor_waiting))
        .setOngoing(true)
        .setSilent(true)
        .addAction(0, context.getString(R.string.stop), action(ActionReceiver.STOP_MONITOR))
        .build()

    @SuppressLint("MissingPermission")
    fun showProblems(label: String?, problems: List<SettingProblem>) {
        val first = problems.first()
        val text = problems.distinctBy { it.problem to it.label }
            .joinToString("\n") { "${it.label}: ${context.getString(messageOf(it.problem))}" }
        manager.notify(
            PROBLEM_ID,
            base(PROBLEMS)
                .setContentTitle(
                    if (label.isNullOrBlank()) {
                        context.getString(R.string.notification_problem_title)
                    } else {
                        context.getString(R.string.notification_problem_title_app, label)
                    },
                )
                .setContentText("${first.label}: ${context.getString(messageOf(first.problem))}")
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .addAction(0, context.getString(R.string.try_again), action(ActionReceiver.RETRY))
                .build(),
        )
    }

    fun clearProblems() = manager.cancel(PROBLEM_ID)

    @SuppressLint("MissingPermission")
    fun showShizukuStopped() {
        val open = context.packageManager.getLaunchIntentForPackage(ShizukuShell.PACKAGE) ?: return
        manager.notify(
            SHIZUKU_ID,
            base(PROBLEMS)
                .setContentTitle(context.getString(R.string.notification_shizuku_title))
                .setContentText(context.getString(R.string.notification_shizuku_text))
                .setStyle(NotificationCompat.BigTextStyle())
                .setContentIntent(PendingIntent.getActivity(context, SHIZUKU_ID, open, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build(),
        )
    }

    @SuppressLint("MissingPermission")
    fun showUpdate(version: String) {
        manager.notify(
            UPDATE_ID,
            base(UPDATES)
                .setContentTitle(context.getString(R.string.notification_update_title, version))
                .setContentText(context.getString(R.string.notification_update_text))
                .setContentIntent(openApp(MainActivity.OPEN_UPDATES))
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun openApp(destination: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(destination ?: Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(name: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ActionReceiver::class.java).setAction(name).setData("appset:$name".toUri()),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val SESSION_ID = 1
        const val PROBLEM_ID = 2
        const val SHIZUKU_ID = 3
        const val UPDATE_ID = 4
        private const val SESSIONS = "sessions"
        private const val PROBLEMS = "problems"
        private const val UPDATES = "updates"
    }
}
