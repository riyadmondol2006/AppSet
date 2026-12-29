package com.riyadm.appset.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** What a call to the engine actually did. */
data class EngineReport(
    val applied: List<SettingKey> = emptyList(),
    val restored: List<SettingKey> = emptyList(),
    val repaired: List<SettingKey> = emptyList(),
    /** Settings the app asked for that could not be changed. */
    val problems: List<SettingProblem> = emptyList(),
    /** Settings that could not be put back. Not the fault of the app being opened. */
    val restoreProblems: List<SettingProblem> = emptyList(),
    /** True when there was nothing switched on in the profile. */
    val empty: Boolean = false,
    /** True when Android turned out to have reset the Developer options. */
    val wiped: Boolean = false,
) {
    val succeeded: Boolean get() = !empty && problems.isEmpty()
    val didNothing: Boolean
        get() = applied.isEmpty() && restored.isEmpty() && repaired.isEmpty() && problems.isEmpty() && restoreProblems.isEmpty()
}

/**
 * Keeps the device in the state the open apps ask for, and puts it back afterwards.
 *
 * It works by comparison rather than by replaying steps: the running sessions say which values are
 * wanted, the ledger says which ones AppSet already holds, and only the difference is written. Two
 * banking apps that both hide Developer options can therefore hand over to each other without the
 * setting flickering back on in between.
 *
 * The original value of a setting is recorded once, on disk, before it is first changed, and is
 * never replaced while AppSet holds the setting.
 */
