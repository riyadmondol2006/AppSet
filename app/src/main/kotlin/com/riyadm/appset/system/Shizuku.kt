package com.riyadm.appset.system

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.riyadm.appset.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, TOO_OLD, NOT_ALLOWED, DENIED, READY }

data class ShellResult(val code: Int, val output: String) {
    val ok: Boolean get() = code == 0
}

/** Optional helper that lets AppSet do the few things a normal app is not allowed to. */
class ShizukuShell(private val context: Context) {
    private val _state = MutableStateFlow(ShizukuState.NOT_INSTALLED)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    val isReady: Boolean get() = _state.value == ShizukuState.READY

    private val bindLock = Mutex()

    @Volatile
    private var service: IShellService? = null

    private val serviceArgs = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    fun start() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    fun refresh() {
        _state.value = readState()
    }

    private fun readState(): ShizukuState = try {
        when {
            !Shizuku.pingBinder() -> if (isInstalled()) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
            Shizuku.isPreV11() -> ShizukuState.TOO_OLD
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.READY
            Shizuku.shouldShowRequestPermissionRationale() -> ShizukuState.DENIED
            else -> ShizukuState.NOT_ALLOWED
        }
    } catch (_: Exception) {
        // The binder can die between any two of these calls.
        if (isInstalled()) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
    }

    private fun isInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    /** Runs a command with shell rights, or returns null when Shizuku is not available. */
    suspend fun run(vararg command: String): ShellResult? = withContext(Dispatchers.IO) {
        if (!isReady) return@withContext null
        val shell = connect() ?: return@withContext null
        try {
            val answer = shell.run(arrayOf(*command))
            ShellResult(
                code = answer.substringBefore('\n').toIntOrNull() ?: -1,
                output = answer.substringAfter('\n', "").trim(),
            )
        } catch (_: Exception) {
            service = null
            null
        }
    }

    private suspend fun connect(): IShellService? = bindLock.withLock {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return@withLock it }
        val connected = CompletableDeferred<IShellService?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val shell = binder?.takeIf { it.pingBinder() }?.let(IShellService.Stub::asInterface)
                service = shell
                connected.complete(shell)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        try {
            Shizuku.bindUserService(serviceArgs, connection)
        } catch (_: Exception) {
            return@withLock null
        }
        withTimeoutOrNull(BIND_TIMEOUT_MILLIS) { connected.await() }
    }

    companion object {
        const val PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 7
        private const val BIND_TIMEOUT_MILLIS = 5_000L
    }
}
