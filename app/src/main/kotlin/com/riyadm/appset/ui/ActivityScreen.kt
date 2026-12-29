package com.riyadm.appset.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.data.History
import com.riyadm.appset.data.HistoryEntry
import com.riyadm.appset.data.HistoryKind
import com.riyadm.appset.session.Coordinator
import com.riyadm.appset.session.messageOf
import kotlinx.coroutines.launch

@Composable
fun ActivityScreen(openProfile: (String) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val ledger by graph.coordinator.ledger.collectAsStateWithLifecycle()
    val history by graph.stores.history.data.collectAsStateWithLifecycle(History())
    val days = remember(history) { history.entries.groupBy { formatDay(context, it.time) }.toList() }

    Page(
        title = stringResource(R.string.nav_activity),
        actions = {
            if (history.entries.isNotEmpty()) {
                IconButton(onClick = { graph.scope.launch { graph.stores.history.updateData { History() } } }) {
                    Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.activity_clear))
                }
            }
        },
    ) {
        section(R.string.activity_now)
        if (ledger.held.isEmpty()) {
            item(key = "nothing") {
                ListRow(
                    title = stringResource(R.string.activity_nothing),
                    text = stringResource(R.string.activity_nothing_about),
                    position = Position.ONLY,
                    leading = { RowIcon(Icons.Rounded.Check) },
                )
            }
        } else {
            itemsIndexed(ledger.held, key = { _, held -> "held-${held.key}" }) { index, held ->
                val stuck = held.stuck
                ListRow(
                    title = "${held.label}: ${Catalog.describe(context, held.key, held.applied)}",
                    text = if (stuck != null) {
                        stringResource(R.string.activity_stuck, stringResource(messageOf(stuck)))
                    } else {
                        stringResource(R.string.activity_was, Catalog.describe(context, held.key, held.restoreTo))
                    },
                    textColor = if (stuck != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    position = if (index == 0) Position.FIRST else Position.MIDDLE,
                    leading = { RowIcon(Icons.Rounded.Tune, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) },
                )
            }
            item(key = "restore") {
                ListRow(
                    title = stringResource(if (ledger.held.any { it.stuck != null }) R.string.try_again else R.string.restore_now),
                    position = Position.LAST,
                    leading = { RowIcon(Icons.Rounded.SettingsBackupRestore) },
                    onClick = { graph.scope.launch { graph.coordinator.restoreAll(includingTile = true) } },
                )
            }
        }

        if (days.isEmpty()) {
            section(R.string.activity_history)
            item(key = "empty") { EmptyState(Icons.Rounded.History, stringResource(R.string.activity_empty), stringResource(R.string.activity_nothing_about)) }
        }
        days.forEach { (day, entries) ->
            item(key = "day-$day") { SectionTitle(day) }
            itemsIndexed(entries, contentType = { _, _ -> "history" }) { index, entry ->
                HistoryRow(entry, Position.of(index, entries.size), openProfile)
            }
        }
    }
}

private const val SHOWN_NAMES = 4

@Composable
private fun HistoryRow(entry: HistoryEntry, position: Position, openProfile: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val label = entry.label.ifBlank { stringResource(R.string.history_generic) }
    val title = when (entry.kind) {
        HistoryKind.APPLIED -> stringResource(R.string.history_applied, label)
        HistoryKind.RESTORED -> stringResource(R.string.history_restored, label)
        HistoryKind.REPAIRED -> stringResource(R.string.history_repaired)
        HistoryKind.RESCUED -> stringResource(R.string.history_wipe)
        HistoryKind.PROBLEM -> stringResource(R.string.history_problem, label)
    }
    val all = entry.settings.map { name -> Catalog.items.firstOrNull { it.key.name == name }?.let { context.getString(it.title) } ?: name }
    val names = if (all.size <= SHOWN_NAMES) all.joinToString() else stringResource(R.string.and_more, all.take(SHOWN_NAMES).joinToString(), all.size - SHOWN_NAMES)
    val about = when {
        entry.kind == HistoryKind.RESCUED -> pluralStringResource(R.plurals.history_wipe_about, all.size, all.size)
        entry.detail != null -> "$names. ${entry.detail}"
        entry.kind == HistoryKind.REPAIRED -> "$names. ${stringResource(R.string.history_repaired_about)}"
        else -> names
    }
    ListRow(
        title = title,
        text = about,
        position = position,
        leading = {
            when (entry.kind) {
                HistoryKind.APPLIED -> RowIcon(Icons.Rounded.Tune, colors.primaryContainer, colors.onPrimaryContainer)
                HistoryKind.RESTORED -> RowIcon(Icons.Rounded.SettingsBackupRestore)
                HistoryKind.REPAIRED, HistoryKind.RESCUED -> RowIcon(Icons.Rounded.Healing, colors.tertiaryContainer, colors.onTertiaryContainer)
                HistoryKind.PROBLEM -> RowIcon(Icons.Rounded.PriorityHigh, colors.errorContainer, colors.onErrorContainer)
            }
        },
        trailing = {
            Text(
                android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(entry.time)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        },
        onClick = if (entry.packageName.isNotEmpty() && entry.packageName != Coordinator.DEVELOPER_SWITCH) ({ openProfile(entry.packageName) }) else null,
    )
}
