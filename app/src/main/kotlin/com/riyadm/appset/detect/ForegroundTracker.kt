package com.riyadm.appset.detect

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.InputMethodManager
import com.riyadm.appset.BuildConfig
import com.riyadm.appset.core.ForegroundPolicy
import com.riyadm.appset.core.WindowEvent
import com.riyadm.appset.core.WindowVerdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Knows which app is in front, whichever way it finds out. */
class ForegroundTracker(private val context: Context) {
    private val _front = MutableStateFlow<String?>(null)
    val front: StateFlow<String?> = _front.asStateFlow()

    /** Whether Android is delivering window events to the accessibility service right now. */
    private val _watcherConnected = MutableStateFlow(false)
    val watcherConnected: StateFlow<Boolean> = _watcherConnected.asStateFlow()

    /** Whether usage access is being read right now. */
    private val _pollingUsage = MutableStateFlow(false)
    val pollingUsage: StateFlow<Boolean> = _pollingUsage.asStateFlow()

    /** Packages that have a profile applying by itself. */
    @Volatile
    var targets: Set<String> = emptySet()

    @Volatile
    private var homePackages: Set<String> = emptySet()

    @Volatile
    private var policy = ForegroundPolicy(emptySet())

    val isTracking: Boolean get() = _watcherConnected.value || _pollingUsage.value

    /** Keyboards and launchers can change at any time, so this runs whenever tracking (re)starts. */
    fun refreshKnownPackages() {
        val keyboards = runCatching {
            context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }
        }.getOrDefault(emptyList())
        policy = ForegroundPolicy(keyboards.toSet())
        homePackages = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
            // Settings offers a stand-in home screen during setup. It is not a launcher.
            .filterTo(HashSet()) { it != SETTINGS_PACKAGE }
    }

    fun onWatcherConnected(connected: Boolean) {
        if (connected) refreshKnownPackages()
        _watcherConnected.value = connected
        if (!isTracking) _front.value = null
    }

    fun onPolling(active: Boolean) {
        if (active) refreshKnownPackages()
        _pollingUsage.value = active
        if (!isTracking) _front.value = null
    }

    private var leftPackage: String? = null
    private var leftAt = 0L

    private fun moveTo(packageName: String) {
        if (packageName == _front.value) return
        leftPackage = _front.value
        leftAt = SystemClock.elapsedRealtime()
        _front.value = packageName
    }

    fun onWindow(packageName: String, className: String?) {
        // The same package reports every dialog and screen it opens. Only a change matters.
        if (packageName == _front.value) return
        val event = WindowEvent(
            packageName = packageName,
            className = className,
            isActivity = isActivity(packageName, className),
            isHome = packageName in homePackages,
            drawsOverlays = drawsOverlays(packageName),
        )
        // An app that is closing still reports a view or two after the next one has taken over.
        if (event.isActivity != true && packageName == leftPackage && SystemClock.elapsedRealtime() - leftAt < CLOSING_MILLIS) return
        val verdict = policy.judge(event, _front.value)
        if (BuildConfig.DEBUG) Log.d("AppSet", "$verdict $event")
        when (verdict) {
            WindowVerdict.SWITCHED -> moveTo(packageName)
            WindowVerdict.UNSURE -> onUnsure(packageName)
            WindowVerdict.SAME_APP -> Unit
        }
    }

    /** Called with a package that is in front now, or has only put something on top of the real one. */
    var onUnsure: (String) -> Unit = {}

    fun confirm(packageName: String) = moveTo(packageName)

    /** Usage events only ever come from real screens. */
    fun onScreenResumed(packageName: String) {
        if (policy.judge(WindowEvent(packageName, null, isActivity = true), _front.value) == WindowVerdict.SWITCHED) moveTo(packageName)
    }

    private fun isActivity(packageName: String, className: String?): Boolean? {
        if (className == null) return false
        return try {
            context.packageManager.getActivityInfo(ComponentName(packageName, className), 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            // Either not a screen, or an app Android hides from us.
            if (isVisible(packageName)) false else null
        }
    }

    @Suppress("DEPRECATION")
    private fun drawsOverlays(packageName: String): Boolean? {
        if (packageName == SETTINGS_PACKAGE) return false
        return try {
            val info = context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            if (info.requestedPermissions?.contains(Manifest.permission.SYSTEM_ALERT_WINDOW) != true) return false
            val uid = info.applicationInfo?.uid ?: return null
            when (context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, packageName)) {
                AppOpsManager.MODE_ALLOWED -> true
                AppOpsManager.MODE_DEFAULT ->
                    context.packageManager.checkPermission(Manifest.permission.SYSTEM_ALERT_WINDOW, packageName) == PackageManager.PERMISSION_GRANTED
                else -> false
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun isVisible(packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        private const val CLOSING_MILLIS = 500L
    }
}
