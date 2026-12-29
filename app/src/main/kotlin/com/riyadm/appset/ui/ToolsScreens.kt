package com.riyadm.appset.ui

import android.content.ClipData
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingTable
import com.riyadm.appset.session.messageOf
import com.riyadm.appset.system.SettingValue
import kotlinx.coroutines.launch

@Composable
fun ToolsScreen(openDeveloper: () -> Unit, openExplorer: () -> Unit, openMonitor: () -> Unit) {
    Page(title = stringResource(R.string.nav_tools)) {
        gap(8.dp)
        item {
            ListRow(
                title = stringResource(R.string.tool_developer),
                text = stringResource(R.string.tool_developer_about),
                position = Position.FIRST,
                leading = { RowIcon(Icons.Rounded.Code) },
                onClick = openDeveloper,
            )
        }
        item {
            @Suppress("DEPRECATION")
            ListRow(
                title = stringResource(R.string.tool_explorer),
                text = stringResource(R.string.tool_explorer_about),
                position = Position.MIDDLE,
                leading = { RowIcon(Icons.Rounded.ManageSearch) },
                onClick = openExplorer,
            )
        }
        item {
            ListRow(
                title = stringResource(R.string.tool_monitor),
                text = stringResource(R.string.tool_monitor_about),
                position = Position.LAST,
                leading = { RowIcon(Icons.Rounded.Sensors) },
                onClick = openMonitor,
            )
        }
    }
}

@Composable
fun DeveloperScreen(back: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    val ledger by graph.coordinator.ledger.collectAsStateWithLifecycle()
    val access by graph.access.state.collectAsStateWithLifecycle()

    Page(title = stringResource(R.string.tool_developer), onBack = back) {
        item {
            Column(Modifier.widthIn(max = ContentMaxWidth).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.developer_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        scope.launch {
                            val saved = graph.coordinator.snapshotDeveloperOptions()
                            messages.show(context.getString(if (saved != null) R.string.developer_saved else R.string.developer_save_off))
                        }
                    },
                    modifier = Modifier.heightIn(min = 52.dp),
                ) { Text(stringResource(R.string.developer_save)) }
            }
        }
        section(R.string.developer_copies)
        if (ledger.developerSnapshots.isEmpty()) {
            item { EmptyState(Icons.Rounded.Save, stringResource(R.string.developer_copies), stringResource(R.string.developer_none)) }
        }
        itemsIndexed(ledger.developerSnapshots, key = { _, snapshot -> snapshot.takenAt }) { index, snapshot ->
            // A key that is absent is at its default, so only count what was really set.
            val count = snapshot.values.count { it.value != null }
            ListRow(
                title = formatTime(context, snapshot.takenAt),
                text = pluralStringResource(R.plurals.developer_customized, count, count),
                position = Position.of(index, ledger.developerSnapshots.size),
                trailing = {
                    TextButton(
                        enabled = access.writeSettings,
                        onClick = {
                            scope.launch {
                                val report = graph.coordinator.restoreDeveloperOptions(index)
                                val restored = report.restored.size
                                messages.show(
                                    if (report.restoreProblems.isNotEmpty()) {
                                        context.getString(messageOf(report.restoreProblems.first().problem))
                                    } else if (restored == 0) {
                                        context.getString(R.string.developer_same)
                                    } else {
                                        context.resources.getQuantityString(R.plurals.developer_restored, restored, restored)
                                    },
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.developer_restore)) }
                },
            )
        }
        item {
            Text(
                stringResource(R.string.developer_limits),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 14.dp, vertical = 18.dp),
            )
        }
    }
}

private val browsable = listOf(SettingTable.SYSTEM to R.string.table_system, SettingTable.SECURE to R.string.table_secure, SettingTable.GLOBAL to R.string.table_global)

