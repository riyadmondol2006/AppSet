package com.riyadm.appset.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.riyadm.appset.R
import com.riyadm.appset.system.ShizukuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(openGrant: () -> Unit, openDetect: () -> Unit, finish: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val access by graph.access.state.collectAsStateWithLifecycle()
    val askNotifications = rememberNotificationRequest()
    val done = {
        graph.scope.launch { graph.stores.prefs.updateData { it.copy(setupDone = true) } }
        finish()
    }

    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(
            Modifier.weight(1f).widthIn(max = ContentMaxWidth),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = 8.dp).padding(top = 12.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pixels = with(LocalDensity.current) { 72.dp.roundToPx() }
                    val icon = remember { context.packageManager.getApplicationIcon(context.packageName).toBitmap(pixels, pixels).asImageBitmap() }
                    Image(icon, null, Modifier.size(72.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.displaySmall)
                    Text(stringResource(R.string.setup_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { SetupRow(Icons.Rounded.Key, R.string.access_write, R.string.setup_required, access.writeSettings, Position.FIRST, openGrant) }
            item {
                // Usage access comes with the main permission. Opening apps the normal way feels
                // instant only with accessibility, so this is not done until both are on.
                val text = if (access.usage) R.string.setup_detect_faster else R.string.setup_recommended
                SetupRow(Icons.Rounded.Visibility, R.string.access_detect, text, access.accessibility, Position.MIDDLE, openDetect)
            }
            item { SetupRow(Icons.Rounded.Notifications, R.string.access_notifications, R.string.setup_recommended, access.notifications, Position.MIDDLE, askNotifications) }
            item { SetupRow(Icons.Rounded.BatteryChargingFull, R.string.access_battery, R.string.setup_optional, access.batteryUnrestricted, Position.LAST) { context.askToRunInBackground() } }
        }
        Column(
            Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (access.writeSettings) {
                Button(onClick = done, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.setup_start)) }
            } else {
                Button(onClick = openGrant, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.status_continue)) }
                TextButton(onClick = done) { Text(stringResource(R.string.setup_skip)) }
            }
        }
    }
}

@Composable
private fun SetupRow(icon: ImageVector, title: Int, text: Int, ok: Boolean, position: Position, onClick: () -> Unit) {
    ListRow(
        title = stringResource(title),
        text = stringResource(if (ok) R.string.done else text),
        position = position,
        leading = { RowIcon(icon) },
        trailing = if (ok) ({ Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) }) else null,
        onClick = if (ok) null else onClick,
    )
}

/** Explains the one permission that needs a computer or Shizuku, and notices when it arrives. */
@Composable
fun GrantScreen(back: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val messages = LocalMessages.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val access by graph.access.state.collectAsStateWithLifecycle()
    val shizuku by graph.shizuku.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (!graph.access.refresh().writeSettings) delay(1_000)
        }
    }

    Page(title = stringResource(R.string.grant_title), onBack = back) {
        if (access.writeSettings) {
            item(key = "done") {
                EmptyState(Icons.Rounded.CheckCircle, stringResource(R.string.done), stringResource(R.string.grant_done)) {
                    Button(onClick = back) { Text(stringResource(R.string.status_continue)) }
                }
            }
            return@Page
        }
        item(key = "intro") { Paragraph(R.string.grant_text) }
        section(R.string.grant_shizuku)
        item(key = "shizuku") {
            Tile(Position.ONLY) {
                Column(Modifier.padding(18.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(stringResource(if (shizuku == ShizukuState.NOT_INSTALLED) R.string.setup_optional else shizukuText(shizuku)), style = MaterialTheme.typography.bodyLarge)
                    Button(
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 52.dp),
                        onClick = {
                            if (shizuku == ShizukuState.READY) {
                                scope.launch {
                                    busy = true
                                    graph.access.grantWithShizuku()?.let { messages.show(context.getString(R.string.grant_failed, it)) }
                                    busy = false
                                }
                            } else {
                                openShizuku(graph, context, shizuku)
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                when (shizuku) {
                                    ShizukuState.READY -> R.string.grant_shizuku_button
                                    ShizukuState.NOT_INSTALLED -> R.string.grant_shizuku_install
                                    ShizukuState.NOT_ALLOWED -> R.string.grant_shizuku_connect
                                    else -> R.string.grant_shizuku_open
                                },
                            ),
                        )
                    }
                }
            }
        }
        section(R.string.grant_computer)
        item(key = "computer") {
            Tile(Position.ONLY) {
                Column(Modifier.padding(18.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Step(1, stringResource(R.string.grant_step_1))
                    Step(2, stringResource(R.string.grant_step_2))
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        SelectionContainer {
                            Text(
                                graph.access.adbCommand,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                            )
                        }
                    }
                    FilledTonalButton(onClick = { scope.launch { clipboard.copy(context, graph.access.adbCommand, messages) } }, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.copy)) }
                    Text(stringResource(R.string.grant_step_xiaomi), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.grant_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(26.dp)) {
            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                Text("$number", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, textAlign = TextAlign.Center)
            }
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Paragraph(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Lets the user pick how AppSet finds out which app is open. Both can be on at the same time. */
@Composable
fun DetectScreen(back: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val access by graph.access.state.collectAsStateWithLifecycle()
    val shizuku by graph.shizuku.state.collectAsStateWithLifecycle()

    Page(title = stringResource(R.string.detect_title), onBack = back) {
        item(key = "intro") { Paragraph(R.string.detect_intro) }
        gap(8.dp)
        item(key = "accessibility") {
            DetectCard(R.string.detect_accessibility, R.string.detect_accessibility_about, access.accessibility, R.string.detect_disclosure) {
                scope.launch {
                    // Without the main permission Android only lets the user do this by hand.
                    if (!access.writeSettings || !graph.access.enableWatcher()) context.openSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }
        if (!access.writeSettings && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item(key = "restricted") { Paragraph(R.string.detect_restricted) }
        }
        gap(12.dp)
        item(key = "usage") {
            DetectCard(R.string.detect_usage, R.string.detect_usage_about, access.usage, null) {
                scope.launch {
                    if (shizuku == ShizukuState.READY && graph.access.grantUsageWithShizuku()) return@launch
                    context.openSafely(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
            }
        }
    }
}

@Composable
private fun DetectCard(title: Int, about: Int, enabled: Boolean, disclosure: Int?, onEnable: () -> Unit) {
    Tile(Position.ONLY) {
        Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (enabled) Tag(stringResource(R.string.detect_enabled))
            }
            Text(stringResource(about), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (disclosure != null && !enabled) Text(stringResource(disclosure), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!enabled) Button(onClick = onEnable, modifier = Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.detect_enable)) }
        }
    }
}
