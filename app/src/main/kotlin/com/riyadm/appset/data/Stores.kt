package com.riyadm.appset.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.riyadm.appset.core.Ledger
import com.riyadm.appset.core.LedgerStore
import com.riyadm.appset.core.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class SortBy { NAME, UPDATED, INSTALLED }

@Serializable
data class Prefs(
    val setupDone: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val pureBlack: Boolean = false,
    val graceMillis: Long = 2_000,
    val defendValues: Boolean = true,
    val restoreOnScreenOff: Boolean = false,
    val closeSettingsScreens: Boolean = true,
    val pausedUntil: Long = 0,
    val sortBy: SortBy = SortBy.NAME,
    val descending: Boolean = false,
    val showSystem: Boolean = false,
    val onlyConfigured: Boolean = false,
    val checkUpdates: Boolean = true,
    val lastUpdateCheck: Long = 0,
    /** What these are normally set to, for Android versions that will not tell. */
    val developerOptionsNormallyOn: Boolean = true,
    val usbDebuggingNormallyOn: Boolean = false,
)

/** Never leaves the device, not even in a backup. */
@Serializable
data class Secrets(
    /** Other apps may control AppSet when they present this. Null means they may not. */
    val automationToken: String? = null,
)

@Serializable
enum class HistoryKind { APPLIED, RESTORED, REPAIRED, RESCUED, PROBLEM }

@Serializable
data class HistoryEntry(
    val time: Long,
    val kind: HistoryKind,
    val packageName: String,
    val label: String,
    val settings: List<String> = emptyList(),
    val detail: String? = null,
)

@Serializable
data class History(val entries: List<HistoryEntry> = emptyList())

@Serializable
data class Profiles(val items: List<Profile> = emptyList()) {
    operator fun get(packageName: String): Profile? = items.firstOrNull { it.packageName == packageName }
}

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

private class JsonFile<T>(private val serializer: KSerializer<T>, override val defaultValue: T) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T = try {
        json.decodeFromString(serializer, input.readBytes().decodeToString())
    } catch (error: SerializationException) {
        throw CorruptionException("Unreadable file", error)
    } catch (error: IllegalArgumentException) {
        throw CorruptionException("Unreadable file", error)
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
    }
}

/**
 * One small JSON file per concern. Every save is written to a new file and swapped in, so a crash
 * leaves either the old or the new version, never half of one.
 */
class Stores(context: Context, scope: CoroutineScope) {
    private val app = context.applicationContext
    private val ioScope = scope

    val prefs: DataStore<Prefs> = store(File(app.filesDir, "store/prefs.json"), Prefs.serializer(), Prefs())
    val profiles: DataStore<Profiles> = store(File(app.filesDir, "store/profiles.json"), Profiles.serializer(), Profiles())

    // These describe this very device at this moment. Restoring them from a cloud backup onto a
    // new phone would write someone else's old values into it, so they are kept out of backups.
    val ledger: DataStore<Ledger> = store(File(app.noBackupFilesDir, "store/ledger.json"), Ledger.serializer(), Ledger())
    val secrets: DataStore<Secrets> = store(File(app.noBackupFilesDir, "store/secrets.json"), Secrets.serializer(), Secrets())
    val history: DataStore<History> = store(File(app.noBackupFilesDir, "store/history.json"), History.serializer(), History())

    val ledgerStore = object : LedgerStore {
        override suspend fun load(): Ledger = this@Stores.ledger.data.first()
        override suspend fun save(ledger: Ledger) {
            this@Stores.ledger.updateData { ledger }
        }
    }

    suspend fun editProfile(packageName: String, label: String, change: (Profile) -> Profile): Profile {
        var result = Profile(packageName, label)
        profiles.updateData { current ->
            val existing = current[packageName] ?: Profile(packageName, label)
            result = change(existing).copy(label = label.ifBlank { existing.label }, updatedAt = System.currentTimeMillis())
            val others = current.items.filterNot { it.packageName == packageName }
            // An empty profile is the same as no profile.
            Profiles(if (result.rules.isEmpty()) others else others + result)
        }
        return result
    }

    suspend fun record(entry: HistoryEntry) {
        history.updateData { current ->
            val last = current.entries.firstOrNull()
            // One wipe can be repaired in several rounds. It is still one event to the reader.
            val merges = last != null && entry.kind == last.kind && entry.time - last.time < MERGE_WINDOW_MILLIS &&
                (entry.kind == HistoryKind.REPAIRED || entry.kind == HistoryKind.RESCUED)
            val entries = if (merges) {
                listOf(entry.copy(settings = (last.settings + entry.settings).distinct())) + current.entries.drop(1)
            } else {
                listOf(entry) + current.entries
            }
            History(entries.take(MAX_HISTORY))
        }
    }

    private fun <T> store(file: File, serializer: KSerializer<T>, default: T): DataStore<T> = DataStoreFactory.create(
        serializer = JsonFile(serializer, default),
        corruptionHandler = ReplaceFileCorruptionHandler {
            runCatching { file.copyTo(File(file.parentFile, "${file.name}.broken"), overwrite = true) }
            default
        },
        scope = ioScope,
        produceFile = { file },
    )

    private companion object {
        const val MAX_HISTORY = 200
        const val MERGE_WINDOW_MILLIS = 20_000L
    }
}

suspend fun <T> Flow<T>.now(): T = first()
