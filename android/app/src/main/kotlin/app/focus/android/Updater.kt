package app.focus.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.focus.core.Release
import app.focus.core.UPDATE_CHECK_MS
import app.focus.core.UPDATE_RETRY_MS
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.isSessionActive
import app.focus.core.newestUpdate
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneId

private const val RELEASES_URL = "https://api.github.com/repos/rosinghal/focus/releases?per_page=20"
private const val UPDATE_CHANNEL = "updates"
private const val UPDATE_NOTIFICATION_ID = 3
private const val ACTION_INSTALL_RESULT = "app.focus.android.INSTALL_RESULT"

var updateStatus by mutableStateOf("")
    private set
var updateBusy by mutableStateOf(false)
    private set

fun installedVersion(context: Context): Pair<String, Int> {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return (info.versionName ?: "?") to info.longVersionCode.toInt()
}

fun canInstallUpdates(context: Context) = context.packageManager.canRequestPackageInstalls()

fun maybeAutoUpdate(context: Context, now: Long) {
    if (updateBusy || now < loadUpdateNextAt(context)) return
    runUpdate(context, manual = false)
}

fun runUpdate(context: Context, manual: Boolean) {
    if (updateBusy) return
    updateBusy = true
    val app = context.applicationContext
    Thread {
        val next = runCatching { updateOnce(app, manual) }.getOrElse {
            logEvent(app, "ERROR update: $it")
            updateStatus = "Couldn't reach GitHub. Check your connection and try again."
            UPDATE_RETRY_MS
        }
        saveUpdateNextAt(app, System.currentTimeMillis() + next)
        updateBusy = false
    }.start()
}

private fun updateOnce(context: Context, manual: Boolean): Long {
    updateStatus = "Checking for updates…"
    val (name, code) = installedVersion(context)
    val release = newestUpdate(code, fetchReleases()) ?: run {
        updateStatus = "Up to date."
        return UPDATE_CHECK_MS
    }
    val version = release.tag.removePrefix("v")
    if (!canInstallUpdates(context)) {
        updateStatus = "Version $version is available. Allow Focus to install updates first."
        notifyOnce(context, version, "Focus $version is available", "Tap to allow installing updates.", openSettings(context))
        return UPDATE_CHECK_MS
    }
    if (!updateAllowedNow(context)) {
        updateStatus = "Version $version is available. It installs once sleep hours or the running mode end."
        return UPDATE_RETRY_MS
    }
    updateStatus = "Downloading $version…"
    val file = download(context, release.apkUrl!!)
    updateStatus = "Installing $version…"
    install(context, file)
    logEvent(context, "update $name -> $version handed to the installer (manual=$manual)")
    return UPDATE_CHECK_MS
}

private fun updateAllowedNow(context: Context): Boolean {
    val config = loadConfig(context)
    val locked = isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(context), isConfigured(config), loadPreviewUntil(context))
    return !locked && !isSessionActive(System.currentTimeMillis(), loadSessionUntil(context))
}

private fun fetchReleases(): List<Release> {
    val connection = URL(RELEASES_URL).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    return try {
        val body = connection.inputStream.bufferedReader().readText()
        val list = JSONArray(body)
        (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            val assets = item.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }
            Release(item.getString("tag_name"), apk?.getString("browser_download_url"))
        }
    } finally {
        connection.disconnect()
    }
}

private fun download(context: Context, url: String): File {
    val file = File(context.cacheDir, "update.apk")
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 60_000
    try {
        connection.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
    } finally {
        connection.disconnect()
    }
    return file
}

private fun install(context: Context, file: File) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    // A download that isn't Focus is refused instead of being offered as a new app.
    params.setAppPackageName(context.packageName)
    if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    if (Build.VERSION.SDK_INT >= 34) params.setRequestUpdateOwnership(true)
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
        file.inputStream().use { input -> session.openWrite("focus.apk", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) } }
        val result = PendingIntent.getBroadcast(
            context, id, Intent(context, InstallResultReceiver::class.java).setAction(ACTION_INSTALL_RESULT),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session.commit(result.intentSender)
    }
}

private fun openSettings(context: Context) =
    PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

private fun notifyOnce(context: Context, version: String, title: String, text: String, tap: PendingIntent) {
    if (loadUpdateNotified(context) == version) return
    saveUpdateNotified(context, version)
    postUpdateNotification(context, title, text, tap)
}

private fun postUpdateNotification(context: Context, title: String, text: String, tap: PendingIntent) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
    manager.notify(
        UPDATE_NOTIFICATION_ID,
        Notification.Builder(context, UPDATE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build(),
    )
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        logEvent(context, "install result status=$status $message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                updateStatus = "Confirm the update to finish."
                runCatching { context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { logEvent(context, "ERROR open install prompt: $it") }
                postUpdateNotification(
                    context, "Focus update is ready", "Tap to install.",
                    PendingIntent.getActivity(context, 4, confirm, PendingIntent.FLAG_IMMUTABLE),
                )
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> updateStatus = "The update didn't install. $message".trim()
        }
    }
}
