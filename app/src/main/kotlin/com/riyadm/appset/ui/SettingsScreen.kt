package com.riyadm.appset.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.BuildConfig
import com.riyadm.appset.Graph
import com.riyadm.appset.R
import com.riyadm.appset.core.BackupCodec
import com.riyadm.appset.core.BackupResult
import com.riyadm.appset.core.Pause
import com.riyadm.appset.core.Validation
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.data.Profiles
import com.riyadm.appset.data.Secrets
import com.riyadm.appset.data.ThemeMode
import com.riyadm.appset.data.now
import com.riyadm.appset.session.AutomationReceiver
import com.riyadm.appset.system.AndroidSettings
import com.riyadm.appset.system.ShizukuShell
import com.riyadm.appset.system.ShizukuState
import com.riyadm.appset.update.UpdateError
import com.riyadm.appset.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom

const val REPO_URL = "https://github.com/${BuildConfig.GITHUB_REPO}"
const val SHIZUKU_URL = "https://shizuku.rikka.app/download/"

fun Context.openSafely(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

fun Context.openUrl(url: String) = openSafely(Intent(Intent.ACTION_VIEW, url.toUri()))

fun Context.openNotificationSettings() = openSafely(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)

@SuppressLint("BatteryLife") // Putting settings back is time critical and must survive in the background.
fun Context.askToRunInBackground() {
    openSafely(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri())) ||
        openSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
}

/** Asks the normal way first and falls back to the system page once Android stops asking. */
@Composable
fun rememberNotificationRequest(): () -> Unit {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun mayExplain() = activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
    var couldExplain by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        graph.access.refresh()
        // Saying no once is an answer. Only when Android did not even ask is there another way.
        if (!granted && !couldExplain && !mayExplain()) context.openNotificationSettings()
    }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            couldExplain = mayExplain()
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.openNotificationSettings()
        }
    }
}

