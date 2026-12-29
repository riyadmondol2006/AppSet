package com.riyadm.appset.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riyadm.appset.Graph
import com.riyadm.appset.R
import com.riyadm.appset.core.Pause
import kotlinx.coroutines.delay

val LocalGraph = staticCompositionLocalOf<Graph> { error("No graph") }
val LocalMessages = staticCompositionLocalOf<Messages> { error("No messages") }

/** Shows a short message at the bottom of the screen, optionally with one action. */
fun interface Messages {
    fun show(text: String, action: String?, onAction: () -> Unit)
    fun show(text: String) = show(text, null) {}
}

val ContentMaxWidth: Dp = 680.dp

/** Where an item sits in a group of rows. Decides which of its corners are round. */
enum class Position { ONLY, FIRST, MIDDLE, LAST;

    val shape: Shape
        get() = when (this) {
            ONLY -> RoundedCornerShape(OUTER)
            FIRST -> RoundedCornerShape(OUTER, OUTER, INNER, INNER)
            MIDDLE -> RoundedCornerShape(INNER)
            LAST -> RoundedCornerShape(INNER, INNER, OUTER, OUTER)
        }

    companion object {
        private val OUTER = 22.dp
        private val INNER = 5.dp

        fun of(index: Int, count: Int): Position = when {
            count <= 1 -> ONLY
            index == 0 -> FIRST
            index == count - 1 -> LAST
            else -> MIDDLE
        }
    }
}

/** A page with a title bar and a scrolling column that stays readable on wide screens. */
@Composable
fun Page(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    state: LazyListState = rememberLazyListState(),
    bottomBar: @Composable () -> Unit = {},
    belowTitle: @Composable (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    // On a phone held sideways a fixed search bar would leave no room for the list.
    val pinned = LocalConfiguration.current.screenHeightDp >= 480
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background), horizontalAlignment = Alignment.CenterHorizontally) {
                TopAppBar(
                    // Lines up with the content below on wide screens.
                    modifier = Modifier.widthIn(max = ContentMaxWidth + 32.dp),
                    title = {
                        Text(
                            title,
                            style = if (onBack == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                            }
                        }
                    },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.background,
                    ),
                    scrollBehavior = scroll,
                )
                if (belowTitle != null && pinned) {
                    Box(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(Modifier.widthIn(max = ContentMaxWidth + 32.dp).padding(horizontal = 16.dp)) { belowTitle() }
                    }
                }
            }
        },
        bottomBar = bottomBar,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 16.dp,
                end = padding.calculateEndPadding(direction) + 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (belowTitle != null && !pinned) item(key = "below-title") { Box(Modifier.widthIn(max = ContentMaxWidth)) { belowTitle() } }
            content()
        }
    }
}

fun LazyListScope.section(@StringRes title: Int, key: Any = title) = item(key = "section-$key", contentType = "section") {
    SectionTitle(stringResource(title))
}

fun LazyListScope.gap(height: Dp = 16.dp) = item(contentType = "gap") { Spacer(Modifier.size(height)) }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .widthIn(max = ContentMaxWidth)
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 22.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

@Composable
fun Tile(
    position: Position,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        shape = position.shape,
        color = color,
        modifier = modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
    ) { Box(content = content) }
}

/** The one row everything is built from: icon, title, explanation, and something at the end. */
@Composable
fun ListRow(
    title: String,
    position: Position,
    modifier: Modifier = Modifier,
    text: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    titleMaxLines: Int = 2,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Tile(position, color = color) {
        val click = when {
            onClick == null || !enabled -> Modifier
            onLongClick != null -> Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick)
            else -> Modifier.clickable(onClick = onClick)
        }
        RowBody(title, text, leading, trailing, enabled, titleMaxLines, textColor, modifier.semantics { if (selected != null) this.selected = selected }.then(click))
    }
}

@Composable
private fun RowBody(
    title: String,
    text: String?,
    leading: @Composable (() -> Unit)?,
    trailing: @Composable (() -> Unit)?,
    enabled: Boolean,
    titleMaxLines: Int,
    textColor: Color,
    modifier: Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val alpha = if (enabled) 1f else 0.5f
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(hyphens = Hyphens.Auto),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (!text.isNullOrBlank()) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = textColor.copy(alpha = alpha))
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    position: Position,
    text: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Tile(position) {
        RowBody(
            title = title,
            text = text,
            leading = icon?.let { { RowIcon(it) } },
            trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
            enabled = enabled,
            titleMaxLines = 3,
            textColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        )
    }
}

@Composable
fun RadioRow(title: String, selected: Boolean, text: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun RowIcon(
    icon: ImageVector,
    background: Color = MaterialTheme.colorScheme.secondaryContainer,
    tint: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Surface(shape = CircleShape, color = background, modifier = Modifier.size(42.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
    }
}

/** A short label such as "On now". */
@Composable
fun Tag(text: String, color: Color = MaterialTheme.colorScheme.primaryContainer, onColor: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    Surface(shape = CircleShape, color = color) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = onColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 132.dp).padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, action: @Composable (() -> Unit)? = null) {
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowIcon(icon)
        Spacer(Modifier.size(6.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.size(8.dp))
            action()
        }
    }
}

/** The sheet itself already stays clear of the system bars and the keyboard. */
@Composable
fun SheetEnd() {
    Spacer(Modifier.size(16.dp))
}

/** True while [until] lies ahead, and updates itself the moment it has passed. */
@Composable
fun isPausedNow(until: Long): Boolean {
    val paused by produceState(Pause.isPaused(until, System.currentTimeMillis()), until) {
        value = Pause.isPaused(until, System.currentTimeMillis())
        while (value && until != Pause.UNTIL_RESUMED) {
            delay((until - System.currentTimeMillis()).coerceIn(50, 60_000))
            value = Pause.isPaused(until, System.currentTimeMillis())
        }
    }
    return paused
}
