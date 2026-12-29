package com.riyadm.appset.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.core.Pause
import com.riyadm.appset.core.Profile
import com.riyadm.appset.core.Trigger
import com.riyadm.appset.data.InstalledApp
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.data.Profiles
import com.riyadm.appset.data.SortBy
import kotlinx.coroutines.launch

@Composable
fun AppsScreen(
    openProfile: (InstalledApp) -> Unit,
    openAdd: (List<String>) -> Unit,
    openGrant: () -> Unit,
    openDetect: () -> Unit,
    openActivity: () -> Unit,
) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val profiles by graph.stores.profiles.data.collectAsStateWithLifecycle(null)
    val prefs by graph.stores.prefs.data.collectAsStateWithLifecycle(Prefs())
    val ledger by graph.coordinator.ledger.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptyList() }
    BackHandler(enabled = selected.isEmpty() && query.isNotEmpty()) { query = "" }

    val all = apps
    val known = profiles
    val list = remember(all, known, prefs, query) { if (all == null || known == null) null else arrange(all, known, prefs, query) }
    val missing = remember(all, known) {
        if (all == null || known == null) emptyList() else known.items.filter { profile -> all.none { it.packageName == profile.packageName } }
    }

    Page(
        title = if (selected.isEmpty()) stringResource(R.string.app_name) else stringResource(R.string.selected_count, selected.size),
        actions = {
            if (selected.isNotEmpty()) {
                TextButton(onClick = {
                    openAdd(selected)
                    selected = emptyList()
                }) { Text(stringResource(R.string.add_to_selected)) }
                IconButton(onClick = { selected = emptyList() }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
            } else {
                SortMenu(prefs) { change -> scope.launch { graph.stores.prefs.updateData(change) } }
            }
        },
        belowTitle = {
            Column {
                SearchField(query, { query = it }, stringResource(R.string.search_apps))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.onlyConfigured,
                        onClick = { scope.launch { graph.stores.prefs.updateData { it.copy(onlyConfigured = !it.onlyConfigured) } } },
                        label = { Text(stringResource(R.string.filter_configured), maxLines = 1) },
                    )
                    FilterChip(
                        selected = prefs.showSystem,
                        onClick = { scope.launch { graph.stores.prefs.updateData { it.copy(showSystem = !it.showSystem) } } },
                        label = { Text(stringResource(R.string.filter_system), maxLines = 1) },
                    )
                }
            }
        },
    ) {
        if (query.isEmpty() && selected.isEmpty()) {
            item(key = "status") { StatusCard(openGrant, openDetect, openActivity) }
        }
        if (list == null) {
            item(key = "loading") { Box(Modifier.padding(64.dp)) { CircularProgressIndicator() } }
            return@Page
        }
        fun apps(items: List<InstalledApp>, prefix: String) {
            itemsIndexed(items, key = { _, app -> prefix + app.id }, contentType = { _, _ -> "app" }) { index, app ->
                val profile = known?.get(app.packageName)
                val isSelected = app.packageName in selected
                AppRow(
                    app = app,
                    position = Position.of(index, items.size),
                    text = profile?.let { summary(it) },
                    selected = isSelected,
                    tag = when {
                        ledger.sessions.any { it.packageName == app.packageName && it.trigger != Trigger.SWITCH } -> stringResource(R.string.app_active)
                        profile != null && isPausedNow(profile.pausedUntil) -> stringResource(R.string.paused)
                        app.isWork -> stringResource(R.string.work_app)
                        else -> null
                    },
                    onLongClick = { selected = if (isSelected) selected - app.packageName else selected + app.packageName },
                    onClick = {
                        if (selected.isEmpty()) openProfile(app) else selected = if (isSelected) selected - app.packageName else selected + app.packageName
                    },
                )
            }
        }
        val (configured, others) = list
        if (configured.isNotEmpty()) {
            section(R.string.section_configured)
            apps(configured, "configured-")
        }
        if (others.isNotEmpty()) {
            if (configured.isNotEmpty()) section(R.string.section_all) else gap(8.dp)
            apps(others, "other-")
        }
        if (configured.isEmpty() && others.isEmpty()) {
            item(key = "empty") {
                if (query.isNotEmpty()) {
                    EmptyState(Icons.Rounded.Search, stringResource(R.string.no_apps_found, query), stringResource(R.string.no_apps_found_hint))
                } else {
                    EmptyState(Icons.Rounded.Add, stringResource(R.string.no_apps_configured), stringResource(R.string.no_apps_configured_hint)) {
                        FilledTonalButton(onClick = { scope.launch { graph.stores.prefs.updateData { it.copy(onlyConfigured = false) } } }) {
                            Text(stringResource(R.string.show_all_apps))
                        }
                    }
                }
            }
        }
        if (missing.isNotEmpty() && query.isEmpty()) {
            section(R.string.uninstalled_profiles)
            item(key = "missing") {
                ListRow(
                    title = pluralStringResource(R.plurals.uninstalled_profiles_about, missing.size, missing.size),
                    text = missing.joinToString { it.label.ifBlank { it.packageName } },
                    position = Position.ONLY,
                    trailing = {
                        TextButton(onClick = {
                            val gone = missing.map(Profile::packageName).toSet()
                            graph.scope.launch { graph.stores.profiles.updateData { all -> Profiles(all.items.filterNot { it.packageName in gone }) } }
                            messages.show(context.getString(R.string.cleaned_up), context.getString(R.string.undo)) {
                                graph.scope.launch { graph.stores.profiles.updateData { all -> Profiles(all.items.filterNot { it.packageName in gone } + missing) } }
                            }
                        }) { Text(stringResource(R.string.clean_up)) }
                    },
                )
            }
        }
    }
}

