package app.focus.android

import android.content.Context
import android.os.Build
import app.focus.core.modePackages
import app.focus.core.modeSites
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_BYTES = 80_000
private const val KEEP_LINES = 500
private val lock = Any()

private fun logFile(context: Context) = File(context.filesDir, "focus.log")

fun logEvent(context: Context, message: String) {
    val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
    synchronized(lock) {
        val file = logFile(context)
        file.appendText("$stamp $message\n")
        if (file.length() > MAX_BYTES) file.writeText(file.readLines().takeLast(KEEP_LINES).joinToString("\n", postfix = "\n"))
    }
}

fun clearLog(context: Context) = synchronized(lock) { logFile(context).delete() }

fun logReport(context: Context): String {
    val config = loadConfig(context)
    val allowed = essentialApps(context) + config.extraAllowed
    val installed = launchableApps(context)
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    val body = synchronized(lock) { logFile(context).takeIf { it.exists() }?.readText().orEmpty() }
    return buildString {
        appendLine("Focus ${version ?: "?"} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("usageAccess=${hasUsageAccess(context)} overlay=${hasOverlayAccess(context)} setupDone=${config.setupDone} phoneLock=${authAvailable(context)}")
        appendLine("schedule=${config.schedule.start}-${config.schedule.end} websiteBlocking=${config.websiteBlocking} vpnAllowed=${vpnPermitted(context)} addressBar=${addressBarReadable(context)} adbGrant=${canWriteSecureSettings(context)} vpnRunning=${FocusVpnService.running} radiosOff=${config.radiosOff} bluetoothAllowed=${bluetoothAllowed(context)}")
        appendLine("extraAllowed=${config.extraAllowed} sleep=${config.sleep}")
        config.modes.forEach { mode ->
            val packages = modePackages(installed, mode, config.definitions, allowed)
            appendLine("mode ${mode.id} \"${mode.name}\" ${mode.kind} categories=${mode.selection.categories} sites=${modeSites(mode, config.definitions)} apps(${packages.size})=${packages.sorted()}")
        }
        appendLine("allowed(${allowed.size})=${allowed.sorted()}")
        appendLine("sessionUntil=${loadSessionUntil(context)} sessionMode=${loadSessionMode(context)} now=${System.currentTimeMillis()}")
        appendLine("--- log ---")
        append(body)
    }
}
