package com.riyadm.appset.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.Problem
import com.riyadm.appset.core.ReadResult
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingTable
import com.riyadm.appset.core.SettingsGateway
import com.riyadm.appset.core.WriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** @param hidden Android refuses to tell, so [value] means nothing. */
data class SettingValue(val key: SettingKey, val value: String?, val hidden: Boolean = false)

/** Android's settings database, plus Shizuku for the parts that are off limits to normal apps. */
class AndroidSettings(
    private val context: Context,
    private val shizuku: ShizukuShell,
) : SettingsGateway {
    private val resolver = context.contentResolver
    private val audio = context.getSystemService(AudioManager::class.java)

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    override suspend fun read(key: SettingKey): ReadResult = withContext(Dispatchers.IO) {
        if (key.table == SettingTable.DEVICE) return@withContext readDevice(key)
        val hidden = mayBeHidden(key)
        if (hidden && shizuku.isReady) readWithShell(key)?.let { return@withContext it }
        try {
            val value = readDirect(key)
            // The stand-in is always "0", so any other answer has to be the real one.
            ReadResult.Value(value, trusted = !(hidden && value == "0"))
        } catch (error: SecurityException) {
            readWithShell(key) ?: ReadResult.Failed(Problem.UNREADABLE, error.message)
        } catch (error: RuntimeException) {
            ReadResult.Failed(Problem.UNREADABLE, error.message)
        }
    }

    private fun mayBeHidden(key: SettingKey): Boolean = Build.VERSION.SDK_INT >= HIDES_DEBUGGING_SINCE && key in Keys.HIDDEN_FROM_APPS

    override suspend fun write(key: SettingKey, value: String?): WriteResult = withContext(Dispatchers.IO) {
        if (key.table == SettingTable.DEVICE) return@withContext writeDevice(key, value)
        val before = read(key)
        val direct = writeDirect(key, value)
        val written = if (direct is WriteResult.Failed) writeWithShell(key, value) ?: direct else direct
        if (written is WriteResult.Failed) return@withContext written

        // Android accepts some writes and then ignores them.
        val after = read(key)
        if (after is ReadResult.Value && after.trusted && !sameValue(after.value, value) &&
            before is ReadResult.Value && after.value == before.value
        ) {
            WriteResult.Failed(Problem.REJECTED, after.value)
        } else {
            WriteResult.Ok
        }
    }

    private fun sameValue(a: String?, b: String?): Boolean =
        a == b || (a?.toDoubleOrNull() != null && a.toDoubleOrNull() == b?.toDoubleOrNull())

    private fun readDirect(key: SettingKey): String? = when (key.table) {
        SettingTable.SYSTEM -> Settings.System.getString(resolver, key.name)
        SettingTable.SECURE -> Settings.Secure.getString(resolver, key.name)
        SettingTable.GLOBAL -> Settings.Global.getString(resolver, key.name)
        SettingTable.DEVICE -> null
    }

    private suspend fun readWithShell(key: SettingKey): ReadResult? {
        val result = shizuku.run("/system/bin/settings", "get", key.table.cli, key.name) ?: return null
        return if (result.ok) ReadResult.Value(result.output.takeUnless { it == "null" }) else null
    }

    private fun writeDirect(key: SettingKey, value: String?): WriteResult {
        val allowed = hasPermission() || (key.table == SettingTable.SYSTEM && Settings.System.canWrite(context))
        if (!allowed) return WriteResult.Failed(Problem.NO_PERMISSION)
        return try {
            val accepted = if (value == null) {
                resolver.delete(uriFor(key), null, null) > 0 || readDirect(key) == null
            } else {
                when (key.table) {
                    SettingTable.SYSTEM -> Settings.System.putString(resolver, key.name, value)
                    SettingTable.SECURE -> Settings.Secure.putString(resolver, key.name, value)
                    SettingTable.GLOBAL -> Settings.Global.putString(resolver, key.name, value)
                    SettingTable.DEVICE -> false
                }
            }
            if (accepted) WriteResult.Ok else WriteResult.Failed(Problem.REJECTED)
        } catch (error: SecurityException) {
            WriteResult.Failed(Problem.NEEDS_SHIZUKU, error.message)
        } catch (error: IllegalArgumentException) {
            // "You cannot change private secure settings": Android's answer for its own private keys.
            WriteResult.Failed(Problem.NEEDS_SHIZUKU, error.message)
        } catch (error: RuntimeException) {
            WriteResult.Failed(Problem.REJECTED, error.message)
        }
    }

    private suspend fun writeWithShell(key: SettingKey, value: String?): WriteResult? {
        val result = if (value == null) {
            shizuku.run("/system/bin/settings", "delete", key.table.cli, key.name)
        } else {
            shizuku.run("/system/bin/settings", "put", key.table.cli, key.name, value)
        } ?: return null
        return if (result.ok) WriteResult.Ok else WriteResult.Failed(Problem.REJECTED, result.output.lineSequence().firstOrNull())
    }

    private fun readDevice(key: SettingKey): ReadResult {
        if (key != Keys.MEDIA_VOLUME) return ReadResult.Failed(Problem.UNKNOWN_KEY)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ReadResult.Value((audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt().toString())
    }

    private fun writeDevice(key: SettingKey, value: String?): WriteResult {
        if (key != Keys.MEDIA_VOLUME) return WriteResult.Failed(Problem.UNKNOWN_KEY)
        val percent = value?.toIntOrNull()?.coerceIn(0, 100) ?: return WriteResult.Failed(Problem.REJECTED)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent / 100f * max).roundToInt(), 0)
            WriteResult.Ok
        } catch (error: SecurityException) {
            WriteResult.Failed(Problem.REJECTED, error.message)
        }
    }

    fun uriFor(key: SettingKey): Uri = when (key.table) {
        SettingTable.SYSTEM -> Settings.System.getUriFor(key.name)
        SettingTable.SECURE -> Settings.Secure.getUriFor(key.name)
        SettingTable.GLOBAL, SettingTable.DEVICE -> Settings.Global.getUriFor(key.name)
    }

    /** Every key Android lets AppSet see in [table]. */
    suspend fun list(table: SettingTable): List<SettingValue> = withContext(Dispatchers.IO) {
        if (table == SettingTable.DEVICE) return@withContext listOf(SettingValue(Keys.MEDIA_VOLUME, valueOf(Keys.MEDIA_VOLUME)))
        val listed = shizuku.run("/system/bin/settings", "list", table.cli)?.takeIf(ShellResult::ok)?.let { result ->
            result.output.lineSequence()
                .filter { '=' in it }
                .map { SettingValue(SettingKey(table, it.substringBefore('=')), it.substringAfter('=')) }
                .toList()
        }
        val rows = listed ?: queryTable(table).map { if (mayBeHidden(it.key) && it.value == "0") it.copy(hidden = true) else it }
        rows.distinctBy { it.key }.sortedBy { it.key.name }
    }

    suspend fun valueOf(key: SettingKey): String? = (read(key) as? ReadResult.Value)?.value

    suspend fun current(key: SettingKey): SettingValue {
        val result = read(key) as? ReadResult.Value
        return SettingValue(key, result?.value, hidden = result?.trusted == false)
    }

    private fun queryTable(table: SettingTable): List<SettingValue> {
        val uri = when (table) {
            SettingTable.SYSTEM -> Settings.System.CONTENT_URI
            SettingTable.SECURE -> Settings.Secure.CONTENT_URI
            else -> Settings.Global.CONTENT_URI
        }
        return try {
            resolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(0) ?: continue
                        add(SettingValue(SettingKey(table, name), cursor.getString(1)))
                    }
                }
            }.orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    companion object {
        const val HIDES_DEBUGGING_SINCE = 37
    }
}
