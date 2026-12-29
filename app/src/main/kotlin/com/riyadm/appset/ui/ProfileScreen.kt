package com.riyadm.appset.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.core.AfterUse
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.Pause
import com.riyadm.appset.core.Profile
import com.riyadm.appset.core.Rule
import com.riyadm.appset.data.InstalledApp
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.data.Profiles
import com.riyadm.appset.session.LaunchActivity
import com.riyadm.appset.session.ShortcutResult
import com.riyadm.appset.system.ShizukuState
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(packageName: String, user: Long?, back: () -> Unit, openAdd: () -> Unit, openCopy: () -> Unit, openDetect: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val profiles by graph.stores.profiles.data.collectAsStateWithLifecycle(null)
    val prefs by graph.stores.prefs.data.collectAsStateWithLifecycle(Prefs())
    val access by graph.access.state.collectAsStateWithLifecycle()
    val shizuku by graph.shizuku.state.collectAsStateWithLifecycle()
    val ledger by graph.coordinator.ledger.collectAsStateWithLifecycle()
    val app = remember(apps, packageName, user) { graph.apps.find(packageName, user) }
    val loaded = profiles ?: return
    val profile = loaded[packageName] ?: Profile(packageName, app?.label.orEmpty())
    val name = app?.label ?: profile.label.ifBlank { packageName }

    var editing by rememberSaveable(stateSaver = RuleSaver) { mutableStateOf(null) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var shortcutName by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // The launcher asks in its own window, so the answer is only known once this screen is back.
    LifecycleResumeEffect(packageName) {
        refresh++
        onPauseOrDispose {}
    }
    LaunchedEffect(packageName, refresh) { shortcutName = graph.shortcuts.existingName(packageName) }

    fun edit(change: (Profile) -> Profile) {
        graph.scope.launch { graph.stores.editProfile(packageName, name, change) }
    }

    val paused = isPausedNow(profile.pausedUntil)
    val active = ledger.session(packageName) != null

    Page(
        title = "",
        onBack = back,
        actions = {
            if (profile.rules.isNotEmpty()) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        @Composable
                        fun item(title: Int, onClick: () -> Unit) = DropdownMenuItem(
                            text = { Text(stringResource(title)) },
                            onClick = {
                                menu = false
                                onClick()
                            },
                        )
                        if (paused) {
                            item(R.string.resume_app) { graph.scope.launch { graph.coordinator.resume(packageName) } }
                        } else {
                            item(R.string.pause_app) { dialog = "pause" }
                        }
                        item(R.string.copy_to_apps, openCopy)
                        item(R.string.remove_all) { dialog = "remove" }
                    }
                }
            }
        },
    ) {
        item(key = "header") {
            Header(name, packageName, app, apps == null, profile, active, shortcutName != null, onShortcut = { dialog = "shortcut" }) {
                if (profile.enabledRules.isEmpty()) {
                    openAdd()
                } else {
                    context.startActivity(LaunchActivity.intent(context, packageName, app?.let(graph.apps::serialOf)))
                }
            }
        }
        if (paused) {
            item(key = "paused") {
                ListRow(
                    title = if (profile.pausedUntil == Pause.UNTIL_RESUMED) {
                        stringResource(R.string.profile_paused_forever)
                    } else {
                        stringResource(R.string.profile_paused_until, formatTime(context, profile.pausedUntil))
                    },
                    position = Position.ONLY,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    trailing = {
                        TextButton(onClick = { graph.scope.launch { graph.coordinator.resume(packageName) } }) { Text(stringResource(R.string.status_resume)) }
                    },
                )
            }
            gap(12.dp)
        }
        if (profile.rules.isNotEmpty()) {
            item(key = "automatic") {
                val canDetect = access.usage || access.accessibility
                SwitchRow(
                    title = stringResource(R.string.automatic),
                    text = stringResource(if (profile.automatic && !canDetect) R.string.automatic_needs_detection else R.string.automatic_about),
                    icon = Icons.Rounded.Bolt,
                    checked = profile.automatic,
                    position = Position.ONLY,
                    onChange = { on ->
                        edit { it.copy(automatic = on) }
                        if (on && !canDetect) openDetect()
                    },
                )
            }
        }
        section(R.string.profile_settings)
        if (profile.rules.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Rounded.Tune, stringResource(R.string.profile_empty), stringResource(R.string.profile_empty_hint)) {
                    Button(onClick = openAdd) { Text(stringResource(R.string.add_setting)) }
                }
            }
            return@Page
        }
        itemsIndexed(profile.rules, key = { _, rule -> rule.id }, contentType = { _, _ -> "rule" }) { index, rule ->
            RuleRow(
                rule = rule,
                position = if (index == 0) Position.FIRST else Position.MIDDLE,
                needsShizuku = Catalog.find(rule.key)?.needsShizuku == true && shizuku != ShizukuState.READY,
                onToggle = { on -> edit { it.copy(rules = it.rules.map { r -> if (r.id == rule.id) r.copy(enabled = on) else r }) } },
                onClick = { editing = rule },
            )
        }
        item(key = "add") {
            ListRow(
                title = stringResource(R.string.add_setting),
                position = Position.LAST,
                leading = { RowIcon(Icons.Rounded.Add, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) },
                onClick = openAdd,
            )
        }
        val hidesAccessibility = profile.enabledRules.any { it.key == Keys.ACCESSIBILITY_SERVICES || it.key == Keys.ACCESSIBILITY_ENABLED }
        if (hidesAccessibility && !access.usage) {
            gap(12.dp)
            item(key = "usage") {
                ListRow(
                    title = stringResource(R.string.detect_usage),
                    text = stringResource(R.string.usage_needed_for_accessibility),
                    position = Position.ONLY,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    textColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    onClick = openDetect,
                )
            }
        }
        section(R.string.profile_behavior)
        item(key = "restore") {
            SwitchRow(
                title = stringResource(R.string.restore_when_leaving),
                text = stringResource(R.string.restore_when_leaving_about),
                checked = profile.restoreOnLeave,
                position = Position.FIRST,
                onChange = { on -> edit { it.copy(restoreOnLeave = on) } },
            )
        }
        item(key = "grace") {
            ListRow(
                title = stringResource(R.string.grace),
                text = profile.graceMillis?.let { formatDuration(context, it) } ?: stringResource(R.string.grace_default, formatDuration(context, prefs.graceMillis)),
                enabled = profile.restoreOnLeave,
                position = Position.MIDDLE,
                onClick = { dialog = "grace" },
            )
        }
        item(key = "delay") {
            ListRow(
                title = stringResource(R.string.launch_delay),
                text = formatDuration(context, profile.launchDelayMillis),
                position = Position.MIDDLE,
                onClick = { dialog = "delay" },
            )
        }
        item(key = "restart") {
            SwitchRow(
                title = stringResource(R.string.restart_app),
                text = stringResource(if (shizuku == ShizukuState.READY) R.string.restart_app_about else R.string.needs_shizuku),
                checked = profile.restartBeforeLaunch,
                enabled = shizuku == ShizukuState.READY || profile.restartBeforeLaunch,
                position = Position.LAST,
                onChange = { on -> edit { it.copy(restartBeforeLaunch = on) } },
            )
        }
    }

    editing?.let { rule ->
        RuleSheet(
            rule = rule,
            isNew = false,
            taken = profile.rules.filter { it.id != rule.id }.mapTo(HashSet(), Rule::key),
            onDismiss = { editing = null },
            onDelete = {
                editing = null
                edit { it.copy(rules = it.rules.filterNot { r -> r.id == rule.id }) }
                val position = profile.rules.indexOfFirst { it.id == rule.id }
                messages.show(context.getString(R.string.setting_removed, rule.label), context.getString(R.string.undo)) {
                    edit { current ->
                        if (current.rules.any { it.key == rule.key }) return@edit current
                        // Removing the last setting also removed the profile, so bring all of it back.
                        val base = if (current.rules.isEmpty()) profile.copy(rules = emptyList()) else current
                        base.copy(rules = base.rules.toMutableList().apply { add(position.coerceIn(0, size), rule) })
                    }
                }
            },
            onSave = { updated ->
                editing = null
                edit { it.copy(rules = it.rules.map { r -> if (r.id == rule.id) updated else r }) }
            },
        )
    }

    when (dialog) {
        "shortcut" -> if (app != null) {
            ShortcutSheet(app, shortcutName, onDismiss = { dialog = null }) { result ->
                dialog = null
                refresh++
                messages.show(
                    context.getString(
                        when (result) {
                            ShortcutResult.REQUESTED -> R.string.shortcut_requested
                            ShortcutResult.UPDATED -> R.string.shortcut_updated
                            ShortcutResult.UNSUPPORTED -> R.string.shortcut_unsupported
                            ShortcutResult.FAILED -> R.string.shortcut_failed
                        },
                    ),
                )
            }
        }
        "grace" -> ChoiceDialog(
            title = stringResource(R.string.grace),
            text = stringResource(R.string.grace_about),
            options = listOf<Long?>(null) + graceOptions,
            selected = profile.graceMillis,
            label = { it?.let { millis -> formatDuration(context, millis) } ?: context.getString(R.string.grace_default, formatDuration(context, prefs.graceMillis)) },
            onDismiss = { dialog = null },
        ) { value -> edit { it.copy(graceMillis = value) } }
        "delay" -> ChoiceDialog(
            title = stringResource(R.string.launch_delay),
            text = stringResource(R.string.launch_delay_about),
            options = listOf(0L, 1_000, 2_000, 3_000, 5_000),
            selected = profile.launchDelayMillis,
            label = { formatDuration(context, it) },
            onDismiss = { dialog = null },
        ) { value -> edit { it.copy(launchDelayMillis = value) } }
        "pause" -> PauseDialog({ dialog = null }) { millis -> graph.scope.launch { graph.coordinator.pause(millis, packageName) } }
        "remove" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.remove_all)) },
            text = { Text(stringResource(R.string.remove_all_question, name)) },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    val before = profile
                    edit { it.copy(rules = emptyList()) }
                    messages.show(context.getString(R.string.setting_removed, context.getString(R.string.history_generic)), context.getString(R.string.undo)) {
                        graph.scope.launch { graph.stores.profiles.updateData { all -> Profiles(all.items.filterNot { it.packageName == packageName } + before) } }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

val graceOptions: List<Long> = listOf(0, 2_000, 5_000, 15_000, 30_000, 60_000, 120_000, 300_000)

@Composable
private fun Header(
    name: String,
    packageName: String,
    app: InstalledApp?,
    loading: Boolean,
    profile: Profile,
    active: Boolean,
    hasShortcut: Boolean,
    onShortcut: () -> Unit,
    onOpen: () -> Unit,
) {
    Column(
        Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (app != null) AppIcon(app, 76.dp)
        Spacer(Modifier.size(4.dp))
        Text(name, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (app == null && !loading) stringResource(R.string.app_not_installed) else packageName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (active) Tag(stringResource(R.string.app_active))
        if (app != null && profile.rules.isNotEmpty()) {
            Spacer(Modifier.size(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onOpen, enabled = profile.enabledRules.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.open_with_settings))
                }
                FilledTonalButton(onClick = onShortcut) {
                    @Suppress("DEPRECATION")
                    Icon(Icons.Rounded.AddToHomeScreen, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(if (hasShortcut) R.string.update_shortcut else R.string.add_shortcut))
                }
            }
        }
    }
}

