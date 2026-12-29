package com.riyadm.appset.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.UUID

/** The file format behind Export and Import. */
@Serializable
data class Backup(
    val app: String = APP,
    val format: Int = FORMAT,
    val createdAt: Long = 0,
    val profiles: List<Profile> = emptyList(),
) {
    companion object {
        const val APP = "appset"
        const val FORMAT = 1
    }
}

sealed interface BackupResult {
    data class Ok(val backup: Backup, val skipped: Int) : BackupResult
    data object NotABackup : BackupResult
    data object TooNew : BackupResult
}

object BackupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun encode(profiles: List<Profile>, now: Long): String =
        json.encodeToString(Backup.serializer(), Backup(createdAt = now, profiles = profiles.map { it.copy(pausedUntil = 0) }))

    fun decode(text: String): BackupResult {
        val backup = try {
            json.decodeFromString(Backup.serializer(), text)
        } catch (_: SerializationException) {
            return BackupResult.NotABackup
        } catch (_: IllegalArgumentException) {
            return BackupResult.NotABackup
        }
        if (backup.app != Backup.APP) return BackupResult.NotABackup
        if (backup.format > Backup.FORMAT) return BackupResult.TooNew

        var skipped = 0
        val profiles = backup.profiles.mapNotNull { profile ->
            if (!Validation.isPackageName(profile.packageName)) {
                skipped += profile.rules.size.coerceAtLeast(1)
                return@mapNotNull null
            }
            // Ids only have to be unique here, so files from elsewhere always get new ones.
            val rules = profile.rules.filter { Validation.isKeyName(it.key.name) }
                .distinctBy(Rule::key)
                .map { it.copy(id = UUID.randomUUID().toString(), label = it.label.take(Validation.MAX_LABEL)) }
            skipped += profile.rules.size - rules.size
            profile.copy(
                label = profile.label.take(Validation.MAX_LABEL),
                rules = rules,
                pausedUntil = 0,
                graceMillis = profile.graceMillis?.coerceIn(0, Validation.MAX_GRACE_MILLIS),
                launchDelayMillis = profile.launchDelayMillis.coerceIn(0, Validation.MAX_LAUNCH_DELAY_MILLIS),
            )
        }.distinctBy(Profile::packageName)
        return BackupResult.Ok(backup.copy(profiles = profiles), skipped)
    }
}

object Validation {
    const val MAX_GRACE_MILLIS = 60 * 60 * 1000L
    const val MAX_LAUNCH_DELAY_MILLIS = 30_000L
    const val MAX_LABEL = 100

    /** Settings that can weaken the phone when they come from someone else's file. */
    fun isSensitive(key: SettingKey): Boolean =
        key in Keys.HIDDEN_FROM_APPS || key == Keys.WIRELESS_DEBUGGING || key == Keys.ACCESSIBILITY_SERVICES ||
            sensitiveWords.any { it in key.name.lowercase() }

    private val sensitiveWords = listOf(
        "proxy", "input_method", "notification_listener", "assistant", "voice_interaction", "autofill_service",
        "credential_service", "verifier", "install", "device_provisioned", "lock", "trust", "vpn", "private_dns",
    )

    private val keyName = Regex("""[A-Za-z0-9_.:\-/]{1,200}""")
    private val packageName = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)*""")

    fun isKeyName(name: String): Boolean = keyName.matches(name)

    fun isPackageName(name: String): Boolean = name.length <= 255 && packageName.matches(name)
}
