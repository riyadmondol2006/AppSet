package com.riyadm.appset.system

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.os.Process
import com.riyadm.appset.core.AccessibilityServices
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.WriteResult
import com.riyadm.appset.detect.AppWatcherService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything AppSet needs from the user, checked in one place. */
data class AccessState(
    val writeSettings: Boolean = false,
    val accessibility: Boolean = false,
    val usage: Boolean = false,
    val notifications: Boolean = false,
    val batteryUnrestricted: Boolean = false,
)

class Access(
    private val context: Context,
    private val settings: AndroidSettings,
    private val shizuku: ShizukuShell,
) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AccessState> = _state.asStateFlow()

    val watcherId: String = ComponentName(context, AppWatcherService::class.java).flattenToShortString()

    /** Grants the main permission and usage access in one go. */
    val adbCommand: String = "adb shell \"pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}; " +
        "appops set ${context.packageName} GET_USAGE_STATS allow\""

    fun refresh(): AccessState = read().also { _state.value = it }

    private fun read() = AccessState(
        writeSettings = settings.hasPermission(),
        accessibility = isWatcherEnabled(),
        usage = hasUsageAccess(),
        notifications = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName),
    )

    private fun isWatcherEnabled(): Boolean {
        val resolver = context.contentResolver
        val on = android.provider.Settings.Secure.getString(resolver, Keys.ACCESSIBILITY_ENABLED.name) == "1"
        val list = android.provider.Settings.Secure.getString(resolver, Keys.ACCESSIBILITY_SERVICES.name)
        return on && AccessibilityServices.contains(list, ComponentName(context, AppWatcherService::class.java).flattenToShortString())
    }

    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Grants what can be granted without a computer. Returns an error message, or null when it worked. */
    suspend fun grantWithShizuku(): String? {
        val result = shizuku.run(
            "/system/bin/pm", "grant", context.packageName, Manifest.permission.WRITE_SECURE_SETTINGS,
        )
        grantUsageWithShizuku()
        return if (settings.hasPermission()) null else result?.output?.lineSequence()?.firstOrNull().orEmpty()
    }

    suspend fun grantUsageWithShizuku(): Boolean {
        shizuku.run("/system/bin/appops", "set", context.packageName, "GET_USAGE_STATS", "allow")
        return refresh().usage
    }

    /**
     * Adds AppSet's own watcher to the enabled accessibility services, keeping every other one. This
     * uses the permission the user already granted and saves a trip through the system settings.
     */
    suspend fun enableWatcher(): Boolean {
        val updated = AccessibilityServices.add(settings.valueOf(Keys.ACCESSIBILITY_SERVICES), watcherId)
        val listed = settings.write(Keys.ACCESSIBILITY_SERVICES, updated) == WriteResult.Ok
        val enabled = listed && settings.write(Keys.ACCESSIBILITY_ENABLED, "1") == WriteResult.Ok
        refresh()
        return enabled
    }
}