class SessionEngine(
    private val gateway: SettingsGateway,
    private val store: LedgerStore,
    /** Stand-in originals for values Android refuses to reveal. */
    private val assumedOriginal: suspend (SettingKey) -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val repairTimes = HashMap<SettingKey, ArrayDeque<Long>>()

    suspend fun ledger(): Ledger = mutex.withLock { store.load() }

    /**
     * Applies [profile], or brings it up to date if it is already applied.
     *
     * @param manual keep the values until told otherwise, whatever the profile says.
     * @param reassert also rewrite values that were changed by hand since they were applied.
     */
    suspend fun apply(profile: Profile, trigger: Trigger, manual: Boolean = false, reassert: Boolean = false): EngineReport = mutex.withLock {
        val rules = profile.enabledRules.distinctBy(Rule::key)
        if (rules.isEmpty()) return@withLock EngineReport(empty = true)

        val ledger = store.load()
        val previous = ledger.session(profile.packageName)
        val staysManual = manual || previous?.manual == true
        val session = Session(
            packageName = profile.packageName,
            label = profile.label.ifBlank { profile.packageName },
            trigger = previous?.trigger ?: trigger,
            restoreOnLeave = !staysManual && profile.restoreOnLeave,
            manual = staysManual,
            graceMillis = profile.graceMillis,
            startedAt = previous?.startedAt ?: now(),
            rules = rules,
        )
        // The most recent app goes last, so it wins when two apps want different values.
        val sessions = ledger.sessions.filterNot { it.packageName == profile.packageName } + session
        reconcile(ledger, sessions, if (reassert) rules.mapTo(HashSet(), Rule::key) else emptySet())
    }

    /** Ends the session of one app and puts back whatever no other session still needs. */
    suspend fun release(packageName: String): EngineReport = releaseWhere { it.packageName == packageName }

    /** Ends every session that matches. Also retries settings that could not be put back earlier. */
    suspend fun releaseWhere(matches: (Session) -> Boolean): EngineReport = mutex.withLock {
        val ledger = store.load()
        reconcile(ledger, ledger.sessions.filterNot(matches))
    }

    suspend fun releaseAll(): EngineReport = releaseWhere { true }

    /**
     * Puts back everything no running session needs. That covers earlier failures as well as an
     * earlier run that was cut off half way through.
     */
    suspend fun settle(): EngineReport = mutex.withLock {
        val ledger = store.load()
        if (ledger.isUnsettled) reconcile(ledger, ledger.sessions) else EngineReport()
    }

    /** The keys worth watching right now. */
    fun watchedKeys(ledger: Ledger): Set<SettingKey> = buildSet {
        ledger.held.map(HeldSetting::key).filterTo(this, Keys::isDefended)
        if (ledger.guarding) {
            ledger.developerSnapshots.firstOrNull()?.values.orEmpty()
                .map { it.key }
                .filterNotTo(this) { it in DeveloperOptions.repairedOnlyAtTheEnd }
        }
    }

    /**
     * Something other than AppSet changed [keys]. Puts back what a session depends on, and undoes
     * the damage when Android has just wiped the Developer options.
     *
     * Gives up on a key that keeps being changed, so AppSet never ends up in a tug of war.
     */
    suspend fun onOutsideChanges(keys: Set<SettingKey>): EngineReport = mutex.withLock {
        val ledger = store.load()
        val wanted = ledger.sessions.flatMapTo(HashSet()) { session -> session.rules.map(Rule::key) }
        val repaired = mutableListOf<SettingKey>()
        val problems = mutableListOf<SettingProblem>()
        for (key in keys) {
            val held = ledger.held(key) ?: continue
            if (key !in wanted || held.stuck != null || !Keys.isDefended(key)) continue
            val current = gateway.read(key) as? ReadResult.Value ?: continue
            if (!current.trusted || current.value == held.applied || !mayRepair(key)) continue
            when (val result = gateway.write(key, held.applied)) {
                WriteResult.Ok -> repaired += key
                is WriteResult.Failed -> problems += SettingProblem(key, held.label, result.problem, result.detail)
            }
        }
        if (!ledger.guarding || keys.all { ledger.held(it) != null }) return@withLock EngineReport(repaired = repaired, restoreProblems = problems)
        val report = repairDeveloperOptions(ledger, limited = true)
        if (report.wiped && !wasJustWiped(ledger)) trySave(ledger.copy(wipedAt = now()))
        report.copy(repaired = repaired + report.repaired, restoreProblems = problems + report.restoreProblems)
    }

    /**
     * Compares the Developer options with the copy taken before they were hidden and puts back what
     * a wipe took. Pass [last] on the final check to stop defending them.
     */
    suspend fun checkDeveloperOptions(last: Boolean): EngineReport = mutex.withLock {
        val ledger = store.load()
        // Hidden again in the meantime: that session now owns the snapshot.
        if (!ledger.guarding || isHidden(ledger)) return@withLock EngineReport()
        // When AppSet was not running at the time the check was due, any difference is the user's doing.
        val overdue = now() > ledger.guardEndsAt
        val report = if (overdue) EngineReport() else repairDeveloperOptions(ledger)
        if (last || overdue) {
            disarmTripwires(ledger)
            store.save(ledger.copy(guarding = false, wipedAt = 0))
        } else if (report.wiped && !wasJustWiped(ledger)) {
            trySave(ledger.copy(wipedAt = now()))
        }
        report
    }

    /** Saves the current Developer options without hiding anything. Null when they are switched off. */
    suspend fun snapshotDeveloperOptions(): DeveloperSnapshot? = mutex.withLock {
        val ledger = store.load()
        val snapshot = takeSnapshot(ledger) ?: return@withLock null
        store.save(ledger.withSnapshot(snapshot))
        snapshot
    }

    /** Puts a saved copy of the Developer options back on request. */
    suspend fun restoreDeveloperOptions(snapshot: DeveloperSnapshot): EngineReport = mutex.withLock {
        val ledger = store.load()
        val restored = mutableListOf<SettingKey>()
        val problems = mutableListOf<SettingProblem>()
        for (entry in snapshot.values) {
            if (ledger.held(entry.key) == null && differs(entry)) putBack(entry, restored, problems)
        }
        EngineReport(restored = restored, restoreProblems = problems)
    }

    private suspend fun reconcile(before: Ledger, sessions: List<Session>, reassert: Set<SettingKey> = emptySet()): EngineReport {
        val wanted = LinkedHashMap<SettingKey, Rule>()
        for (session in sessions) for (rule in session.rules) wanted[rule.key] = rule

        val held = before.held.associateByTo(LinkedHashMap()) { it.key }
        val problems = mutableListOf<SettingProblem>()
        val restoreProblems = mutableListOf<SettingProblem>()
        val applied = mutableListOf<SettingKey>()
        val restored = mutableListOf<SettingKey>()

        // 1. Note the originals of everything that is about to change for the first time.
        val toApply = mutableListOf<Rule>()
        for (rule in wanted.values) {
            val existing = held[rule.key]
            if (existing != null) {
                val drifted = rule.key in reassert && (gateway.read(rule.key) as? ReadResult.Value)?.value != rule.value
                if (existing.applied != rule.value || existing.stuck != null || drifted) toApply += rule
                held[rule.key] = existing.copy(label = rule.label, applied = rule.value, after = rule.after, stuck = null)
                continue
            }
            when (val current = gateway.read(rule.key)) {
                is ReadResult.Failed -> problems += SettingProblem(rule.key, rule.label, current.problem, current.detail)
                is ReadResult.Value -> {
                    held[rule.key] = HeldSetting(
                        key = rule.key,
                        label = rule.label,
                        original = originalOf(rule.key, current, before),
                        applied = rule.value,
                        after = rule.after,
                        since = now(),
                    )
                    toApply += rule
                }
            }
        }

        // 2. Copy the Developer options while they are still intact.
        val hiding = held[Keys.DEVELOPER_OPTIONS]?.takeIf { it.applied == "0" && Keys.DEVELOPER_OPTIONS in wanted && !isHidden(before) }
        var ledger = before.copy(sessions = sessions, held = held.values.toList())
        if (hiding != null && !before.guarding) {
            // Still guarding means an earlier copy has not been confirmed yet. That one is the good
            // one: what is on the device now may already be wiped.
            takeSnapshot(ledger)?.let { ledger = ledger.withSnapshot(it).copy(guarding = true, developerOriginal = hiding.restoreTo, wipedAt = 0) }
        }

        // 3. Write all of that down before touching anything. Without that record nothing new may be
        // changed, but putting things back must still go ahead.
        if (!trySave(ledger)) {
            for (rule in toApply.filter { before.held(it.key) == null }) {
                problems += SettingProblem(rule.key, rule.label, Problem.NOT_SAVED)
                held.remove(rule.key)
                toApply.remove(rule)
            }
            ledger = ledger.copy(guarding = before.guarding, developerSnapshots = before.developerSnapshots)
        }

        // 4. Apply first: the app that just opened may be checking already.
        for (rule in toApply.sortedBy { Keys.applyRank(it.key) }) {
            when (val result = gateway.write(rule.key, rule.value)) {
                WriteResult.Ok -> applied += rule.key
                is WriteResult.Failed -> {
                    val previous = before.held(rule.key)
                    val current = gateway.read(rule.key)
                    val value = (current as? ReadResult.Value)?.takeIf { it.trusted }
                    when {
                        // The answer got lost on the way, but the write did arrive.
                        value != null && value.value == rule.value -> applied += rule.key
                        previous != null -> {
                            held[rule.key] = previous
                            problems += SettingProblem(rule.key, rule.label, result.problem, result.detail)
                        }
                        else -> {
                            // Only forget the original when it is certain that nothing changed.
                            if (value == null || value.value == held[rule.key]?.original) held.remove(rule.key)
                            problems += SettingProblem(rule.key, rule.label, result.problem, result.detail)
                        }
                    }
                }
            }
        }
        var repair = EngineReport()
        if (hiding != null && ledger.guarding && Keys.DEVELOPER_OPTIONS in applied) {
            // Hidden again while a wipe may still be going on: look for proof before clearing it away.
            if (before.guarding) repair = repairDeveloperOptions(ledger.copy(held = held.values.toList()))
            if (repair.wiped) ledger = ledger.copy(wipedAt = now())
            armTripwires(ledger)
        }

        // 5. Put back what nobody needs any more.
        val toRestore = held.values.filter { it.key !in wanted }.sortedBy { Keys.restoreRank(it.key) }
        for (setting in toRestore) {
            when (val result = restore(setting)) {
                WriteResult.Ok -> {
                    held.remove(setting.key)
                    restored += setting.key
                    ledger = ledger.withGuardedValue(setting.key, setting.restoreTo)
                }
                is WriteResult.Failed -> {
                    held[setting.key] = setting.copy(stuck = result.problem)
                    restoreProblems += SettingProblem(setting.key, setting.label, result.problem, result.detail)
                }
            }
        }
        val revealed = Keys.DEVELOPER_OPTIONS in restored
        if (revealed && ledger.guarding) {
            repair = repairDeveloperOptions(ledger.copy(held = held.values.toList()), atTheEnd = true)
            if (repair.wiped && !wasJustWiped(ledger)) ledger = ledger.copy(wipedAt = now())
        }

        // 6. Forget sessions that ended up changing nothing at all.
        val guarding = ledger.guarding && (before.guarding || revealed || held[Keys.DEVELOPER_OPTIONS]?.applied == "0")
        trySave(
            ledger.copy(
                sessions = sessions.filter { session -> session.rules.any { it.key in held } },
                held = held.values.toList(),
                guarding = guarding,
                guardEndsAt = if (revealed) now() + DeveloperOptions.GUARD_AFTER_RESTORE_MILLIS else ledger.guardEndsAt,
            ),
        )
        return EngineReport(applied, restored, repair.repaired, problems, restoreProblems + repair.restoreProblems, wiped = repair.wiped)
    }

    private suspend fun trySave(ledger: Ledger): Boolean = try {
        store.save(ledger)
        true
    } catch (_: IOException) {
        false
    }

    private fun wasJustWiped(ledger: Ledger): Boolean =
        ledger.wipedAt > 0 && now() - ledger.wipedAt < DeveloperOptions.WIPE_DURATION_MILLIS

    private fun isHidden(ledger: Ledger): Boolean = ledger.held(Keys.DEVELOPER_OPTIONS)?.applied == "0"

    /** What [key] was set to by the user, as opposed to what it happens to be this second. */
    private suspend fun originalOf(key: SettingKey, current: ReadResult.Value, ledger: Ledger): String? {
        if (ledger.guarding && (isHidden(ledger) || now() <= ledger.guardEndsAt)) {
            // Android may have wiped this a moment ago. The copy was made while the menu was on.
            if (key == Keys.DEVELOPER_OPTIONS) return ledger.developerOriginal
            ledger.developerSnapshots.firstOrNull()?.values?.firstOrNull { it.key == key }?.let { return it.value }
        }
        return if (current.trusted) current.value else assumedOriginal(key) ?: current.value
    }

    private suspend fun restore(setting: HeldSetting): WriteResult {
        val current = gateway.read(setting.key)
        if (current is ReadResult.Value && current.trusted && current.value == setting.restoreTo) return WriteResult.Ok
        return gateway.write(setting.key, setting.restoreTo)
    }

    private suspend fun takeSnapshot(ledger: Ledger): DeveloperSnapshot? {
        val flag = gateway.read(Keys.DEVELOPER_OPTIONS) as? ReadResult.Value ?: return null
        // With the menu already off there is nothing of the user's left to protect.
        if (flag.trusted && flag.value != "1") return null
        val entries = DeveloperOptions.guardedKeys.mapNotNull { key ->
            // A value AppSet itself is holding is not the user's: note what it will go back to.
            ledger.held(key)?.let { return@mapNotNull DeveloperSnapshot.Entry(key, it.restoreTo) }
            val current = gateway.read(key) as? ReadResult.Value ?: return@mapNotNull null
            val value = if (current.trusted) current.value else assumedOriginal(key) ?: return@mapNotNull null
            DeveloperSnapshot.Entry(key, value)
        }
        return DeveloperSnapshot(takenAt = now(), values = entries)
    }

    /** Tripwires are only usable where the user has not switched the option on. */
    private fun usableTripwires(ledger: Ledger): List<DeveloperSnapshot.Entry> =
        ledger.developerSnapshots.firstOrNull()?.values.orEmpty().filter {
            it.key in DeveloperOptions.tripwires && (it.value == null || it.value == "0") && ledger.held(it.key) == null
        }

    private suspend fun armTripwires(ledger: Ledger) {
        for (entry in usableTripwires(ledger)) if (valueOf(entry.key) != null) gateway.write(entry.key, null)
    }

    private suspend fun disarmTripwires(ledger: Ledger) {
        for (entry in usableTripwires(ledger)) if (entry.value != null && valueOf(entry.key) == null) gateway.write(entry.key, entry.value)
    }

    private suspend fun valueOf(key: SettingKey): String? = (gateway.read(key) as? ReadResult.Value)?.value

    /**
     * @param atTheEnd the menu has just been switched back on, so debugging is settled now as well.
     * @param limited leave keys alone that keep being changed.
     */
    private suspend fun repairDeveloperOptions(ledger: Ledger, atTheEnd: Boolean = false, limited: Boolean = false): EngineReport {
        val snapshot = ledger.developerSnapshots.firstOrNull() ?: return EngineReport()
        val hidden = isHidden(ledger)
        val excluded = ledger.held.mapTo(HashSet(), HeldSetting::key)
        val tripwires = usableTripwires(ledger).mapTo(HashSet()) { it.key }
        val different = snapshot.values.filter { it.key !in excluded && it.key !in tripwires && differs(it) }
        val wiped = wasJustWiped(ledger) ||
            if (tripwires.isNotEmpty()) tripwires.any { valueOf(it) != null } else different.size >= DeveloperOptions.WIPE_THRESHOLD

        val repaired = mutableListOf<SettingKey>()
        val problems = mutableListOf<SettingProblem>()
        if (wiped && !hidden && !atTheEnd) {
            // A reset that was still running can switch the menu off again after it was restored.
            val flag = gateway.read(Keys.DEVELOPER_OPTIONS)
            if (flag is ReadResult.Value && flag.value != ledger.developerOriginal &&
                gateway.write(Keys.DEVELOPER_OPTIONS, ledger.developerOriginal) == WriteResult.Ok
            ) {
                repaired += Keys.DEVELOPER_OPTIONS
            }
        }
        for (entry in different) {
            val justified = when {
                // Whether debugging should be on is settled when the menu comes back.
                hidden && entry.key in DeveloperOptions.repairedOnlyAtTheEnd -> false
                wiped -> true
                atTheEnd && ledger.wipedAt > 0 && entry.key in DeveloperOptions.repairedOnlyAtTheEnd -> true
                // While the menu is hidden nobody can reach the other options, except for Android
                // itself: opening the quick settings panel resets the ones that have a tile there.
                hidden || atTheEnd -> entry.key !in DeveloperOptions.alsoChangedByHand
                else -> false
            }
            if (justified && (!limited || mayRepair(entry.key))) putBack(entry, repaired, problems)
        }
        if (wiped || (atTheEnd && ledger.wipedAt > 0)) {
            // Android 17 hides these values, but after a wipe there is no doubt that they are off.
            for (entry in snapshot.values) {
                if (entry.value != "1" || entry.key in excluded || (hidden && entry.key in DeveloperOptions.repairedOnlyAtTheEnd)) continue
                if ((gateway.read(entry.key) as? ReadResult.Value)?.trusted == false) putBack(entry, repaired, problems)
            }
            tripwires.forEach { if (valueOf(it) != null) gateway.write(it, null) }
        }
        return EngineReport(repaired = repaired, restoreProblems = problems, wiped = wiped)
    }

    private suspend fun differs(entry: DeveloperSnapshot.Entry): Boolean {
        val current = gateway.read(entry.key) as? ReadResult.Value ?: return false
        return current.trusted && current.value != entry.value
    }

    private suspend fun putBack(
        entry: DeveloperSnapshot.Entry,
        done: MutableList<SettingKey>,
        problems: MutableList<SettingProblem>,
    ) {
        when (val result = gateway.write(entry.key, entry.value)) {
            WriteResult.Ok -> done += entry.key
            is WriteResult.Failed -> {
                // Going from "never set" to "off" changes nothing, so it is not worth a warning.
                val wasDefault = entry.value == null || entry.value == "0"
                if (!wasDefault) problems += SettingProblem(entry.key, entry.key.name, result.problem, result.detail)
            }
        }
    }

    private fun Ledger.withSnapshot(snapshot: DeveloperSnapshot): Ledger {
        val others = developerSnapshots.filterNot(snapshot::sameValuesAs)
        return copy(developerSnapshots = (listOf(snapshot) + others).take(DeveloperOptions.MAX_SNAPSHOTS))
    }

    private fun Ledger.withGuardedValue(key: SettingKey, value: String?): Ledger {
        val current = developerSnapshots.firstOrNull()?.takeIf { guarding } ?: return this
        if (current.values.none { it.key == key && it.value != value }) return this
        val updated = current.copy(values = current.values.map { if (it.key == key) it.copy(value = value) else it })
        return copy(developerSnapshots = listOf(updated) + developerSnapshots.drop(1))
    }

    private fun mayRepair(key: SettingKey): Boolean {
        val time = now()
        val times = repairTimes.getOrPut(key) { ArrayDeque() }
        while (times.isNotEmpty() && time - times.first() > REPAIR_WINDOW_MILLIS) times.removeFirst()
        if (times.size >= MAX_REPAIRS_PER_WINDOW) return false
        times.addLast(time)
        return true
    }

    companion object {
        const val REPAIR_WINDOW_MILLIS = 60_000L
        const val MAX_REPAIRS_PER_WINDOW = 5
    }
}