@Composable
fun ExplorerScreen(back: () -> Unit, useKey: (SettingKey) -> Unit) {
    val graph = LocalGraph.current
    var query by rememberSaveable { mutableStateOf("") }
    var table by rememberSaveable { mutableStateOf(SettingTable.GLOBAL) }
    var open by remember { mutableStateOf<SettingValue?>(null) }
    val values by produceState<List<SettingValue>?>(null, table) {
        value = null
        value = graph.settings.list(table)
    }
    val shown = remember(values, query) {
        val words = query.trim()
        values?.filter { words.isEmpty() || it.key.name.contains(words, true) || it.value?.contains(words, true) == true }
    }

    Page(
        title = stringResource(R.string.tool_explorer),
        onBack = back,
        belowTitle = {
            Column(Modifier.padding(bottom = 4.dp)) {
                SearchField(query, { query = it }, stringResource(R.string.explorer_search))
                PrimaryTabRow(browsable.indexOfFirst { it.first == table }, containerColor = MaterialTheme.colorScheme.background, divider = {}) {
                    browsable.forEach { (option, title) ->
                        Tab(
                            selected = option == table,
                            onClick = { table = option },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            text = { Text(stringResource(title), maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) {
        val list = shown
        if (list == null) {
            item { CircularProgressIndicator(Modifier.padding(64.dp)) }
        } else if (list.isEmpty()) {
            item { EmptyState(Icons.Rounded.Search, stringResource(R.string.explorer_empty), stringResource(R.string.explorer_empty_hint)) }
        } else {
            item(key = "count") { SectionTitle(pluralStringResource(R.plurals.explorer_count, list.size, list.size)) }
            itemsIndexed(list, key = { _, row -> row.key.toString() }, contentType = { _, _ -> "value" }) { index, row ->
                ListRow(
                    title = row.key.name,
                    text = if (row.hidden) stringResource(R.string.value_hidden) else row.value?.take(160)?.ifEmpty { stringResource(R.string.empty_value) } ?: stringResource(R.string.no_value),
                    position = Position.of(index, list.size),
                    onClick = { open = row },
                )
            }
        }
    }
    open?.let { KeySheet(it, onDismiss = { open = null }, useKey = useKey) }
}

@Composable
fun MonitorScreen(back: () -> Unit, useKey: (SettingKey) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val running by graph.monitor.running.collectAsStateWithLifecycle()
    val changes by graph.monitor.changes.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<SettingValue?>(null) }

    Page(
        title = stringResource(R.string.tool_monitor),
        onBack = back,
        actions = {
            if (changes.isNotEmpty()) IconButton(onClick = graph.monitor::clear) { Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.clear)) }
        },
    ) {
        item(key = "toggle") {
            Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(if (running) R.string.monitor_waiting else R.string.monitor_empty_about),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (running) {
                    FilledTonalButton(onClick = graph.monitor::stop, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.monitor_stop)) }
                } else {
                    Button(onClick = graph.monitor::start, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.monitor_start)) }
                }
            }
        }
        if (changes.isEmpty()) {
            if (running) item(key = "empty") { EmptyState(Icons.Rounded.MonitorHeart, stringResource(R.string.monitor_empty), stringResource(R.string.monitor_empty_hint)) }
        } else {
            gap(8.dp)
            itemsIndexed(changes, key = { _, change -> change.id }) { index, change ->
                val none = stringResource(R.string.no_value)
                ListRow(
                    title = change.key.name,
                    text = "${change.key.table.cli}, ${formatTime(context, change.time)}\n${change.from?.take(80) ?: none} → ${change.to?.take(80) ?: none}",
                    position = Position.of(index, changes.size),
                    onClick = { open = SettingValue(change.key, change.to) },
                )
            }
        }
    }
    open?.let { KeySheet(it, onDismiss = { open = null }, useKey = useKey) }
}

@Composable
private fun KeySheet(row: SettingValue, onDismiss: () -> Unit, useKey: (SettingKey) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(row.key.name, style = MaterialTheme.typography.titleLarge)
                    Text(row.key.table.cli, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (row.hidden) stringResource(R.string.value_hidden) else row.value?.take(2_000) ?: stringResource(R.string.no_value), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Button(onClick = { useKey(row.key) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.explorer_use)) }
            FilledTonalButton(onClick = {
                scope.launch { clipboard.copy(context, row.key.name, messages) }
                onDismiss()
            }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.explorer_copy_key)) }
            if (row.value != null && !row.hidden) {
                FilledTonalButton(onClick = {
                    scope.launch { clipboard.copy(context, row.value, messages) }
                    onDismiss()
                }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.explorer_copy_value)) }
            }
            SheetEnd()
        }
    }
}

suspend fun Clipboard.copy(context: Context, text: String, messages: Messages, secret: Boolean = false) {
    val clip = ClipData.newPlainText("AppSet", text)
    // Keeps a secret out of the preview Android shows after copying.
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    setClipEntry(ClipEntry(clip))
    // From Android 13 on the system confirms a copy by itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) messages.show(context.getString(R.string.copied))
}
