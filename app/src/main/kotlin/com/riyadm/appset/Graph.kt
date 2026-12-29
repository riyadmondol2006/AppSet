package com.riyadm.appset

import android.app.Application
import android.content.Context
import com.riyadm.appset.data.InstalledApps
import com.riyadm.appset.data.Stores
import com.riyadm.appset.detect.ForegroundTracker
import com.riyadm.appset.detect.UsagePoller
import com.riyadm.appset.session.Coordinator
import com.riyadm.appset.session.Notifier
import com.riyadm.appset.session.Shortcuts
import com.riyadm.appset.system.Access
import com.riyadm.appset.system.AndroidSettings
import com.riyadm.appset.system.SettingsMonitor
import com.riyadm.appset.system.ShizukuShell
import com.riyadm.appset.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The few long-lived objects the app is made of, wired together by hand. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val stores = Stores(app, scope)
    val shizuku = ShizukuShell(app)
    val settings = AndroidSettings(app, shizuku)
    val access = Access(app, settings, shizuku)
    val apps = InstalledApps(app, scope)
    val tracker = ForegroundTracker(app)
    val poller = UsagePoller(app, tracker)
    val monitor = SettingsMonitor(app.contentResolver, settings, scope)
    val notifier = Notifier(app)
    val shortcuts = Shortcuts(app)
    val coordinator = Coordinator(app, scope, stores, settings, shizuku, access, tracker, poller, monitor, notifier)
    val updater = Updater(app, stores, notifier)
}

class AppSetApplication : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        graph.notifier.createChannels()
        graph.shizuku.start()
        graph.coordinator.start()
        graph.updater.schedule()
    }
}

val Context.graph: Graph get() = (applicationContext as AppSetApplication).graph
