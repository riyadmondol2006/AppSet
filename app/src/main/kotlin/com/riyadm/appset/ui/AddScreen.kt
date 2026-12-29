package com.riyadm.appset.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.core.AccessibilityServices
import com.riyadm.appset.core.AfterUse
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.Rule
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingTable
import com.riyadm.appset.core.Validation
import com.riyadm.appset.data.InstalledApp
import com.riyadm.appset.data.Profiles
import com.riyadm.appset.system.SettingValue
import com.riyadm.appset.system.ShizukuState
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.roundToInt

/** Presets, known settings, and a way to enter anything else, for one app or several at once. */
@Composable
fun AddScreen(packages: List<String>, back: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val profiles by graph.stores.profiles.data.collectAsStateWithLifecycle(Profiles())
    val shizuku by graph.shizuku.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable(stateSaver = RuleSaver) { mutableStateOf(null) }

    // For several apps a setting only counts as added when all of them have it.
    val taken = remember(profiles, packages) {
        packages.map { name -> profiles[name]?.rules.orEmpty().mapTo(HashSet(), Rule::key) as Set<SettingKey> }.reduceOrNull { a, b -> a intersect b }.orEmpty()
    }

    fun add(rules: List<Rule>) {
        graph.scope.launch {
            for (name in packages) {
                val label = graph.apps.find(name)?.label.orEmpty()
                graph.stores.editProfile(name, label) { profile ->
                    val existing = profile.rules.mapTo(HashSet(), Rule::key)
                    val new = rules.filter { it.key !in existing }.map { it.copy(id = UUID.randomUUID().toString()) }
                    // The first settings of an app also switch it to automatic. That is what people expect.
                    profile.copy(rules = profile.rules + new, automatic = if (profile.rules.isEmpty()) true else profile.automatic)
                }
            }
        }
        if (packages.size > 1) messages.show(context.resources.getQuantityString(R.plurals.added_to_apps, packages.size, packages.size))
        back()
    }

    Page(
        title = stringResource(R.string.add_title),
        onBack = back,
        belowTitle = { Column(Modifier.padding(bottom = 6.dp)) { SearchField(query, { query = it }, stringResource(R.string.search_settings)) } },
    ) {
        fun matches(vararg texts: String) = query.isBlank() || texts.any { it.contains(query.trim(), ignoreCase = true) }

        val presets = Catalog.presets.filter { matches(context.getString(it.title), context.getString(it.about)) }
        if (presets.isNotEmpty()) {
            section(R.string.add_presets)
            itemsIndexed(presets, key = { _, preset -> preset.id }) { index, preset ->
                val rules = remember(preset) { Catalog.rules(context, preset) }
                val added = rules.all { it.key in taken }
                ListRow(
                    title = stringResource(preset.title),
                    text = stringResource(preset.about) + preset.warning?.let { "\n" + stringResource(it) }.orEmpty(),
                    position = Position.of(index, presets.size),
                    leading = { RowIcon(preset.icon) },
                    trailing = if (added) ({ Tag(stringResource(R.string.already_added)) }) else null,
                    enabled = !added,
                    onClick = { add(rules) },
                )
            }
        }
        for (group in CatalogGroup.entries) {
            val items = Catalog.items.filter { it.group == group && !it.hidden && matches(context.getString(it.title), it.key.name) }
            if (items.isEmpty()) continue
            section(group.title)
            itemsIndexed(items, key = { _, item -> item.key.toString() }) { index, item ->
                val added = item.key in taken
                ListRow(
                    title = stringResource(item.title),
                    text = if (item.needsShizuku && shizuku != ShizukuState.READY) stringResource(R.string.needs_shizuku) else null,
                    position = Position.of(index, items.size),
                    trailing = if (added) ({ Tag(stringResource(R.string.already_added)) }) else null,
                    enabled = !added,
                    onClick = { editing = Catalog.rule(context, item.key, item.default) },
                )
            }
        }
        section(R.string.add_custom)
        item(key = "custom") {
            ListRow(
                title = query.trim().takeIf { it.isNotEmpty() && Validation.isKeyName(it) } ?: stringResource(R.string.new_setting),
                text = stringResource(R.string.add_custom_about),
                position = Position.ONLY,
                leading = { RowIcon(Icons.Rounded.Edit) },
                onClick = {
                    val name = query.trim().takeIf(Validation::isKeyName).orEmpty()
                    editing = Rule(UUID.randomUUID().toString(), SettingKey(SettingTable.GLOBAL, name), "", "")
                },
            )
        }
    }

    editing?.let { rule ->
        RuleSheet(
            rule = rule,
            isNew = true,
            taken = taken,
            onDismiss = { editing = null },
            onDelete = null,
            onSave = { saved ->
                editing = null
                add(listOf(saved) + Catalog.companions(context, saved, taken))
            },
        )
    }
}