private fun arrange(apps: List<InstalledApp>, profiles: Profiles, prefs: Prefs, query: String): Pair<List<InstalledApp>, List<InstalledApp>> {
    val words = query.trim()
    val configured = profiles.items.mapTo(HashSet()) { it.packageName }
    val order: Comparator<InstalledApp> = when (prefs.sortBy) {
        SortBy.NAME -> compareBy { it.label.lowercase() }
        SortBy.UPDATED -> compareByDescending { it.updatedAt }
        SortBy.INSTALLED -> compareByDescending { it.installedAt }
    }
    return apps.asSequence()
        // An app that is set up or searched for by name is always shown, system app or not.
        .filter { prefs.showSystem || !it.isSystem || it.packageName in configured }
        .filter { words.isEmpty() || it.label.contains(words, ignoreCase = true) || it.packageName.contains(words, ignoreCase = true) }
        .filter { !prefs.onlyConfigured || it.packageName in configured }
        .sortedWith(if (prefs.descending) order.reversed() else order)
        .toList()
        .partition { it.packageName in configured }
}

@Composable
private fun summary(profile: Profile): String {
    val count = pluralStringResource(R.plurals.settings_count, profile.enabledRules.size, profile.enabledRules.size)
    return stringResource(if (profile.automatic) R.string.app_automatic else R.string.app_manual, count)
}

@Composable
fun AppRow(
    app: InstalledApp,
    position: Position,
    text: String?,
    tag: String? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    ListRow(
        title = app.label,
        text = text,
        position = position,
        titleMaxLines = 1,
        selected = selected,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        leading = {
            if (selected) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary)
            } else {
                AppIcon(app, 42.dp)
            }
        },
        trailing = tag?.let { { Tag(it) } },
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

@Composable
fun AppIcon(app: InstalledApp, size: Dp) {
    val graph = LocalGraph.current
    val pixels = with(LocalDensity.current) { 56.dp.roundToPx() }
    val icon by produceState<Bitmap?>(graph.apps.cachedIcon(app), app.id, app.updatedAt) { value = graph.apps.icon(app, pixels) }
    val bitmap = icon
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), null, Modifier.size(size))
    } else {
        Box(Modifier.size(size).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape))
    }
}

