package com.riyadm.appset.session

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.riyadm.appset.R
import com.riyadm.appset.core.Problem
import com.riyadm.appset.core.SettingProblem
import com.riyadm.appset.data.Prefs
import com.riyadm.appset.data.now
import com.riyadm.appset.graph
import com.riyadm.appset.ui.MainActivity
import com.riyadm.appset.ui.theme.AppSetTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Applies the profile of an app, waits if asked to, and opens the app. */
class LaunchActivity : ComponentActivity() {
    private sealed interface Step {
        data object Working : Step
        data class Problems(val problems: List<SettingProblem>) : Step
        data object NotFound : Step
    }

    private var step by mutableStateOf<Step>(Step.Working)
    private var label by mutableStateOf("")
    private var prefs by mutableStateOf<Prefs?>(null)

    private val target: String by lazy { intent.getStringExtra(EXTRA_PACKAGE).orEmpty() }
    private val userSerial: Long? by lazy { intent.getLongExtra(EXTRA_USER, -1).takeIf { it >= 0 } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (target.isEmpty()) {
            finish()
            return
        }
        lifecycleScope.launch {
            prefs = graph.stores.prefs.data.now()
            prepare()
        }
        setContent {
            val current = prefs ?: return@setContent
            AppSetTheme(current.theme, current.dynamicColor, current.pureBlack) { Content() }
        }
    }

    private var opened = false

    override fun onDestroy() {
        // Backing out means the app is not going to be used after all.
        if (isFinishing && !opened && target.isNotEmpty()) graph.scope.launch { graph.coordinator.restore(target) }
        super.onDestroy()
    }

    private suspend fun prepare() {
        val profile = graph.stores.profiles.data.now()[target]
        if (profile == null || profile.enabledRules.isEmpty()) return openApp()
        label = profile.label
        if (profile.restartBeforeLaunch) graph.shizuku.run("/system/bin/am", "force-stop", target)
        // Usage access only covers this user, so nobody would notice a work app being closed.
        val otherUser = userSerial != null && userSerial != graph.apps.ownSerial
        val report = graph.coordinator.launch(profile, manual = otherUser && !graph.tracker.watcherConnected.value)
        if (report.problems.isNotEmpty()) {
            step = Step.Problems(report.problems)
            return
        }
        delay(profile.launchDelayMillis)
        openApp()
    }

    private suspend fun openApp() {
        if (graph.apps.open(target, userSerial)) {
            opened = true
            finish()
        } else {
            graph.coordinator.restore(target)
            step = Step.NotFound
        }
    }

    @Composable
    private fun Content() {
        when (val current = step) {
            Step.Working -> {
                // Usually over in a blink. Only say something when it takes longer.
                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(400)
                    visible = true
                }
                if (visible) {
                    Sheet {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(stringResource(R.string.launching, label), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            is Step.Problems -> Sheet {
                Text(stringResource(R.string.launch_problem_title), style = MaterialTheme.typography.titleLarge)
                val noPermission = current.problems.any { it.problem == Problem.NO_PERMISSION }
                if (noPermission) {
                    Text(stringResource(messageOf(Problem.NO_PERMISSION)), style = MaterialTheme.typography.bodyLarge)
                } else {
                    current.problems.forEach {
                        Text("${it.label}: ${stringResource(messageOf(it.problem))}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = ::finish) { Text(stringResource(R.string.cancel)) }
                    if (noPermission) {
                        TextButton(onClick = {
                            startActivity(Intent(this@LaunchActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            finish()
                        }) { Text(stringResource(R.string.set_up)) }
                    }
                    Button(onClick = { lifecycleScope.launch { openApp() } }) { Text(stringResource(R.string.open_anyway)) }
                }
            }
            Step.NotFound -> Sheet {
                Text(stringResource(R.string.launch_failed_title, label.ifEmpty { target }), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.launch_failed_text), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = ::finish, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.close)) }
            }
        }
    }

    @Composable
    private fun Sheet(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_USER = "user"

        fun intent(context: Context, packageName: String, userSerial: Long?): Intent = Intent(context, LaunchActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_PACKAGE, packageName)
            .apply { if (userSerial != null) putExtra(EXTRA_USER, userSerial) }
    }
}
