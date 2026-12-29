package com.riyadm.appset.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.riyadm.appset.R
import com.riyadm.appset.core.DeveloperOptions
import com.riyadm.appset.core.EngineReport
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.Ledger
import com.riyadm.appset.core.Pause
import com.riyadm.appset.core.Profile
import com.riyadm.appset.core.ReadResult
import com.riyadm.appset.core.Rule
import com.riyadm.appset.core.Session
import com.riyadm.appset.core.SessionEngine
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingProblem
import com.riyadm.appset.core.Trigger
import com.riyadm.appset.data.HistoryEntry
import com.riyadm.appset.data.HistoryKind
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.data.Profiles
import com.riyadm.appset.data.Stores
import com.riyadm.appset.data.now
import com.riyadm.appset.detect.ForegroundTracker
import com.riyadm.appset.detect.UsagePoller
import com.riyadm.appset.system.Access
import com.riyadm.appset.system.AndroidSettings
import com.riyadm.appset.system.KeyWatcher
import com.riyadm.appset.system.SettingsMonitor
import com.riyadm.appset.system.ShizukuShell
import com.riyadm.appset.system.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Decides when profiles are applied and when things go back.
 *
 * Everything that can change the device goes through one queue and is handled one at a time. App
 * switches, timers, notification buttons and tiles can all fire together, and this is what keeps
 * them from stepping on each other.
 */
class Coordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val stores: Stores,
    private val settings: AndroidSettings,
    private val shizuku: ShizukuShell,
    private val access: Access,
    private val tracker: ForegroundTracker,
    private val poller: UsagePoller,
    private val monitor: SettingsMonitor,
    private val notifier: Notifier,
) {
    private val engine = SessionEngine(
        gateway = settings,
        store = stores.ledgerStore,
        assumedOriginal = { key ->
            val prefs = stores.prefs.data.now()
            when (key) {
                Keys.DEVELOPER_OPTIONS -> if (prefs.developerOptionsNormallyOn) "1" else "0"
                Keys.USB_DEBUGGING -> if (prefs.usbDebuggingNormallyOn) "1" else "0"
                else -> null
            }
        },
    )

    private val _ledger = MutableStateFlow(Ledger())
    val ledger: StateFlow<Ledger> = _ledger.asStateFlow()

    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val leaving = HashMap<String, Job>()

    /** Collected from the observer thread, everything else here belongs to the queue. */
    private val changed = HashSet<SettingKey>()

    /** Apps started from AppSet that have not shown up in front yet, with the time limit for that. */
    private val awaitingFirstScreen = HashMap<String, Job>()

    private var recheck: Job? = null
    private var resume: Job? = null
    private var prefs = Prefs()
    private var profiles = Profiles()
    private var timedPause = false
    private val keyWatcher = KeyWatcher(context.contentResolver, settings, ::onKeyChanged)

    /** Whether a background service is needed, and why. */
    data class ServiceNeed(val session: Boolean, val polling: Boolean, val monitor: Boolean) {
        val any: Boolean get() = session || polling || monitor
    }

    /** Null until AppSet has found out where it left off. */
    private val _serviceNeed = MutableStateFlow<ServiceNeed?>(null)
    val serviceNeed: StateFlow<ServiceNeed?> = _serviceNeed.asStateFlow()

    fun start() {
        scope.launch {
            for (task in queue) {
                try {
                    task()
                } catch (_: CancellationException) {
                    // A cancelled task must not take the queue down with it.
                    currentCoroutineContext().ensureActive()
                } catch (error: Exception) {
                    Log.e("AppSet", "Task failed", error)
                }
            }
        }
        submit { recover() }

        scope.launch {
            combine(stores.prefs.data, stores.profiles.data, ::Pair).distinctUntilChanged().collect { (newPrefs, newProfiles) ->
                submit { onConfigurationChanged(newPrefs, newProfiles) }
            }
        }
        tracker.onUnsure = { packageName ->
            // Usage access knows for certain. Without it the next real screen settles the matter,
            // except for apps the user set up, which are worth a guess.
            scope.launch {
                delay(UNSURE_DELAY_MILLIS)
                if (access.state.value.usage) {
                    poller.current()?.let(tracker::confirm)
                } else if (packageName in tracker.targets) {
                    tracker.confirm(packageName)
                }
            }
        }
        scope.launch { tracker.front.collect { front -> submit { onFrontChanged(front) } } }
        scope.launch {
            combine(tracker.watcherConnected, tracker.pollingUsage) { watcher, polling -> watcher || polling }
                .distinctUntilChanged().drop(1).collect { tracking -> submit { if (!tracking) onTrackingLost() else refresh() } }
        }
        scope.launch { monitor.running.collect { submit { refresh() } } }
        scope.launch { tracker.watcherConnected.drop(1).collect { submit { refresh() } } }
        scope.launch {
            access.state.collect {
                // A setting that was refused for lack of permission may go through now.
                submit { settle() }
            }
        }
        scope.launch {
            shizuku.state.collect { state -> if (state == ShizukuState.READY) submit { settle() } }
        }
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_SCREEN_OFF) submit { onScreenOff() } else submit { onScreenOn() }
                }
            },
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    // --- What the rest of the app can ask for ---------------------------------------------------

    /**
     * Applies [profile] because the user is opening the app through AppSet.
     *
     * @param manual keep it until the user restores, because AppSet will not notice them leaving.
     */
    suspend fun launch(profile: Profile, manual: Boolean = false): EngineReport = call {
        val name = profile.packageName
        leaving.remove(name)?.cancel()
        awaitingFirstScreen.remove(name)?.cancel()
        awaitingFirstScreen[name] = scope.launch {
            delay(profile.launchDelayMillis + FIRST_SCREEN_MILLIS)
            submit {
                awaitingFirstScreen.remove(name)
                if (tracker.isTracking && tracker.front.value != name) releaseIfLeft(name)
            }
        }
        applyProfile(profile, Trigger.LAUNCHED, manual, reassert = true)
    }

    /** Applies [profile] on behalf of another app, until it says otherwise. */
    suspend fun applyForAutomation(profile: Profile): EngineReport = call { applyProfile(profile, Trigger.LAUNCHED, manual = true, reassert = true) }

    suspend fun restore(packageName: String): EngineReport = call { releaseSession(packageName) }

    /** Puts back what apps have changed. The Developer options tile has its own switch. */
    suspend fun restoreAll(includingTile: Boolean = false): EngineReport = call {
        leaving.values.forEach(Job::cancel)
        leaving.clear()
        awaitingFirstScreen.values.forEach(Job::cancel)
        awaitingFirstScreen.clear()
        val sessions = _ledger.value.sessions.filter { includingTile || it.trigger != Trigger.SWITCH }
        val names = sessions.mapTo(HashSet(), Session::packageName)
        finish(engine.releaseWhere { it.packageName in names }, sessions.singleOrNull(), sessions)
    }

    /** Has another go at whatever failed, without disturbing what works. */
    suspend fun retry() = call {
        settle()
        for (session in _ledger.value.sessions) {
            if (session.trigger == Trigger.SWITCH) continue
            profiles[session.packageName]?.let { applyProfile(it, session.trigger, reassert = true) }
        }
        tracker.front.value?.let { if (_ledger.value.session(it) == null) onFrontChanged(it) }
    }

    /** Called whenever AppSet is opened, in case Android refused to start the service earlier. */
    fun wake() = submit { refresh() }

    /** Stops applying profiles for [millis], or until resumed when null, and puts everything back now. */
    suspend fun pause(millis: Long?, packageName: String? = null) {
        val until = millis?.let { System.currentTimeMillis() + it } ?: Pause.UNTIL_RESUMED
        if (packageName == null) {
            stores.prefs.updateData { it.copy(pausedUntil = until) }
            restoreAll()
        } else {
            stores.profiles.updateData { all -> Profiles(all.items.map { if (it.packageName == packageName) it.copy(pausedUntil = until) else it }) }
            restore(packageName)
        }
    }

    suspend fun resume(packageName: String? = null) {
        if (packageName == null) {
            stores.prefs.updateData { it.copy(pausedUntil = Pause.NONE) }
        } else {
            stores.profiles.updateData { all -> Profiles(all.items.map { if (it.packageName == packageName) it.copy(pausedUntil = Pause.NONE) else it }) }
        }
    }

    /** Whether the Developer options menu can be reached right now, as far as AppSet can tell. */
    suspend fun isDeveloperMenuVisible(): Boolean {
        _ledger.value.held(Keys.DEVELOPER_OPTIONS)?.let { return it.applied == "1" }
        val flag = settings.read(Keys.DEVELOPER_OPTIONS) as? ReadResult.Value ?: return false
        return if (flag.trusted) flag.value == "1" else stores.prefs.data.now().developerOptionsNormallyOn
    }

    /** The Developer options tile: hides the menu until it is tapped again, without losing anything in it. */
    suspend fun toggleDeveloperOptions() = call {
        val holders = _ledger.value.sessions.filter { session -> session.rules.any { it.key == Keys.DEVELOPER_OPTIONS && it.value == "0" } }
        when {
            holders.isNotEmpty() -> holders.forEach { releaseSession(it.packageName) }
            isDeveloperMenuVisible() -> {
                val rule = Rule(DEVELOPER_SWITCH, Keys.DEVELOPER_OPTIONS, context.getString(R.string.catalog_developer_options), "0")
                applyProfile(Profile(DEVELOPER_SWITCH, context.getString(R.string.tile_developer), listOf(rule)), Trigger.SWITCH, manual = true)
            }
            // The menu was off all along, so there is nothing to put back: just switch it on.
            else -> settings.write(Keys.DEVELOPER_OPTIONS, "1")
        }
        refresh()
    }

    suspend fun snapshotDeveloperOptions() = call { engine.snapshotDeveloperOptions().also { refresh() } }

    suspend fun restoreDeveloperOptions(index: Int): EngineReport = call {
        val snapshot = _ledger.value.developerSnapshots.getOrNull(index) ?: return@call EngineReport()
        engine.restoreDeveloperOptions(snapshot)
    }

    /** Whatever was applied before the phone went off has nothing to do with what is open now. */
    suspend fun onBoot() = call {
        val bootedAt = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        _ledger.value.sessions
            .filter { it.trigger != Trigger.SWITCH && it.startedAt < bootedAt && it.packageName != tracker.front.value }
            .forEach { releaseSession(it.packageName) }
    }

    // --- Events ---------------------------------------------------------------------------------

    /** Picks up where a previous run of the app left off. */
    private suspend fun recover() {
        prefs = stores.prefs.data.now()
        profiles = stores.profiles.data.now()
        _ledger.value = engine.ledger()
        // First, because putting back Developer options starts a new round of checks.
        val check = engine.checkDeveloperOptions(last = true)
        if (!check.didNothing) finish(check, null)

        val leftover = _ledger.value.sessions.filter { it.trigger != Trigger.SWITCH && it.restoreOnLeave }
        if (leftover.isNotEmpty()) {
            val canAsk = access.refresh().usage
            val front = if (canAsk) poller.current() else null
            for (session in leftover) {
                val stillThere = session.packageName == front
                // Usage access reports the moment they leave, so there is no need to guess now.
                val unknown = canAsk && front == null && session.startedAt >= System.currentTimeMillis() - SystemClock.elapsedRealtime()
                val waitsForUser = session.trigger == Trigger.LAUNCHED && !canDetect()
                if (!stillThere && !unknown && !waitsForUser) releaseSession(session.packageName)
            }
        }
        settle()
        refresh()
    }

    private suspend fun settle() {
        val report = engine.settle()
        if (report.didNothing) refresh() else finish(report, null)
    }

    private suspend fun onConfigurationChanged(newPrefs: Prefs, newProfiles: Profiles) {
        prefs = newPrefs
        profiles = newProfiles
        val time = System.currentTimeMillis()
        tracker.targets = armed(time)
        scheduleResume(time)

        for (session in _ledger.value.sessions) {
            if (session.trigger == Trigger.SWITCH) continue
            val profile = profiles[session.packageName]
            when {
                profile == null || profile.enabledRules.isEmpty() -> releaseSession(session.packageName)
                session.trigger == Trigger.AUTOMATIC && !session.manual && session.packageName !in tracker.targets -> releaseSession(session.packageName)
                session.rules != profile.enabledRules.distinctBy(Rule::key) ||
                    (!session.manual && session.restoreOnLeave != profile.restoreOnLeave) ||
                    session.graceMillis != profile.graceMillis -> applyProfile(profile, session.trigger)
            }
        }
        // The app in front may just have become a target.
        tracker.front.value?.let { if (_ledger.value.session(it) == null) onFrontChanged(it) }
        refresh()
    }

    private suspend fun onFrontChanged(front: String?) {
        if (front == null) return
        awaitingFirstScreen.remove(front)?.cancel()
        leaving.remove(front)?.cancel()

        val profile = profiles[front]
        val session = _ledger.value.session(front)
        if (profile != null && front in armed(System.currentTimeMillis())) {
            // Also when it is already applied but another app was applied on top in the meantime.
            if (session == null || _ledger.value.sessions.last() != session) applyProfile(profile, Trigger.AUTOMATIC)
        }

        for (other in _ledger.value.sessions) if (other.packageName != front) releaseIfLeft(other.packageName, front)
    }

    /** Starts the grace period for an app that is not in front any more. */
    private fun releaseIfLeft(packageName: String, front: String? = tracker.front.value) {
        val session = _ledger.value.session(packageName) ?: return
        if (!session.restoreOnLeave || session.trigger == Trigger.SWITCH || packageName in awaitingFirstScreen) return
        // The Developer options screen wipes everything in it when it opens while the menu is hidden,
        // so do not keep it hidden a moment longer than needed.
        scheduleLeave(packageName, if (front == ForegroundTracker.SETTINGS_PACKAGE) 0 else session.graceMillis ?: prefs.graceMillis)
    }

    private fun scheduleLeave(packageName: String, graceMillis: Long) {
        val pending = leaving[packageName]
        if (pending?.isActive == true && graceMillis > 0) return
        pending?.cancel()
        leaving[packageName] = scope.launch {
            delay(graceMillis)
            submit {
                leaving.remove(packageName)
                // It may have come back, or been opened again, while this was waiting in line.
                if (tracker.front.value != packageName && packageName !in awaitingFirstScreen) releaseSession(packageName)
            }
        }
    }

    private suspend fun onScreenOff() {
        if (!prefs.restoreOnScreenOff) return
        val sessions = _ledger.value.sessions.filter { it.restoreOnLeave && it.trigger != Trigger.SWITCH }
        sessions.forEach { releaseSession(it.packageName) }
    }

    private suspend fun onScreenOn() {
        // The app that was open before is still there, and no event will say so.
        if (prefs.restoreOnScreenOff) onFrontChanged(tracker.front.value)
    }

    /** AppSet can no longer tell which app is in front. */
    private suspend fun onTrackingLost() {
        refresh()
        // A profile that switches accessibility off takes the watcher down with it. That is
        // expected: usage access takes over, or the user restores from the notification.
        val ownDoing = _ledger.value.held.any { it.key == Keys.ACCESSIBILITY_SERVICES || it.key == Keys.ACCESSIBILITY_ENABLED }
        if (ownDoing) return
        _ledger.value.sessions.filter { it.trigger == Trigger.AUTOMATIC && it.restoreOnLeave }.forEach {
            scheduleLeave(it.packageName, TRACKING_LOST_GRACE_MILLIS)
        }
    }

    private fun onKeyChanged(key: SettingKey) {
        // A wipe changes dozens of keys within a moment, so collect them and answer once.
        val first = synchronized(changed) { changed.isEmpty().also { changed += key } }
        if (!first) return
        scope.launch {
            delay(CHANGE_DEBOUNCE_MILLIS)
            submit {
                val keys = synchronized(changed) { changed.toSet().also { changed.clear() } }
                val relevant = if (prefs.defendValues) keys else keys.filterTo(HashSet()) { _ledger.value.held(it) == null }
                val report = engine.onOutsideChanges(relevant)
                // Only Android's own Developer options screen does this, so whatever the detection
                // says, that screen is what the user is looking at.
                if (report.wiped && _ledger.value.held(Keys.DEVELOPER_OPTIONS) != null) tracker.confirm(ForegroundTracker.SETTINGS_PACKAGE)
                if (!report.didNothing) finish(report, null)
            }
        }
    }

    // --- Doing it -------------------------------------------------------------------------------

    private suspend fun applyProfile(profile: Profile, trigger: Trigger, manual: Boolean = false, reassert: Boolean = false): EngineReport {
        val touchesAccessibility = profile.enabledRules.any { it.key == Keys.ACCESSIBILITY_SERVICES || it.key == Keys.ACCESSIBILITY_ENABLED }
        if (touchesAccessibility) {
            // Losing the watcher also loses the right to start a service, so that has to come first.
            _serviceNeed.value = ServiceNeed(session = true, polling = false, monitor = monitor.running.value)
            SessionService.start(context)
            SessionService.awaitForeground(SERVICE_START_TIMEOUT_MILLIS)
        }
        val hadDeveloperOptions = _ledger.value.held(Keys.DEVELOPER_OPTIONS) != null
        val report = engine.apply(profile, trigger, manual, reassert)
        finish(report, _ledger.value.session(profile.packageName) ?: profile.asSession(trigger))
        if (!hadDeveloperOptions && Keys.DEVELOPER_OPTIONS in report.applied && prefs.closeSettingsScreens) {
            scope.launch { closeSettingsScreens() }
        }
        return report
    }

    private suspend fun releaseSession(packageName: String): EngineReport {
        leaving.remove(packageName)?.cancel()
        awaitingFirstScreen.remove(packageName)?.cancel()
        val session = _ledger.value.session(packageName) ?: return EngineReport()
        return finish(engine.release(packageName), session)
    }

    /** Everything that follows from the engine having done something. */
    private suspend fun finish(report: EngineReport, session: Session?, all: List<Session> = listOfNotNull(session)): EngineReport {
        val before = _ledger.value
        refresh()
        // Losing a line of history is no reason to skip what follows.
        runCatching { record(report, session, all, before) }.onFailure { Log.w("AppSet", "History not saved", it) }

        if (Keys.DEVELOPER_OPTIONS in report.restored) scheduleDeveloperCheck()
        if (Keys.USB_DEBUGGING in report.restored || Keys.WIRELESS_DEBUGGING in report.restored) noticeShizukuStopped()
        when {
            report.problems.isNotEmpty() -> notifier.showProblems(session?.label, report.problems + report.restoreProblems)
            report.restoreProblems.isNotEmpty() -> notifier.showProblems(null, report.restoreProblems)
            _ledger.value.held.none { it.stuck != null } -> notifier.clearProblems()
        }
        return report
    }

    private suspend fun record(report: EngineReport, session: Session?, all: List<Session>, before: Ledger) {
        val time = System.currentTimeMillis()
        val packageName = session?.packageName.orEmpty()
        val label = if (all.size > 1) all.joinToString { it.label } else session?.label.orEmpty()
        fun names(keys: List<SettingKey>) = keys.map { key ->
            before.held(key)?.label ?: _ledger.value.held(key)?.label ?: key.name
        }
        if (report.restored.isNotEmpty()) stores.record(HistoryEntry(time, HistoryKind.RESTORED, packageName, label, names(report.restored)))
        if (report.applied.isNotEmpty()) stores.record(HistoryEntry(time, HistoryKind.APPLIED, packageName, label, names(report.applied)))
        if (report.repaired.isNotEmpty()) {
            stores.record(HistoryEntry(time, if (report.wiped) HistoryKind.RESCUED else HistoryKind.REPAIRED, packageName, label, names(report.repaired)))
        }
        for (problem in report.problems + report.restoreProblems) {
            stores.record(HistoryEntry(time, HistoryKind.PROBLEM, packageName, label, listOf(problem.label), describe(problem)))
        }
    }

    private fun describe(problem: SettingProblem): String = context.getString(messageOf(problem.problem))

    private fun scheduleDeveloperCheck() {
        recheck?.cancel()
        recheck = scope.launch {
            var waited = 0L
            for ((index, at) in DeveloperOptions.recheckDelaysMillis.withIndex()) {
                delay(at - waited)
                waited = at
                submit {
                    val report = engine.checkDeveloperOptions(last = index == DeveloperOptions.recheckDelaysMillis.lastIndex)
                    if (report.didNothing) refresh() else finish(report, null)
                }
            }
        }
    }

    /** With Shizuku, leftover Settings screens can be closed so there is nothing to wipe in the first place. */
    private suspend fun closeSettingsScreens() {
        if (!shizuku.isReady || tracker.front.value == ForegroundTracker.SETTINGS_PACKAGE) return
        val stacks = shizuku.run("/system/bin/am", "stack", "list")?.takeIf { it.ok }?.output ?: return
        Regex("""taskId=(\d+): (\S+)/""").findAll(stacks)
            .filter { it.groupValues[2] == ForegroundTracker.SETTINGS_PACKAGE }
            .map { it.groupValues[1] }
            .distinct()
            .forEach { shizuku.run("/system/bin/am", "stack", "remove", it) }
    }

    private var shizukuWasReady = false

    private fun noticeShizukuStopped() {
        if (!shizukuWasReady) return
        scope.launch {
            delay(SHIZUKU_CHECK_MILLIS)
            shizuku.refresh()
            if (shizuku.state.value == ShizukuState.NOT_RUNNING) notifier.showShizukuStopped()
            shizukuWasReady = false
        }
    }

    private suspend fun refresh() {
        val ledger = engine.ledger()
        if (shizuku.isReady) shizukuWasReady = true
        _ledger.value = ledger
        keyWatcher.watch(engine.watchedKeys(ledger))

        val state = access.state.value
        // While a profile is applied, usage access double-checks the accessibility service, which can
        // miss the return to an app that was already open. On its own it has to look all the time.
        val waitsToLeave = ledger.sessions.any { it.restoreOnLeave && it.trigger != Trigger.SWITCH }
        // The service also has to outlive a timed pause, or nothing would be left to end it.
        val watchesAlone = !tracker.watcherConnected.value && (tracker.targets.isNotEmpty() || timedPause)
        val wantsPolling = state.usage && (waitsToLeave || watchesAlone)
        val need = ServiceNeed(
            session = ledger.sessions.any { it.trigger != Trigger.SWITCH },
            polling = wantsPolling,
            monitor = monitor.running.value,
        )
        _serviceNeed.value = need
        if (need.any) SessionService.start(context)
        notifier.showSessions(ledger, canDetect())
    }

    fun canDetect(): Boolean = tracker.watcherConnected.value || access.state.value.usage

    private fun armed(time: Long): Set<String> =
        if (Pause.isPaused(prefs.pausedUntil, time)) {
            emptySet()
        } else {
            profiles.items.filter { it.isArmed(time) }.mapTo(HashSet(), Profile::packageName)
        }

    /** Wakes up when the next pause runs out, so the app in front gets its profile back. */
    private fun scheduleResume(time: Long) {
        resume?.cancel()
        val next = (profiles.items.filter(Profile::automatic).map(Profile::pausedUntil) + prefs.pausedUntil)
            .filter { it > time && it != Pause.UNTIL_RESUMED }
            .minOrNull()
        timedPause = next != null && profiles.items.any { it.automatic && it.enabledRules.isNotEmpty() }
        if (next == null) return
        resume = scope.launch {
            delay(next - time + 50)
            submit { onConfigurationChanged(prefs, profiles) }
        }
    }

    private fun Profile.asSession(trigger: Trigger) =
        Session(packageName, label.ifBlank { packageName }, trigger, restoreOnLeave, manual = false, graceMillis, System.currentTimeMillis(), enabledRules)

    private fun submit(task: suspend () -> Unit) {
        queue.trySend(task)
    }

    private suspend fun <T> call(task: suspend () -> T): T {
        val result = CompletableDeferred<T>()
        submit {
            try {
                result.complete(task())
            } catch (error: Throwable) {
                result.completeExceptionally(error)
                throw error
            }
        }
        return result.await()
    }

    companion object {
        const val DEVELOPER_SWITCH = "appset.developer_options_switch"
        private const val CHANGE_DEBOUNCE_MILLIS = 250L
        private const val FIRST_SCREEN_MILLIS = 15_000L
        private const val UNSURE_DELAY_MILLIS = 300L
        private const val TRACKING_LOST_GRACE_MILLIS = 3_000L
        private const val SERVICE_START_TIMEOUT_MILLIS = 700L
        private const val SHIZUKU_CHECK_MILLIS = 2_500L
    }
}
