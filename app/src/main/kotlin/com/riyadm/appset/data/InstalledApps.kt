package com.riyadm.appset.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(
    val packageName: String,
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val isWork: Boolean,
    val isSystem: Boolean,
    val installedAt: Long,
    val updatedAt: Long,
) {
    /** The same app can exist twice: once personal, once in a work profile. */
    val id: String = "$packageName/${user.hashCode()}"
}

/** Every app that can be opened, kept up to date as apps come and go. */
class InstalledApps(private val context: Context, private val scope: CoroutineScope) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val users = context.getSystemService(UserManager::class.java)

    private val _apps = MutableStateFlow<List<InstalledApp>?>(null)

    /** Null until the first load is done. */
    val apps: StateFlow<List<InstalledApp>?> = _apps.asStateFlow()

    private val icons = LruCache<String, Bitmap>(ICON_CACHE_SIZE)
    private val reload = Channel<Unit>(Channel.CONFLATED)
    private var started = false

    /** Called by the first screen that needs the list, so background work never pays for it. */
    @Synchronized
    fun ensureLoaded() {
        if (started) return
        started = true
        launcher.registerCallback(
            object : LauncherApps.Callback() {
                override fun onPackageAdded(packageName: String, user: UserHandle) = changed(packageName)
                override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(packageName)
                override fun onPackageChanged(packageName: String, user: UserHandle) = changed(packageName)
                override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(*packageNames)
                override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(*packageNames)
            },
            Handler(Looper.getMainLooper()),
        )
        scope.launch(Dispatchers.IO) { for (request in reload) _apps.value = load() }
        reload.trySend(Unit)
    }

    private fun changed(vararg packageNames: String) {
        icons.snapshot().keys.filter { key -> packageNames.any { key.startsWith("$it/") } }.forEach(icons::remove)
        reload.trySend(Unit)
    }

    private fun load(): List<InstalledApp> {
        val me = Process.myUserHandle()
        return launcher.profiles.flatMap { user ->
            // A locked work profile or private space simply has nothing to show.
            runCatching { launcher.getActivityList(null, user) }.getOrDefault(emptyList())
                .distinctBy { it.componentName.packageName }
                .filter { it.componentName.packageName != context.packageName }
                .map { it.toApp(user, isWork = user != me) }
        }.sortedBy { it.label.lowercase() }
    }

    private fun LauncherActivityInfo.toApp(user: UserHandle, isWork: Boolean): InstalledApp {
        val updated = try {
            context.packageManager.getPackageInfo(componentName.packageName, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            firstInstallTime
        }
        val flags = applicationInfo.flags
        return InstalledApp(
            packageName = componentName.packageName,
            label = label.toString().ifBlank { componentName.packageName },
            component = componentName,
            user = user,
            isWork = isWork,
            // A preinstalled app with an update from the store is one people actually use.
            isSystem = flags and ApplicationInfo.FLAG_SYSTEM != 0 && flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
            installedAt = firstInstallTime,
            updatedAt = updated,
        )
    }

    fun cachedIcon(app: InstalledApp): Bitmap? = icons.get(app.id)

    suspend fun icon(app: InstalledApp, sizePx: Int): Bitmap? = cachedIcon(app) ?: withContext(Dispatchers.IO) {
        runCatching {
            launcher.getActivityList(app.packageName, app.user)
                .firstOrNull { it.componentName == app.component }
                ?.getBadgedIcon(0)
                ?.toBitmap(sizePx, sizePx)
                ?.also { icons.put(app.id, it) }
        }.getOrNull()
    }

    /** The copy in the work profile is only chosen when it was asked for or is the only one. */
    fun find(packageName: String, userSerial: Long? = null): InstalledApp? {
        val all = _apps.value.orEmpty().filter { it.packageName == packageName }
        return all.firstOrNull { userSerial != null && serialOf(it) == userSerial } ?: all.firstOrNull { !it.isWork } ?: all.firstOrNull()
    }

    /** Works without the full list, for shortcuts that open before the app was ever started. */
    suspend fun open(packageName: String, userSerial: Long?): Boolean = withContext(Dispatchers.IO) {
        val candidates = userSerial?.let(users::getUserForSerialNumber)?.let(::listOf) ?: launcher.profiles
        for (user in candidates) {
            val activity = runCatching { launcher.getActivityList(packageName, user) }.getOrNull()?.firstOrNull() ?: continue
            try {
                launcher.startMainActivity(activity.componentName, user, null, null)
                return@withContext true
            } catch (_: RuntimeException) {
                continue
            }
        }
        false
    }

    val ownSerial: Long get() = users.getSerialNumberForUser(Process.myUserHandle())

    fun serialOf(app: InstalledApp): Long = users.getSerialNumberForUser(app.user)

    private companion object {
        const val ICON_CACHE_SIZE = 400
    }
}
