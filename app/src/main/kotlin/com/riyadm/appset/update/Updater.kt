package com.riyadm.appset.update

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import com.riyadm.appset.BuildConfig
import com.riyadm.appset.core.AppVersion
import com.riyadm.appset.data.Stores
import com.riyadm.appset.data.now
import com.riyadm.appset.graph
import com.riyadm.appset.session.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(val version: String, val notes: String, val pageUrl: String, val apkUrl: String?, val size: Long, val sha256: String?)

enum class UpdateError { OFFLINE, NO_RELEASE, RATE_LIMITED, DOWNLOAD_FAILED, DAMAGED, WRONG_SIGNATURE, INSTALL_FAILED }

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAt: Long) : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    /** [confirm] opens Android's own question again, in case it was closed or never came up. */
    data class Installing(val release: Release, val confirm: Intent? = null) : UpdateState
    data class Failed(val error: UpdateError, val release: Release? = null) : UpdateState
}

/**
 * Looks for new versions on GitHub and installs them.
 *
 * A download is only handed to Android when it is signed with the same key as the installed app. If
 * GitHub published a checksum it has to match as well.
 */
class Updater(private val context: Context, private val stores: Stores, private val notifier: Notifier) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class ApiRelease(
        @SerialName("tag_name") val tag: String,
        val body: String? = null,
        @SerialName("html_url") val page: String,
        val assets: List<ApiAsset> = emptyList(),
    )

    @Serializable
    private data class ApiAsset(
        val name: String,
        val size: Long,
        val digest: String? = null,
        @SerialName("browser_download_url") val url: String,
    )

    /** Checks at most once a day, and only when the user left automatic checks on. */
    suspend fun checkIfDue(notify: Boolean) {
        val prefs = stores.prefs.data.now()
        val since = System.currentTimeMillis() - prefs.lastUpdateCheck
        if (!prefs.checkUpdates || since in 0 until CHECK_INTERVAL_MILLIS) return
        check()
        val found = _state.value
        if (notify && found is UpdateState.Available) notifier.showUpdate(found.release.version)
        if (found is UpdateState.Failed) {
            // Nobody asked for this check, so a failed one is nobody's concern. Try again in an hour.
            _state.value = UpdateState.Idle
            stores.prefs.updateData { it.copy(lastUpdateCheck = System.currentTimeMillis() - CHECK_INTERVAL_MILLIS + RETRY_MILLIS) }
        }
    }

    suspend fun check(): Unit = withContext(Dispatchers.IO) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return@withContext
        _state.value = UpdateState.Checking
        _state.value = try {
            val release = fetchLatest()
            val latest = AppVersion.parse(release.version)
            val installed = AppVersion.parse(BuildConfig.VERSION_NAME)
            stores.prefs.updateData { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            if (latest != null && installed != null && latest > installed) {
                UpdateState.Available(release)
            } else {
                UpdateState.UpToDate(System.currentTimeMillis())
            }
        } catch (error: UpdateException) {
            UpdateState.Failed(error.reason)
        } catch (_: IOException) {
            UpdateState.Failed(UpdateError.OFFLINE)
        } catch (_: IllegalArgumentException) {
            UpdateState.Failed(UpdateError.NO_RELEASE)
        }
    }

    private class UpdateException(val reason: UpdateError) : Exception()

    private fun fetchLatest(): Release {
        val connection = open("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            when (connection.responseCode) {
                200 -> Unit
                404 -> throw UpdateException(UpdateError.NO_RELEASE)
                403, 429 -> throw UpdateException(UpdateError.RATE_LIMITED)
                else -> throw IOException("HTTP ${connection.responseCode}")
            }
            val release = json.decodeFromString(
                ApiRelease.serializer(),
                connection.inputStream.use { it.readBytes() }.decodeToString(),
            )
            val apk = release.assets.firstOrNull { it.name.endsWith(".apk") }
            return Release(
                version = release.tag.removePrefix("v"),
                notes = release.body.orEmpty().trim(),
                pageUrl = release.page,
                apkUrl = apk?.url?.takeIf { it.startsWith("https://github.com/${BuildConfig.GITHUB_REPO}/") },
                size = apk?.size ?: 0,
                sha256 = apk?.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "AppSet/${BuildConfig.VERSION_NAME}")
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    suspend fun downloadAndInstall(release: Release): Unit = withContext(Dispatchers.IO) {
        val url = release.apkUrl ?: return@withContext
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return@withContext
        _state.value = UpdateState.Downloading(release, 0f)
        val folder = File(context.cacheDir, "updates").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(folder, "AppSet.apk")
        try {
            val digest = download(url, file, release)
            if (release.sha256 != null && !digest.equals(release.sha256, ignoreCase = true)) throw UpdateException(UpdateError.DAMAGED)
            if (!isOurs(file)) throw UpdateException(UpdateError.WRONG_SIGNATURE)
            _state.value = UpdateState.Installing(release)
            install(file)
        } catch (error: CancellationException) {
            _state.value = UpdateState.Available(release)
            throw error
        } catch (error: UpdateException) {
            _state.value = UpdateState.Failed(error.reason, release)
        } catch (_: IOException) {
            val reason = if (_state.value is UpdateState.Installing) UpdateError.INSTALL_FAILED else UpdateError.DOWNLOAD_FAILED
            _state.value = UpdateState.Failed(reason, release)
        } catch (_: SecurityException) {
            _state.value = UpdateState.Failed(UpdateError.INSTALL_FAILED, release)
        } finally {
            folder.deleteRecursively()
        }
    }

    private suspend fun download(url: String, file: File, release: Release): String {
        val connection = open(url)
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.size
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineJob().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        done += count
                        if (done > MAX_APK_BYTES) throw IOException("Too large")
                        if (total > 0) _state.value = UpdateState.Downloading(release, (done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun currentCoroutineJob(): Job = kotlin.coroutines.coroutineContext[Job] ?: Job()

    /** Same package, same signing key. Anything else must never reach the installer. */
    private fun isOurs(file: File): Boolean {
        val packages = context.packageManager
        val archive = packages.getPackageArchiveInfo(file.path, SIGNING_FLAG) ?: return false
        val installed = packages.getPackageInfo(context.packageName, SIGNING_FLAG).signers()
        return archive.packageName == context.packageName && installed.isNotEmpty() &&
            (archive.signers() == installed || archive.earlierSigners().containsAll(installed))
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.signers(): Set<String> {
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) signingInfo?.apkContentsSigners else null
        return (current ?: signatures).orEmpty().mapTo(HashSet()) { it.toCharsString() }
    }

    /** A key may be replaced as long as the new version proves that the old one approved it. */
    private fun PackageInfo.earlierSigners(): Set<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.takeUnless { it.hasMultipleSigners() }?.signingCertificateHistory.orEmpty().mapTo(HashSet()) { it.toCharsString() }
        } else {
            emptySet()
        }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        abandonOldSessions()
        val id = installer.createSession(params)
        try {
            commit(installer, id, file)
        } catch (error: IOException) {
            runCatching { installer.abandonSession(id) }
            throw error
        }
    }

    private fun abandonOldSessions() {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
    }

    private fun commit(installer: PackageInstaller, id: Int, file: File) {
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, file.length()).use { output ->
                file.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            val callback = PendingIntent.getBroadcast(
                context,
                id,
                Intent(context, InstallReceiver::class.java),
                // Android fills in the result, so this one has to stay changeable.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
            )
            session.commit(callback.intentSender)
        }
    }

    internal fun onConfirmationNeeded(confirm: Intent) {
        val current = _state.value as? UpdateState.Installing ?: return
        _state.value = current.copy(confirm = confirm)
    }

    /** Gives up on an installation Android never finished, so it can be started again. */
    fun cancelInstall() {
        val release = (_state.value as? UpdateState.Installing)?.release ?: return
        abandonOldSessions()
        _state.value = UpdateState.Available(release)
    }

    internal fun onInstallResult(status: Int) {
        val release = (_state.value as? UpdateState.Installing)?.release ?: return
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.UpToDate(System.currentTimeMillis())
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(release)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed(UpdateError.WRONG_SIGNATURE, release)
            else -> UpdateState.Failed(UpdateError.INSTALL_FAILED, release)
        }
    }

    /** One small check a day while there is a connection. */
    fun schedule() {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) != null) return
        scheduler.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJob::class.java))
                .setPeriodic(CHECK_INTERVAL_MILLIS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build(),
        )
    }

    companion object {
        private const val JOB_ID = 1
        private const val CHECK_INTERVAL_MILLIS = 24 * 60 * 60 * 1_000L
        private const val RETRY_MILLIS = 60 * 60 * 1_000L
        private const val MAX_APK_BYTES = 200L * 1024 * 1024

        // Several Android versions leave the signers of an APK file empty unless the old flag is set too.
        @Suppress("DEPRECATION")
        private val SIGNING_FLAG =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            } else {
                PackageManager.GET_SIGNATURES
            }
    }
}

class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = graph.scope.launch {
            graph.updater.checkIfDue(notify = true)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.graph.updater.onConfirmationNeeded(confirm)
            // Android ignores this when AppSet is not on screen. The button there does the same.
            runCatching { context.startActivity(confirm) }
        } else {
            context.graph.updater.onInstallResult(status)
        }
    }
}