@Composable
private fun RuleRow(rule: Rule, position: Position, needsShizuku: Boolean, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    val context = LocalContext.current
    val after = when (val after = rule.after) {
        AfterUse.Original -> stringResource(R.string.then_original)
        is AfterUse.Fixed -> stringResource(R.string.then_value, Catalog.describe(context, rule.key, after.value))
    }
    // The label can come from someone else's file, so an unknown key is always spelled out.
    val key = if (Catalog.find(rule.key) == null && rule.label != rule.key.name) "${rule.key}\n" else ""
    ListRow(
        title = rule.label,
        text = key + "${Catalog.describe(context, rule.key, rule.value)}, $after" + if (needsShizuku) "\n" + stringResource(R.string.needs_shizuku) else "",
        position = position,
        trailing = { Switch(checked = rule.enabled, onCheckedChange = onToggle) },
        onClick = onClick,
    )
}

@Composable
private fun ShortcutSheet(app: InstalledApp, currentName: String?, onDismiss: () -> Unit, onDone: (ShortcutResult) -> Unit) {
    val graph = LocalGraph.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(currentName ?: app.label) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppIcon(app, 48.dp)
                Text(stringResource(if (currentName == null) R.string.add_shortcut else R.string.update_shortcut), style = MaterialTheme.typography.headlineSmall)
            }
            Text(stringResource(R.string.shortcut_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text(stringResource(R.string.shortcut_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { scope.launch { onDone(graph.shortcuts.createOrUpdate(app, name.trim())) } },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(stringResource(if (currentName == null) R.string.add_shortcut else R.string.save)) }
            SheetEnd()
        }
    }
}

@Composable
fun PauseDialog(onDismiss: () -> Unit, onPause: (Long?) -> Unit) {
    val context = LocalContext.current
    ChoiceDialog(
        title = stringResource(R.string.pause_for),
        text = null,
        options = listOf<Long?>(10 * 60_000L, 30 * 60_000L, 60 * 60_000L, 8 * 60 * 60_000L, null),
        selected = Long.MIN_VALUE,
        label = { it?.let { millis -> formatDuration(context, millis) } ?: context.getString(R.string.until_resumed) },
        onDismiss = onDismiss,
        onSelect = onPause,
    )
}

/** Picking an option is the answer, so there is no extra button to confirm it. */
@Composable
fun <T> ChoiceDialog(
    title: String,
    text: String?,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (text != null) Text(text, Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                options.forEach { option ->
                    RadioRow(label(option), option == selected) {
                        onSelect(option)
                        onDismiss()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
