package com.riyadm.appset.system

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingTable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingChange(val id: Long, val time: Long, val key: SettingKey, val from: String?, val to: String?)

private fun keyOf(uri: Uri): SettingKey? {
    val name = uri.lastPathSegment ?: return null
    if (uri.pathSegments.size < 2) return null
    val table = when (uri.pathSegments.first()) {
        "system" -> SettingTable.SYSTEM
        "secure" -> SettingTable.SECURE
        "global" -> SettingTable.GLOBAL
        else -> return null
    }
    return SettingKey(table, name)
}

private val observerHandler: Handler by lazy {
    Handler(HandlerThread("settings-observer").apply { start() }.looper)
}

/** Shows which setting changes when you flip something, so you can find the key behind it. */
class SettingsMonitor(
    private val resolver: ContentResolver,
    private val settings: AndroidSettings,
    private val scope: CoroutineScope,
) {
    private val _changes = MutableStateFlow<List<SettingChange>>(emptyList())
    val changes: StateFlow<List<SettingChange>> = _changes.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private var job: Job? = null
    private var nextId = 0L

    fun start() {
        if (_running.value) return
        _running.value = true
        job = scope.launch {
            val touched = Channel<SettingKey>(Channel.UNLIMITED)
            val observer = object : ContentObserver(observerHandler) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    uri?.let(::keyOf)?.let(touched::trySend)
                }
            }
            val known = HashMap<SettingKey, String?>()
            for (table in listOf(SettingTable.SYSTEM, SettingTable.SECURE, SettingTable.GLOBAL)) {
                settings.list(table).forEach { known[it.key] = it.value }
            }
            try {
                listOf(Settings.System.CONTENT_URI, Settings.Secure.CONTENT_URI, Settings.Global.CONTENT_URI)
                    .forEach { resolver.registerContentObserver(it, true, observer) }
                for (key in touched) {
                    val value = settings.valueOf(key)
                    val old = known[key]
                    if (old == value) continue
                    known[key] = value
                    val change = SettingChange(nextId++, System.currentTimeMillis(), key, old, value)
                    _changes.update { (listOf(change) + it).take(MAX_CHANGES) }
                }
            } finally {
                resolver.unregisterContentObserver(observer)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _running.value = false
    }

    fun clear() {
        _changes.value = emptyList()
    }

    private companion object {
        const val MAX_CHANGES = 300
    }
}

/** Reports changes to a specific set of keys. Nothing is registered while the set is empty. */
class KeyWatcher(
    private val resolver: ContentResolver,
    private val settings: AndroidSettings,
    private val onChange: (SettingKey) -> Unit,
) {
    private val observers = HashMap<SettingKey, ContentObserver>()

    @Synchronized
    fun watch(keys: Set<SettingKey>) {
        (observers.keys - keys).forEach { observers.remove(it)?.let(resolver::unregisterContentObserver) }
        for (key in keys - observers.keys) {
            val observer = object : ContentObserver(observerHandler) {
                override fun onChange(selfChange: Boolean) = onChange(key)
            }
            runCatching { resolver.registerContentObserver(settings.uriFor(key), false, observer) }
                .onSuccess { observers[key] = observer }
        }
    }
}
