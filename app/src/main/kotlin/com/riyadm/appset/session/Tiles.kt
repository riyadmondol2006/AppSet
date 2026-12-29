package com.riyadm.appset.session

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import com.riyadm.appset.R
import com.riyadm.appset.core.Pause
import com.riyadm.appset.core.Trigger
import com.riyadm.appset.data.now
import com.riyadm.appset.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

abstract class AppSetTile : TileService() {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    protected abstract suspend fun render()

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            combine(graph.coordinator.ledger, graph.stores.prefs.data, graph.access.state) { _, _, _ -> }.collect { render() }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Whoever holds a locked phone must not be able to change its settings. */
    protected fun whenUnlocked(action: suspend () -> Unit) {
        val run = Runnable { graph.scope.launch { action() } }
        if (isLocked) unlockAndRun(run) else run.run()
    }

    protected fun show(state: Int, subtitle: String, @DrawableRes icon: Int) {
        val tile = qsTile ?: return
        tile.state = state
        tile.icon = Icon.createWithResource(this, icon)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = subtitle
        tile.updateTile()
    }
}

/** Restores right now when something is applied, otherwise pauses and resumes. */
class PauseTile : AppSetTile() {
    override suspend fun render() {
        val sessions = graph.coordinator.ledger.value.sessions.filter { it.trigger != Trigger.SWITCH }
        val paused = Pause.isPaused(graph.stores.prefs.data.now().pausedUntil, System.currentTimeMillis())
        when {
            sessions.isNotEmpty() -> show(Tile.STATE_ACTIVE, getString(R.string.tile_tap_to_restore), R.drawable.ic_tile)
            paused -> show(Tile.STATE_INACTIVE, getString(R.string.paused), R.drawable.ic_tile)
            else -> show(Tile.STATE_ACTIVE, getString(R.string.tile_ready), R.drawable.ic_tile)
        }
    }

    override fun onClick() {
        super.onClick()
        whenUnlocked {
            val sessions = graph.coordinator.ledger.value.sessions.filter { it.trigger != Trigger.SWITCH }
            val paused = Pause.isPaused(graph.stores.prefs.data.now().pausedUntil, System.currentTimeMillis())
            when {
                sessions.isNotEmpty() -> sessions.forEach { graph.coordinator.restore(it.packageName) }
                paused -> graph.coordinator.resume()
                else -> graph.coordinator.pause(null)
            }
        }
    }
}

/** Switches the Developer options menu off and on without losing what is set in it. */
class DeveloperTile : AppSetTile() {
    override suspend fun render() {
        if (!graph.settings.hasPermission()) {
            show(Tile.STATE_UNAVAILABLE, getString(R.string.tile_needs_setup), R.drawable.ic_tile_developer)
            return
        }
        val on = graph.coordinator.isDeveloperMenuVisible()
        show(
            if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
            getString(if (on) R.string.tile_visible else R.string.tile_hidden),
            R.drawable.ic_tile_developer,
        )
    }

    override fun onClick() {
        super.onClick()
        whenUnlocked { graph.coordinator.toggleDeveloperOptions() }
    }
}