/** Keeps the setting being edited when the phone is rotated. */
val RuleSaver: Saver<Rule?, String> = Saver(
    save = { rule -> rule?.let { Json.encodeToString(Rule.serializer(), it) } ?: "" },
    restore = { text -> text.takeIf(String::isNotEmpty)?.let { Json.decodeFromString(Rule.serializer(), it) } },
)

/** Edits one setting. Known settings get buttons and sliders, all others get text fields. */
@Composable
fun RuleSheet(rule: Rule, isNew: Boolean, taken: Set<SettingKey>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (Rule) -> Unit) {
    // What was typed for one setting must never end up in another.
    key(rule.id) { RuleEditor(rule, isNew, taken, onDismiss, onDelete, onSave) }
}

@Composable
private fun RuleEditor(rule: Rule, isNew: Boolean, taken: Set<SettingKey>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (Rule) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val item = Catalog.find(rule.key)
    var table by rememberSaveable(rule.id) { mutableStateOf(rule.key.table) }
    var name by rememberSaveable(rule.id) { mutableStateOf(rule.key.name) }
    var label by rememberSaveable(rule.id) { mutableStateOf(if (rule.label == rule.key.name) "" else rule.label) }
    var value by rememberSaveable(rule.id) { mutableStateOf(rule.value) }
    var fixed by rememberSaveable(rule.id) { mutableStateOf(rule.after is AfterUse.Fixed) }
    var after by rememberSaveable(rule.id) { mutableStateOf((rule.after as? AfterUse.Fixed)?.value.orEmpty()) }

    val key = SettingKey(table, name.trim())
    val keys by produceState<List<SettingValue>>(emptyList(), table) { this.value = if (item == null) graph.settings.list(table) else emptyList() }
    val state by produceState<SettingValue?>(null, key) { this.value = if (key.name.isEmpty()) null else graph.settings.current(key) }
    val current = state?.value
    val valid = key.name.isNotEmpty() && Validation.isKeyName(key.name) && key !in taken

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                if (item != null) stringResource(item.title) else stringResource(if (isNew) R.string.new_setting else R.string.edit_setting),
                style = MaterialTheme.typography.headlineSmall,
            )
            if (item != null) {
                Text(
                    stringResource(R.string.current_value, if (state?.hidden == true) stringResource(R.string.value_hidden) else Catalog.describe(context, key, current)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ValueEditor(item, value) { value = it }
            } else {
                CustomKeyFields(table, { table = it }, name, { name = it }, key, key in taken, keys, current) { value = it }
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(R.string.field_value)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(60) },
                    label = { Text(stringResource(R.string.field_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column {
                Text(stringResource(R.string.field_after), style = MaterialTheme.typography.titleSmall)
                RadioRow(stringResource(R.string.after_original), !fixed) { fixed = false }
                RadioRow(stringResource(R.string.after_fixed), fixed) {
                    fixed = true
                    if (after.isEmpty()) after = current.orEmpty()
                }
            }
            if (fixed) {
                if (item != null && item.kind !is ValueKind.Text) {
                    ValueEditor(item, after) { after = it }
                } else {
                    OutlinedTextField(
                        value = after,
                        onValueChange = { after = it },
                        label = { Text(stringResource(R.string.field_after_value)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
                Button(
                    onClick = {
                        onSave(
                            rule.copy(
                                key = key,
                                label = if (item != null) rule.label else label.trim().ifEmpty { key.name },
                                value = value.trim(),
                                after = if (fixed) AfterUse.Fixed(after.trim()) else AfterUse.Original,
                            ),
                        )
                    },
                    enabled = valid,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) { Text(stringResource(if (isNew) R.string.add else R.string.save)) }
            }
            SheetEnd()
        }
    }
}

@Composable
private fun CustomKeyFields(
    table: SettingTable,
    onTable: (SettingTable) -> Unit,
    name: String,
    onName: (String) -> Unit,
    key: SettingKey,
    duplicate: Boolean,
    keys: List<SettingValue>,
    current: String?,
    useValue: (String) -> Unit,
) {
    val tables = listOf(SettingTable.SYSTEM to R.string.table_system, SettingTable.SECURE to R.string.table_secure, SettingTable.GLOBAL to R.string.table_global)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        tables.forEachIndexed { index, (option, title) ->
            SegmentedButton(
                selected = table == option,
                onClick = { onTable(option) },
                shape = SegmentedButtonDefaults.itemShape(index, tables.size),
                icon = {},
            ) { Text(stringResource(title), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
    val exists = keys.any { it.key == key }
    val malformed = key.name.isNotEmpty() && !Validation.isKeyName(key.name)
    OutlinedTextField(
        value = name,
        onValueChange = onName,
        label = { Text(stringResource(R.string.field_key)) },
        singleLine = true,
        isError = malformed || duplicate,
        supportingText = {
            when {
                malformed -> Text(stringResource(R.string.key_invalid))
                duplicate -> Text(stringResource(R.string.key_duplicate))
                key.name.isEmpty() -> Unit
                exists || current != null -> Text(stringResource(R.string.current_value, current ?: stringResource(R.string.no_value)), maxLines = 2, overflow = TextOverflow.Ellipsis)
                keys.isNotEmpty() -> Text(stringResource(R.string.key_not_on_phone))
            }
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        modifier = Modifier.fillMaxWidth(),
    )
    val suggestions = remember(keys, key.name) {
        if (key.name.length < 2 || keys.any { it.key == key }) emptyList() else keys.filter { it.key.name.contains(key.name, ignoreCase = true) }.take(5)
    }
    if (suggestions.isNotEmpty()) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Column {
                suggestions.forEach { suggestion ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onName(suggestion.key.name)
                                useValue(suggestion.value.orEmpty())
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(suggestion.key.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            suggestion.value ?: stringResource(R.string.no_value),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ValueEditor(item: CatalogItem, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    when (val kind = item.kind) {
        is ValueKind.Choice -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Keep showing a value from this phone that is not one of the usual ones.
            val known = kind.options.any { it.value.toDoubleOrNull() == value.toDoubleOrNull() && (it.value == value || value.toDoubleOrNull() != null) }
            kind.options.forEach { option ->
                val same = option.value == value || (value.toDoubleOrNull() != null && option.value.toDoubleOrNull() == value.toDoubleOrNull())
                FilterChip(selected = same, onClick = { onChange(option.value) }, label = { Text(Catalog.label(context, option)) })
            }
            if (!known && value.isNotEmpty()) FilterChip(selected = true, onClick = {}, label = { Text(value) })
        }
        is ValueKind.Slider -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Slider(
                value = value.toFloatOrNull()?.coerceIn(kind.min.toFloat(), kind.max.toFloat()) ?: kind.min.toFloat(),
                onValueChange = { onChange(it.roundToInt().toString()) },
                valueRange = kind.min.toFloat()..kind.max.toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(Catalog.describe(context, item.key, value), style = MaterialTheme.typography.titleMedium)
        }
        ValueKind.Services -> ServicesEditor(value, onChange)
        ValueKind.Text -> OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(stringResource(R.string.field_value)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Lets the user keep some accessibility services running and switches off the rest. */
@Composable
private fun ServicesEditor(value: String, onChange: (String) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val running by produceState<List<String>?>(null) {
        this.value = AccessibilityServices.parse(graph.settings.valueOf(Keys.ACCESSIBILITY_SERVICES))
    }
    val kept = AccessibilityServices.parse(value)
    val all = (running.orEmpty() + kept).distinctBy(AccessibilityServices::normalize)
    Text(stringResource(R.string.services_keep), style = MaterialTheme.typography.titleSmall)
    if (running != null && all.isEmpty()) {
        Text(stringResource(R.string.services_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    all.forEach { service ->
        val name = remember(service) {
            runCatching {
                val info = context.packageManager.getServiceInfo(android.content.ComponentName.unflattenFromString(service)!!, 0)
                info.loadLabel(context.packageManager).toString()
            }.getOrDefault(service.substringBefore('/'))
        }
        val keep = AccessibilityServices.contains(value, service)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(keep, role = Role.Checkbox) {
                    val normal = AccessibilityServices.normalize(service)
                    onChange(AccessibilityServices.format(if (keep) kept.filterNot { AccessibilityServices.normalize(it) == normal } else kept + service))
                }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Checkbox(checked = keep, onCheckedChange = null)
            Text(name, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Chooses one app for a key found elsewhere, or several apps to copy a profile to. */
@Composable
fun PickAppsScreen(route: PickAppsRoute, back: () -> Unit, openProfile: (String) -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val messages = LocalMessages.current
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val profiles by graph.stores.profiles.data.collectAsStateWithLifecycle(Profiles())
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var target by remember { mutableStateOf<InstalledApp?>(null) }
    val several = route.source != null
    val list = apps.orEmpty()
        .filter { it.packageName != route.source }
        .distinctBy { it.packageName }
        .filter { app -> query.isNotBlank() || !app.isSystem || profiles[app.packageName] != null }
        .filter { query.isBlank() || it.label.contains(query.trim(), true) || it.packageName.contains(query.trim(), true) }

    Page(
        title = stringResource(if (several) R.string.copy_to_apps else R.string.choose_app),
        onBack = back,
        actions = {
            if (several) {
                TextButton(
                    enabled = selected.isNotEmpty(),
                    onClick = {
                        val source = profiles[route.source!!]
                        val names = selected
                        graph.scope.launch {
                            if (source != null) {
                                for (name in names) {
                                    graph.stores.editProfile(name, graph.apps.find(name)?.label.orEmpty()) { profile ->
                                        val keys = source.rules.mapTo(HashSet(), Rule::key)
                                        source.copy(
                                            packageName = name,
                                            pausedUntil = 0,
                                            rules = profile.rules.filter { it.key !in keys } + source.rules.map { it.copy(id = UUID.randomUUID().toString()) },
                                        )
                                    }
                                }
                            }
                        }
                        messages.show(context.resources.getQuantityString(R.plurals.copied_to_apps, names.size, names.size))
                        back()
                    },
                ) { Text(stringResource(R.string.copy)) }
            }
        },
        belowTitle = { Column(Modifier.padding(bottom = 6.dp)) { SearchField(query, { query = it }, stringResource(R.string.search_apps)) } },
    ) {
        itemsIndexed(list, key = { _, app -> app.id }) { index, app ->
            AppRow(
                app = app,
                position = Position.of(index, list.size),
                text = null,
                selected = app.packageName in selected,
                onClick = {
                    if (several) {
                        selected = if (app.packageName in selected) selected - app.packageName else selected + app.packageName
                    } else {
                        target = app
                    }
                },
            )
        }
    }

    val app = target
    if (app != null && route.key != null && route.table != null) {
        val key = SettingKey(SettingTable.valueOf(route.table), route.key)
        val rules = profiles[app.packageName]?.rules.orEmpty()
        val existing = rules.firstOrNull { it.key == key }
        val initial by produceState<Rule?>(null, key, existing) {
            value = existing ?: Catalog.rule(context, key, Catalog.find(key)?.default ?: graph.settings.valueOf(key).orEmpty())
        }
        initial?.let { rule ->
            RuleSheet(
                rule = rule,
                isNew = existing == null,
                taken = rules.filter { it.id != existing?.id }.mapTo(HashSet(), Rule::key),
                onDismiss = { target = null },
                onDelete = null,
                onSave = { saved ->
                    target = null
                    graph.scope.launch {
                        graph.stores.editProfile(app.packageName, app.label) { profile ->
                            profile.copy(
                                rules = if (existing != null) profile.rules.map { if (it.id == existing.id) saved else it } else profile.rules + saved,
                                automatic = if (profile.rules.isEmpty()) true else profile.automatic,
                            )
                        }
                    }
                    openProfile(app.packageName)
                },
            )
        }
    }
}