@Composable
fun SettingsScreen(openGrant: () -> Unit, openDetect: () -> Unit, openUpdates: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val prefs by graph.stores.prefs.data.collectAsStateWithLifecycle(Prefs())
    val access by graph.access.state.collectAsStateWithLifecycle()
    val shizuku by graph.shizuku.state.collectAsStateWithLifecycle()
    val update by graph.updater.state.collectAsStateWithLifecycle()
    val secrets by graph.stores.secrets.data.collectAsStateWithLifecycle(Secrets())
    var incoming by remember { mutableStateOf<BackupResult.Ok?>(null) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val askNotifications = rememberNotificationRequest()

    fun change(block: (Prefs) -> Prefs) {
        graph.scope.launch { graph.stores.prefs.updateData { block(it) } }
    }

    fun setToken(token: String?) {
        graph.scope.launch { graph.stores.secrets.updateData { it.copy(automationToken = token) } }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) graph.scope.launch { messages.show(exportTo(graph, context, uri)) }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            graph.scope.launch {
                when (val result = readBackup(context, uri)) {
                    BackupResult.NotABackup -> messages.show(context.getString(R.string.import_not_backup))
                    BackupResult.TooNew -> messages.show(context.getString(R.string.import_too_new))
                    is BackupResult.Ok -> if (result.backup.profiles.none { it.rules.isNotEmpty() }) messages.show(context.getString(R.string.import_empty)) else incoming = result
                }
            }
        }
    }

    Page(title = stringResource(R.string.nav_settings)) {
        section(R.string.group_access)
        item(key = "write") {
            AccessRow(
                stringResource(R.string.access_write),
                stringResource(if (access.writeSettings) R.string.access_write_ok else R.string.access_write_missing),
                Icons.Rounded.Key, access.writeSettings, Position.FIRST, openGrant,
            )
        }
        item(key = "detect") {
            AccessRow(
                stringResource(R.string.access_detect),
                stringResource(
                    when {
                        access.accessibility && access.usage -> R.string.access_detect_both
                        access.accessibility -> R.string.access_detect_accessibility
                        access.usage -> R.string.access_detect_usage
                        else -> R.string.access_detect_missing
                    },
                ),
                Icons.Rounded.Visibility, access.accessibility || access.usage, Position.MIDDLE, openDetect,
            )
        }
        item(key = "notifications") {
            AccessRow(
                stringResource(R.string.access_notifications),
                stringResource(if (access.notifications) R.string.access_notifications_ok else R.string.access_notifications_missing),
                Icons.Rounded.Notifications, access.notifications, Position.MIDDLE,
            ) { if (access.notifications) context.openNotificationSettings() else askNotifications() }
        }
        item(key = "battery") {
            AccessRow(
                stringResource(R.string.access_battery),
                stringResource(if (access.batteryUnrestricted) R.string.access_battery_ok else R.string.access_battery_missing),
                Icons.Rounded.BatteryChargingFull, access.batteryUnrestricted, Position.MIDDLE,
            ) { if (!access.batteryUnrestricted) context.askToRunInBackground() }
        }
        item(key = "shizuku") {
            AccessRow(
                stringResource(R.string.access_shizuku), stringResource(shizukuText(shizuku)),
                Icons.Rounded.Extension, shizuku == ShizukuState.READY, Position.LAST,
            ) { openShizuku(graph, context, shizuku) }
        }

        section(R.string.group_behavior)
        item(key = "pause") {
            val paused = isPausedNow(prefs.pausedUntil)
            SwitchRow(
                title = stringResource(R.string.pause_all),
                text = when {
                    !paused -> stringResource(R.string.pause_all_about)
                    prefs.pausedUntil == Pause.UNTIL_RESUMED -> stringResource(R.string.status_paused_forever)
                    else -> stringResource(R.string.status_paused_until, formatTime(context, prefs.pausedUntil))
                },
                checked = paused,
                position = Position.FIRST,
                onChange = { on -> if (on) dialog = "pause" else graph.scope.launch { graph.coordinator.resume() } },
            )
        }
        item(key = "grace") {
            ListRow(
                title = stringResource(R.string.grace),
                text = formatDuration(context, prefs.graceMillis),
                position = Position.MIDDLE,
                onClick = { dialog = "grace" },
            )
        }
        item(key = "screen") {
            SwitchRow(stringResource(R.string.restore_screen_off), prefs.restoreOnScreenOff, Position.MIDDLE, stringResource(R.string.restore_screen_off_about)) { on ->
                change { it.copy(restoreOnScreenOff = on) }
            }
        }
        item(key = "defend") {
            SwitchRow(stringResource(R.string.defend), prefs.defendValues, Position.MIDDLE, stringResource(R.string.defend_about)) { on -> change { it.copy(defendValues = on) } }
        }
        item(key = "close") {
            SwitchRow(stringResource(R.string.close_settings), prefs.closeSettingsScreens, Position.LAST, stringResource(R.string.close_settings_about)) { on ->
                change { it.copy(closeSettingsScreens = on) }
            }
        }

        if (Build.VERSION.SDK_INT >= AndroidSettings.HIDES_DEBUGGING_SINCE) {
            section(R.string.hidden_title)
            item(key = "hidden") { Tile(Position.FIRST) { Text(stringResource(R.string.hidden_about), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            item(key = "hidden-dev") {
                SwitchRow(stringResource(R.string.hidden_developer), prefs.developerOptionsNormallyOn, Position.MIDDLE) { on -> change { it.copy(developerOptionsNormallyOn = on) } }
            }
            item(key = "hidden-usb") {
                SwitchRow(stringResource(R.string.hidden_usb), prefs.usbDebuggingNormallyOn, Position.LAST) { on -> change { it.copy(usbDebuggingNormallyOn = on) } }
            }
        }

        section(R.string.group_look)
        item(key = "theme") {
            ListRow(
                title = stringResource(R.string.theme),
                text = stringResource(themeName(prefs.theme)),
                position = Position.FIRST,
                leading = { RowIcon(Icons.Rounded.Palette) },
                onClick = { dialog = "theme" },
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            item(key = "dynamic") {
                SwitchRow(stringResource(R.string.dynamic_color), prefs.dynamicColor, Position.MIDDLE, stringResource(R.string.dynamic_color_about)) { on ->
                    change { it.copy(dynamicColor = on) }
                }
            }
        }
        item(key = "black") {
            SwitchRow(stringResource(R.string.pure_black), prefs.pureBlack, Position.LAST, stringResource(R.string.pure_black_about), enabled = prefs.theme != ThemeMode.LIGHT) { on ->
                change { it.copy(pureBlack = on) }
            }
        }

        section(R.string.group_data)
        item(key = "export") {
            ListRow(stringResource(R.string.export), Position.FIRST, text = stringResource(R.string.export_about), leading = { RowIcon(Icons.Rounded.FileUpload) }) {
                if (!runCatching { export.launch("appset-profiles.json") }.isSuccess) messages.show(context.getString(R.string.export_failed))
            }
        }
        item(key = "import") {
            ListRow(stringResource(R.string.import_title), Position.LAST, text = stringResource(R.string.import_about), leading = { RowIcon(Icons.Rounded.FileDownload) }) {
                // Some file managers do not know the JSON type, so accept everything and check the content.
                runCatching { import.launch(arrayOf("*/*")) }
            }
        }

        section(R.string.group_automation)
        item(key = "automation") {
            SwitchRow(
                stringResource(R.string.automation), secrets.automationToken != null,
                if (secrets.automationToken == null) Position.ONLY else Position.FIRST, stringResource(R.string.automation_about),
            ) { on -> setToken(if (on) newToken() else null) }
        }
        secrets.automationToken?.let { token -> item(key = "token") { AutomationDetails(token) { setToken(newToken()) } } }

        section(R.string.group_about)
        item(key = "updates") {
            ListRow(
                stringResource(R.string.updates), Position.FIRST,
                text = (update as? UpdateState.Available)?.let { stringResource(R.string.update_available, it.release.version) } ?: stringResource(R.string.version, BuildConfig.VERSION_NAME),
                leading = { RowIcon(Icons.Rounded.SystemUpdate) },
                onClick = openUpdates,
            )
        }
        item(key = "source") {
            ListRow(stringResource(R.string.source_code), Position.MIDDLE, text = stringResource(R.string.source_code_about), leading = { RowIcon(Icons.Rounded.Code) }) { context.openUrl(REPO_URL) }
        }
        item(key = "report") {
            ListRow(stringResource(R.string.report_problem), Position.MIDDLE, text = stringResource(R.string.report_problem_about), leading = { RowIcon(Icons.Rounded.BugReport) }) { context.openUrl("$REPO_URL/issues") }
        }
        item(key = "privacy") {
            ListRow(stringResource(R.string.privacy), Position.LAST, text = stringResource(R.string.privacy_about), leading = { RowIcon(Icons.Rounded.Lock) }) { context.openUrl("$REPO_URL/blob/main/PRIVACY.md") }
        }
    }

    incoming?.let { result ->
        ImportReview(result, onDismiss = { incoming = null }) {
            incoming = null
            graph.scope.launch { messages.show(takeOver(graph, context, result)) }
        }
    }

    when (dialog) {
        "pause" -> PauseDialog({ dialog = null }) { millis -> graph.scope.launch { graph.coordinator.pause(millis) } }
        "grace" -> ChoiceDialog(
            stringResource(R.string.grace), stringResource(R.string.grace_about), graceOptions, prefs.graceMillis,
            { formatDuration(context, it) }, { dialog = null },
        ) { value -> change { it.copy(graceMillis = value) } }
        "theme" -> ChoiceDialog(
            stringResource(R.string.theme), null, ThemeMode.entries, prefs.theme,
            { context.getString(themeName(it)) }, { dialog = null },
        ) { value -> change { it.copy(theme = value) } }
    }
}

private fun themeName(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

fun shizukuText(state: ShizukuState) = when (state) {
    ShizukuState.READY -> R.string.shizuku_ready
    ShizukuState.NOT_INSTALLED -> R.string.shizuku_not_installed
    ShizukuState.NOT_RUNNING -> R.string.shizuku_not_running
    ShizukuState.NOT_ALLOWED -> R.string.shizuku_not_allowed
    ShizukuState.DENIED -> R.string.shizuku_denied
    ShizukuState.TOO_OLD -> R.string.shizuku_too_old
}

fun openShizuku(graph: Graph, context: Context, state: ShizukuState) {
    when (state) {
        ShizukuState.NOT_ALLOWED -> graph.shizuku.requestPermission()
        ShizukuState.NOT_INSTALLED -> context.openUrl(SHIZUKU_URL)
        else -> context.packageManager.getLaunchIntentForPackage(ShizukuShell.PACKAGE)?.let { context.openSafely(it) }
    }
}

@Composable
private fun AccessRow(title: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, ok: Boolean, position: Position, onClick: () -> Unit) {
    ListRow(
        title = title,
        text = text,
        position = position,
        leading = { RowIcon(icon) },
        trailing = if (ok) ({ Icon(Icons.Rounded.CheckCircle, stringResource(R.string.on), tint = MaterialTheme.colorScheme.primary) }) else null,
        onClick = onClick,
    )
}

@Composable
private fun AutomationDetails(token: String, renew: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    Tile(Position.LAST) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.automation_token), style = MaterialTheme.typography.titleSmall)
            Text(token, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.automation_help, "${context.packageName}/${AutomationReceiver::class.java.name}", AutomationReceiver.PREFIX),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { scope.launch { clipboard.copy(context, token, messages, secret = true) } }) { Text(stringResource(R.string.copy)) }
                TextButton(onClick = renew) { Text(stringResource(R.string.automation_renew)) }
            }
        }
    }
}

