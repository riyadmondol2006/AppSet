package com.riyadm.appset.core

import kotlinx.serialization.Serializable

/** Where a value lives. [DEVICE] is for things Android keeps outside the settings database. */
@Serializable
enum class SettingTable(val cli: String) {
    SYSTEM("system"),
    SECURE("secure"),
    GLOBAL("global"),
    DEVICE("device"),
}

@Serializable
data class SettingKey(val table: SettingTable, val name: String) {
    override fun toString(): String = "${table.cli}/$name"
}

/** What a setting goes back to when the app closes. */
@Serializable
sealed interface AfterUse {
    /** Whatever the value was right before AppSet changed it. */
    @Serializable
    data object Original : AfterUse

    /** Always this value, no matter what it was before. */
    @Serializable
    data class Fixed(val value: String) : AfterUse
}

@Serializable
data class Rule(
    val id: String,
    val key: SettingKey,
    val label: String,
    val value: String,
    val after: AfterUse = AfterUse.Original,
    val enabled: Boolean = true,
)

@Serializable
data class Profile(
    val packageName: String,
    val label: String = "",
    val rules: List<Rule> = emptyList(),
    /** Apply by itself whenever the app comes to the front, however it was opened. */
    val automatic: Boolean = false,
    /** When false the values stay until the user restores them. */
    val restoreOnLeave: Boolean = true,
    /** Overrides the global grace period when set. */
    val graceMillis: Long? = null,
    /** How long to wait between applying the settings and opening the app from AppSet. */
    val launchDelayMillis: Long = 0,
    /** Force stop the app first, so it cannot reuse what it saw earlier. Needs Shizuku. */
    val restartBeforeLaunch: Boolean = false,
    /** 0 = running, [Pause.UNTIL_RESUMED] = until resumed, otherwise a wall-clock deadline. */
    val pausedUntil: Long = 0,
    val updatedAt: Long = 0,
) {
    val enabledRules: List<Rule> get() = rules.filter(Rule::enabled)

    fun isArmed(now: Long): Boolean =
        automatic && enabledRules.isNotEmpty() && !Pause.isPaused(pausedUntil, now)
}

object Pause {
    const val NONE = 0L
    const val UNTIL_RESUMED = Long.MAX_VALUE

    fun isPaused(pausedUntil: Long, now: Long): Boolean = pausedUntil > now
}

@Serializable
enum class Trigger { AUTOMATIC, LAUNCHED, SWITCH }

/**
 * A profile that is applied right now. The rules are copied in, so editing or deleting the profile
 * half way through can never make AppSet forget what it has to put back.
 */
@Serializable
data class Session(
    val packageName: String,
    val label: String,
    val trigger: Trigger,
    val restoreOnLeave: Boolean,
    /** Stays until told otherwise, whatever the profile says. */
    val manual: Boolean = false,
    val graceMillis: Long? = null,
    val startedAt: Long,
    val rules: List<Rule>,
)

/** One setting AppSet has changed and still has to put back. */
@Serializable
data class HeldSetting(
    val key: SettingKey,
    val label: String,
    /** The value from before AppSet touched it. Null means the key did not exist. */
    val original: String?,
    val applied: String,
    val after: AfterUse = AfterUse.Original,
    val since: Long,
    /** Set when putting it back failed, so it can be retried and shown to the user. */
    val stuck: Problem? = null,
) {
    val restoreTo: String?
        get() = when (after) {
            AfterUse.Original -> original
            is AfterUse.Fixed -> after.value
        }
}

/** The user's Developer options as they were while the menu was still switched on. */
@Serializable
data class DeveloperSnapshot(
    val takenAt: Long,
    val values: List<Entry>,
) {
    @Serializable
    data class Entry(val key: SettingKey, val value: String?)

    fun sameValuesAs(other: DeveloperSnapshot): Boolean = values.toSet() == other.values.toSet()
}

/**
 * Everything needed to undo what AppSet did, even after a crash or a reboot. It is written to disk
 * before the first setting is touched.
 */
@Serializable
data class Ledger(
    val sessions: List<Session> = emptyList(),
    val held: List<HeldSetting> = emptyList(),
    /** Newest first. The first one is the one being defended while [guarding] is true. */
    val developerSnapshots: List<DeveloperSnapshot> = emptyList(),
    val guarding: Boolean = false,
    /** What the menu itself goes back to. Kept here because a wipe changes it as well. */
    val developerOriginal: String? = null,
    /** When Android was last caught wiping the options that are being guarded. 0 means never. */
    val wipedAt: Long = 0,
    /** After this moment a difference in the Developer options is taken to be the user's own change. */
    val guardEndsAt: Long = 0,
) {
    val isIdle: Boolean get() = sessions.isEmpty() && held.isEmpty()

    /** Whether something still has to go back although no app needs it any more. */
    val isUnsettled: Boolean
        get() {
            val wanted = sessions.flatMapTo(HashSet()) { session -> session.rules.map(Rule::key) }
            return held.any { it.stuck != null || it.key !in wanted }
        }

    fun session(packageName: String): Session? = sessions.firstOrNull { it.packageName == packageName }

    fun held(key: SettingKey): HeldSetting? = held.firstOrNull { it.key == key }
}

@Serializable
enum class Problem { NO_PERMISSION, NEEDS_SHIZUKU, UNKNOWN_KEY, REJECTED, UNREADABLE, NOT_SAVED }

data class SettingProblem(val key: SettingKey, val label: String, val problem: Problem, val detail: String? = null)