@Composable
fun SearchField(query: String, onChange: (String) -> Unit, hint: String) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        shape = CircleShape,
        placeholder = { Text(hint, maxLines = 1) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SortMenu(prefs: Prefs, change: (suspend (Prefs) -> Prefs) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.sort)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(SortBy.NAME to R.string.sort_name, SortBy.UPDATED to R.string.sort_updated, SortBy.INSTALLED to R.string.sort_installed).forEach { (sort, title) ->
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = prefs.sortBy == sort },
                    text = { Text(stringResource(title)) },
                    leadingIcon = { RadioButton(selected = prefs.sortBy == sort, onClick = null) },
                    onClick = {
                        change { it.copy(sortBy = sort) }
                        open = false
                    },
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                modifier = Modifier.semantics { selected = prefs.descending },
                text = { Text(stringResource(R.string.sort_descending)) },
                leadingIcon = { androidx.compose.material3.Checkbox(checked = prefs.descending, onCheckedChange = null) },
                onClick = {
                    change { it.copy(descending = !it.descending) }
                    open = false
                },
            )
        }
    }
}

/** The one thing worth knowing right now: what is missing, what is applied, or that all is paused. */
@Composable
private fun StatusCard(openGrant: () -> Unit, openDetect: () -> Unit, openActivity: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val access by graph.access.state.collectAsStateWithLifecycle()
    val connected by graph.tracker.watcherConnected.collectAsStateWithLifecycle()
    val prefs by graph.stores.prefs.data.collectAsStateWithLifecycle(null)
    val profiles by graph.stores.profiles.data.collectAsStateWithLifecycle(Profiles())
    val ledger by graph.coordinator.ledger.collectAsStateWithLifecycle()
    val sessions = ledger.sessions.filter { it.trigger != Trigger.SWITCH }
    val current = prefs ?: return
    val paused = isPausedNow(current.pausedUntil)
    val colors = MaterialTheme.colorScheme

    when {
        !access.writeSettings -> StatusBox(
            colors.tertiaryContainer, colors.onTertiaryContainer,
            stringResource(R.string.status_setup_title), stringResource(R.string.status_setup_text),
            stringResource(R.string.status_continue), openGrant,
        )
        ledger.held.any { it.stuck != null } -> StatusBox(
            colors.errorContainer, colors.onErrorContainer,
            stringResource(R.string.status_stuck_title), stringResource(R.string.status_stuck_text),
            stringResource(R.string.open), openActivity,
        )
        sessions.isNotEmpty() -> StatusBox(
            colors.primaryContainer, colors.onPrimaryContainer,
            if (sessions.size == 1) {
                stringResource(R.string.status_active_title, sessions.single().label)
            } else {
                pluralStringResource(R.plurals.status_active_many, sessions.size, sessions.size)
            },
            pluralStringResource(R.plurals.settings_changed, ledger.held.size, ledger.held.size),
            stringResource(R.string.restore_now),
        ) { scope.launch { graph.coordinator.restoreAll() } }
        paused -> StatusBox(
            colors.secondaryContainer, colors.onSecondaryContainer,
            stringResource(R.string.status_paused_title),
            if (current.pausedUntil == Pause.UNTIL_RESUMED) {
                stringResource(R.string.status_paused_forever)
            } else {
                stringResource(R.string.status_paused_until, formatTime(LocalContext.current, current.pausedUntil))
            },
            stringResource(R.string.status_resume),
        ) { scope.launch { graph.coordinator.resume() } }
        profiles.items.any(Profile::automatic) && !connected && !access.usage && !access.accessibility -> StatusBox(
            colors.tertiaryContainer, colors.onTertiaryContainer,
            stringResource(R.string.status_detect_title), stringResource(R.string.status_detect_text),
            stringResource(R.string.status_continue), openDetect,
        )
    }
}

@Composable
private fun StatusBox(color: Color, onColor: Color, title: String, text: String, action: String, onClick: () -> Unit) {
    Surface(
        color = color,
        contentColor = onColor,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(top = 6.dp),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.size(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.size(12.dp))
            Button(
                onClick = onClick,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = onColor, contentColor = color),
            ) { Text(action) }
        }
    }
}