private fun newToken(): String {
    val letters = "abcdefghjkmnpqrstuvwxyz23456789"
    val random = SecureRandom()
    return (1..20).map { letters[random.nextInt(letters.length)] }.joinToString("")
}

private suspend fun exportTo(graph: Graph, context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val profiles = graph.stores.profiles.data.now().items
    val written = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(BackupCodec.encode(profiles, System.currentTimeMillis()).encodeToByteArray()) }
    }.isSuccess
    if (written) context.resources.getQuantityString(R.plurals.export_done, profiles.size, profiles.size) else context.getString(R.string.export_failed)
}

private suspend fun readBackup(context: Context, uri: Uri): BackupResult = withContext(Dispatchers.IO) {
    val text = runCatching {
        context.contentResolver.openInputStream(uri)!!.use { input ->
            val bytes = input.readNBytesCompat(MAX_BACKUP_BYTES + 1)
            if (bytes.size > MAX_BACKUP_BYTES) "" else bytes.decodeToString()
        }
    }.getOrDefault("")
    BackupCodec.decode(text)
}

private suspend fun takeOver(graph: Graph, context: Context, result: BackupResult.Ok): String {
    val imported = result.backup.profiles.filter { it.rules.isNotEmpty() }.map { profile ->
        // A file may call a setting anything it likes. Known settings always get their own name.
        profile.copy(rules = profile.rules.map { rule -> if (Catalog.find(rule.key) != null) rule.copy(label = Catalog.titleOf(context, rule.key)) else rule })
    }
    val names = imported.mapTo(HashSet()) { it.packageName }
    graph.stores.profiles.updateData { current -> Profiles(current.items.filterNot { it.packageName in names } + imported) }
    return context.resources.getQuantityString(R.plurals.import_done, imported.size, imported.size)
}

