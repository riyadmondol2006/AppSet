package com.riyadm.appset.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.riyadm.appset.R
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable data object SetupRoute
@Serializable data object AppsRoute
@Serializable data object ActivityRoute
@Serializable data object ToolsRoute
@Serializable data object SettingsRoute
@Serializable data object GrantRoute
@Serializable data object DetectRoute
@Serializable data object UpdatesRoute
@Serializable data object DeveloperRoute
@Serializable data object ExplorerRoute
@Serializable data object MonitorRoute
@Serializable data class ProfileRoute(val packageName: String, val user: Long = -1)

/** [packages] is a comma separated list, since settings can be added to several apps at once. */
@Serializable data class AddRoute(val packages: String)

/** Copies the settings of [source] to other apps, or adds the key [key] of [table] to one. */
@Serializable data class PickAppsRoute(val source: String? = null, val table: String? = null, val key: String? = null)

private data class Tab(val route: Any, val type: KClass<*>, val icon: ImageVector, val title: Int)

private val tabs = listOf(
    Tab(AppsRoute, AppsRoute::class, Icons.Rounded.Apps, R.string.nav_apps),
    Tab(ActivityRoute, ActivityRoute::class, Icons.Rounded.History, R.string.nav_activity),
    Tab(ToolsRoute, ToolsRoute::class, Icons.Rounded.Build, R.string.nav_tools),
    Tab(SettingsRoute, SettingsRoute::class, Icons.Rounded.Settings, R.string.nav_settings),
)

@Composable
fun AppSetUi(startWithSetup: Boolean, destination: String?, onDestinationHandled: () -> Unit) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val messages = remember {
        Messages { text, action, onAction ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(text, action, duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onAction()
            }
        }
    }
    // Decided once: finishing the setup must not rebuild the whole navigation under the user.
    val start: Any = remember { if (startWithSetup) SetupRoute else AppsRoute }

    LaunchedEffect(destination) {
        if (destination == MainActivity.OPEN_UPDATES) nav.navigate(UpdatesRoute) { launchSingleTop = true }
        if (destination != null) onDestinationHandled()
    }

    val entry by nav.currentBackStackEntryAsState()
    val currentTab = tabs.firstOrNull { tab -> entry?.destination?.hasRoute(tab.type) == true }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    CompositionLocalProvider(LocalMessages provides messages) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize()) {
                if (wide && currentTab != null) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.background, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                            tabs.forEach { tab ->
                                NavigationRailItem(
                                    selected = tab == currentTab,
                                    onClick = { nav.openTab(tab) },
                                    icon = { Icon(tab.icon, null) },
                                    label = { TabLabel(tab) },
                                )
                            }
                        }
                    }
                }
                val content = if (wide && currentTab != null) {
                    Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                } else {
                    Modifier.weight(1f)
                }
                Column(content) {
                    val bottomBar = !wide && currentTab != null && !keyboardOpen
                    Box(Modifier.weight(1f)) {
                        val hostModifier = if (bottomBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier
                        Routes(nav, start, hostModifier)
                        SnackbarHost(
                            snackbar,
                            Modifier.align(Alignment.BottomCenter).then(
                                if (bottomBar) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                            ),
                        )
                    }
                    if (bottomBar) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            tabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = tab == currentTab,
                                    onClick = { nav.openTab(tab) },
                                    icon = { Icon(tab.icon, null) },
                                    label = { TabLabel(tab) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Four labels share one line, so they only grow as far as there is room for all of them. */
@Composable
private fun TabLabel(tab: Tab) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        Text(stringResource(tab.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun NavHostController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(AppsRoute) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun Routes(nav: NavHostController, start: Any, modifier: Modifier) {
    // A second quick tap arrives while the screen is already leaving. It must not close another one.
    fun whenSettled(action: () -> Unit) {
        if (nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) action()
    }

    fun back() = whenSettled { nav.popBackStack() }

    fun go(route: Any) = whenSettled { nav.navigate(route) { launchSingleTop = true } }

    val graph = LocalGraph.current
    val duration = 260
    NavHost(
        navController = nav,
        startDestination = start,
        modifier = modifier,
        enterTransition = {
            if (isTabSwitch()) fadeIn(tween(160)) else slideInHorizontally(tween(duration)) { it / 6 } + fadeIn(tween(duration))
        },
        exitTransition = { fadeOut(tween(if (isTabSwitch()) 100 else 140)) },
        popEnterTransition = { fadeIn(tween(duration)) },
        popExitTransition = {
            if (isTabSwitch()) fadeOut(tween(100)) else slideOutHorizontally(tween(duration)) { it / 6 } + fadeOut(tween(160))
        },
    ) {
        composable<SetupRoute> {
            SetupScreen(
                openGrant = { go(GrantRoute) },
                openDetect = { go(DetectRoute) },
                finish = { nav.navigate(AppsRoute) { popUpTo(nav.graph.findStartDestination().id) { inclusive = true } } },
            )
        }
        composable<AppsRoute> {
            AppsScreen(
                openProfile = { app -> go(ProfileRoute(app.packageName, graph.apps.serialOf(app))) },
                openAdd = { go(AddRoute(it.joinToString(","))) },
                openGrant = { go(GrantRoute) },
                openDetect = { go(DetectRoute) },
                openActivity = { nav.openTab(tabs[1]) },
            )
        }
        composable<ActivityRoute> { ActivityScreen(openProfile = { go(ProfileRoute(it)) }) }
        composable<ToolsRoute> { ToolsScreen({ go(DeveloperRoute) }, { go(ExplorerRoute) }, { go(MonitorRoute) }) }
        composable<SettingsRoute> { SettingsScreen({ go(GrantRoute) }, { go(DetectRoute) }, { go(UpdatesRoute) }) }
        composable<ProfileRoute> { entry ->
            val route = entry.toRoute<ProfileRoute>()
            ProfileScreen(
                packageName = route.packageName,
                user = route.user.takeIf { it >= 0 },
                back = ::back,
                openAdd = { go(AddRoute(route.packageName)) },
                openCopy = { go(PickAppsRoute(source = route.packageName)) },
                openDetect = { go(DetectRoute) },
            )
        }
        composable<AddRoute> { entry -> AddScreen(entry.toRoute<AddRoute>().packages.split(','), ::back) }
        composable<PickAppsRoute> { entry ->
            val route = entry.toRoute<PickAppsRoute>()
            PickAppsScreen(route, ::back) { packageName ->
                nav.navigate(ProfileRoute(packageName)) { popUpTo<PickAppsRoute> { inclusive = true } }
            }
        }
        composable<GrantRoute> { GrantScreen(::back) }
        composable<DetectRoute> { DetectScreen(::back) }
        composable<UpdatesRoute> { UpdatesScreen(::back) }
        composable<DeveloperRoute> { DeveloperScreen(::back) }
        composable<ExplorerRoute> { ExplorerScreen(::back) { go(PickAppsRoute(table = it.table.name, key = it.name)) } }
        composable<MonitorRoute> { MonitorScreen(::back) { go(PickAppsRoute(table = it.table.name, key = it.name)) } }
    }
}

private fun androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.isTabSwitch(): Boolean =
    tabs.any { initialState.destination.hasRoute(it.type) } && tabs.any { targetState.destination.hasRoute(it.type) }
