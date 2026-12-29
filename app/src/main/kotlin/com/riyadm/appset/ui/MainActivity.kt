package com.riyadm.appset.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.graph
import com.riyadm.appset.ui.theme.AppSetTheme
import com.riyadm.appset.ui.theme.isDark
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var destination by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) destination = intent?.action

        var ready = false
        splash.setKeepOnScreenCondition { !ready }
        val graph = graph
        graph.apps.ensureLoaded()

        setContent {
            val prefs by produceState<Prefs?>(null) { graph.stores.prefs.data.collect { value = it } }
            val current = prefs ?: return@setContent
            ready = true
            val dark = isDark(current.theme)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { dark },
                    // Only visible behind navigation buttons. Gesture navigation needs no backing.
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
            }
            AppSetTheme(current.theme, current.dynamicColor, current.pureBlack) {
                CompositionLocalProvider(LocalGraph provides graph) {
                    AppSetUi(startWithSetup = !current.setupDone, destination = destination, onDestinationHandled = { destination = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        destination = intent.action
    }

    override fun onResume() {
        super.onResume()
        // Permissions change in other apps, so look again every time the user comes back.
        graph.shizuku.refresh()
        graph.access.refresh()
        graph.coordinator.wake()
        graph.scope.launch { graph.updater.checkIfDue(notify = false) }
    }

    companion object {
        const val OPEN_UPDATES = "com.riyadm.appset.OPEN_UPDATES"
        private const val TRANSPARENT = 0
        private val LIGHT_SCRIM = 0xE6F5F8F3.toInt()
        private val DARK_SCRIM = 0xB30E1512.toInt()
    }
}