/** Shows what a file is really going to change, with the true keys, before anything is taken over. */
@Composable
private fun ImportReview(result: BackupResult.Ok, onDismiss: () -> Unit, onImport: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val profiles = result.backup.profiles.filter { it.rules.isNotEmpty() }
    val sensitive = profiles.any { profile -> profile.rules.any { Validation.isSensitive(it.key) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_review)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.import_review_about))
                if (sensitive) Text(stringResource(R.string.import_sensitive), color = MaterialTheme.colorScheme.error)
                profiles.take(MAX_REVIEWED).forEach { profile ->
                    Column {
                        Text(graph.apps.find(profile.packageName)?.label ?: profile.packageName, style = MaterialTheme.typography.titleMedium)
                        profile.rules.forEach { rule ->
                            val name = Catalog.find(rule.key)?.let { stringResource(it.title) } ?: rule.key.toString()
                            Text(
                                "$name: ${Catalog.describe(context, rule.key, rule.value).take(80)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (Validation.isSensitive(rule.key)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (profiles.size > MAX_REVIEWED) Text("+ ${profiles.size - MAX_REVIEWED}")
                if (result.skipped > 0) Text(stringResource(R.string.import_skipped, result.skipped))
            }
        },
        confirmButton = { TextButton(onClick = onImport) { Text(stringResource(R.string.import_action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val MAX_REVIEWED = 100
private const val MAX_BACKUP_BYTES = 4 * 1024 * 1024

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (output.size() < limit) {
        val count = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (count < 0) break
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

@Composable
fun UpdatesScreen(back: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val prefs by graph.stores.prefs.data.collectAsStateWithLifecycle(Prefs())
    val state by graph.updater.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        // Opening this page is asking for news, unless the user switched that off.
        if (state == UpdateState.Idle && graph.stores.prefs.data.now().checkUpdates) graph.scope.launch { graph.updater.check() }
    }

    Page(title = stringResource(R.string.updates), onBack = back) {
        item(key = "state") {
            Tile(Position.ONLY) {
                Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    UpdateContent(state, { graph.scope.launch { graph.updater.check() } }, { graph.scope.launch { graph.updater.downloadAndInstall(it) } }, { context.openUrl(it) }) {
                        context.openSafely(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
                    }
                }
            }
        }
        gap(12.dp)
        item(key = "auto") {
            SwitchRow(stringResource(R.string.check_updates), prefs.checkUpdates, Position.ONLY, stringResource(R.string.check_updates_about)) { on ->
                graph.scope.launch { graph.stores.prefs.updateData { it.copy(checkUpdates = on) } }
            }
        }
        val notes = when (val current = state) {
            is UpdateState.Available -> current.release.notes
            is UpdateState.Downloading -> current.release.notes
            is UpdateState.Failed -> current.release?.notes
            else -> null
        }
        if (!notes.isNullOrBlank()) {
            section(R.string.update_notes)
            item(key = "notes") {
                Text(
                    notes.lineSequence().map { it.trimStart('#', ' ') }.joinToString("\n").take(4_000),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun UpdateContent(
    state: UpdateState,
    check: () -> Unit,
    install: (com.riyadm.appset.update.Release) -> Unit,
    openPage: (String) -> Unit,
    allowInstalls: () -> Unit,
) {
    val graph = LocalGraph.current
    Text(
        when (state) {
            UpdateState.Checking -> stringResource(R.string.update_checking)
            is UpdateState.UpToDate -> stringResource(R.string.update_current)
            is UpdateState.Available -> stringResource(R.string.update_available, state.release.version)
            is UpdateState.Downloading -> stringResource(R.string.update_downloading, (state.progress * 100).toInt())
            is UpdateState.Installing -> stringResource(R.string.update_installing)
            is UpdateState.Failed -> stringResource(errorText(state.error))
            UpdateState.Idle -> stringResource(R.string.version, BuildConfig.VERSION_NAME)
        },
        style = MaterialTheme.typography.titleLarge,
    )
    if (state != UpdateState.Idle) {
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    when (state) {
        UpdateState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is UpdateState.Installing -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            val context = LocalContext.current
            state.confirm?.let { confirm ->
                Button(onClick = { context.openSafely(confirm) }, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.update_continue)) }
            }
            FilledTonalButton(onClick = graph.updater::cancelInstall, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.cancel)) }
        }
        is UpdateState.Downloading -> LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
        is UpdateState.Available, is UpdateState.Failed -> {
            val release = (state as? UpdateState.Available)?.release ?: (state as UpdateState.Failed).release
            if (release?.apkUrl != null) {
                Button(onClick = { if (graph.updater.canInstall()) install(release) else allowInstalls() }, modifier = Modifier.heightIn(min = 52.dp)) {
                    Text(stringResource(if (state is UpdateState.Failed) R.string.try_again else R.string.update_install))
                }
            }
            if (release != null) {
                FilledTonalButton(onClick = { openPage(release.pageUrl) }, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.update_open_page)) }
            } else {
                Button(onClick = check, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.try_again)) }
            }
        }
        else -> Button(onClick = check, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.update_check_now)) }
    }
}

private fun errorText(error: UpdateError) = when (error) {
    UpdateError.OFFLINE -> R.string.update_error_offline
    UpdateError.NO_RELEASE -> R.string.update_error_none
    UpdateError.RATE_LIMITED -> R.string.update_error_rate
    UpdateError.DOWNLOAD_FAILED -> R.string.update_error_download
    UpdateError.DAMAGED -> R.string.update_error_damaged
    UpdateError.WRONG_SIGNATURE -> R.string.update_error_signature
    UpdateError.INSTALL_FAILED -> R.string.update_error_install
}
