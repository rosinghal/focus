package app.focus.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.focus.core.Config
import app.focus.core.isConfigured
import app.focus.core.radiosOffAt
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import rikka.shizuku.Shizuku

private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
private const val SHIZUKU_DOWNLOAD = "https://shizuku.rikka.app/download/"
private const val RETRY_MS = 60_000L
private const val SETTLE_MS = 8_000L
private const val WAKE_MS = 30_000L
private const val COMMAND_TIMEOUT_S = 10L

/** Android lets only the system and the adb shell switch these off, so Focus borrows the shell's rights from Shizuku. */
enum class ShizukuState { MISSING, STOPPED, NOT_ALLOWED, READY }

fun shizukuState(context: Context): ShizukuState = runCatching {
    when {
        Shizuku.pingBinder() && !Shizuku.isPreV11() ->
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) ShizukuState.READY else ShizukuState.NOT_ALLOWED
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) == null -> ShizukuState.MISSING
        else -> ShizukuState.STOPPED
    }
}.getOrDefault(ShizukuState.STOPPED)

fun shizukuIntent(context: Context): Intent =
    context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_DOWNLOAD))

private enum class Radio(val key: String, val label: String) {
    BLUETOOTH("bluetoothOffAt", "Bluetooth"),
    MOBILE_DATA("mobileDataOffAt", "mobile data"),
}

private fun isOn(context: Context, radio: Radio): Boolean = when (radio) {
    Radio.BLUETOOTH -> Settings.Global.getInt(context.contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0
    Radio.MOBILE_DATA -> runCatching { context.getSystemService(TelephonyManager::class.java).isDataEnabled }.getOrDefault(false)
}

/** Runs in a process Shizuku starts as the shell user; it can only switch these two off. */
class RadiosService : IRadios.Stub() {
    override fun destroy() = exitProcess(0)

    override fun turnOff(bluetooth: Boolean, mobileData: Boolean): String = buildList {
        if (bluetooth) add(svc("bluetooth"))
        if (mobileData) add(svc("data"))
    }.joinToString()

    private fun svc(name: String): String = runCatching {
        val process = ProcessBuilder("svc", name, "disable").redirectErrorStream(true).start()
        if (!process.waitFor(COMMAND_TIMEOUT_S, TimeUnit.SECONDS)) process.destroy()
        "$name: ${process.inputStream.bufferedReader().readText().trim().ifEmpty { "ok" }}"
    }.getOrElse { "$name: $it" }
}

/** Switches Bluetooth and mobile data off an hour into sleep hours, each once per night. */
object Radios {
    private var scheduledFor = 0L
    private var lastAttemptAt = 0L
    private var lastBlocker = ""

    /** Called on every tick, and by [RadiosReceiver] because ticks stop while the phone is in deep sleep. */
    fun tick(context: Context, config: Config, now: Long) {
        if (!config.radiosOff || !isConfigured(config)) return cancelAlarm(context)
        val bypassUntil = loadLockState(context).bypassUntil
        val clock = LocalDateTime.now()
        val dueAt = Radio.entries.associateWith {
            radiosOffAt(clock, ZoneId.systemDefault(), config.schedule, bypassUntil, loadRadioOffAt(context, it.key))
        }
        dueAt.values.filterNotNull().filter { it > now }.minOrNull()?.let { setAlarm(context, it) }
        val due = dueAt.filterValues { it != null && it <= now }.keys
        if (due.isEmpty() || now - lastAttemptAt < RETRY_MS || inCall(context)) return
        lastAttemptAt = now
        val (on, off) = due.partition { isOn(context, it) }
        off.forEach { saveRadioOffAt(context, it.key, now) }
        if (on.isNotEmpty()) turnOff(context.applicationContext, on)
    }

    private fun inCall(context: Context) = context.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL

    private fun turnOff(context: Context, radios: List<Radio>) {
        val names = radios.joinToString(" and ") { it.label }
        val state = shizukuState(context)
        if (state != ShizukuState.READY) {
            val blocker = "can't turn off $names: Shizuku $state"
            if (blocker != lastBlocker) logEvent(context, blocker)
            lastBlocker = blocker
            return
        }
        lastBlocker = ""
        val args = Shizuku.UserServiceArgs(ComponentName(context, RadiosService::class.java)).daemon(false).processNameSuffix("radios").version(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val connection = this
                thread(name = "focus-radios") {
                    runCatching {
                        val result = IRadios.Stub.asInterface(binder).turnOff(Radio.BLUETOOTH in radios, Radio.MOBILE_DATA in radios)
                        val deadline = System.currentTimeMillis() + SETTLE_MS
                        while (radios.any { isOn(context, it) } && System.currentTimeMillis() < deadline) Thread.sleep(250)
                        val (on, off) = radios.partition { isOn(context, it) }
                        off.forEach { saveRadioOffAt(context, it.key, System.currentTimeMillis()) }
                        logEvent(context, "sleep: off=${off.map { it.label }} still on=${on.map { it.label }} ($result)")
                    }.onFailure { logEvent(context, "ERROR turning off $names: $it") }
                    runCatching { Shizuku.unbindUserService(args, connection, true) }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        runCatching { Shizuku.bindUserService(args, connection) }.onFailure { logEvent(context, "ERROR Shizuku: $it") }
    }

    private fun alarmIntent(context: Context) =
        PendingIntent.getBroadcast(context, 0, Intent(context, RadiosReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun setAlarm(context: Context, at: Long) {
        if (at == scheduledFor) return
        scheduledFor = at
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))
        }
    }

    private fun cancelAlarm(context: Context) {
        if (scheduledFor == 0L) return
        scheduledFor = 0L
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
    }
}

class RadiosReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Keeps the phone awake past onReceive, while Shizuku starts the service and the radios settle.
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "focus:radios").acquire(WAKE_MS)
        EnforcementService.start(context)
        Radios.tick(context, loadConfig(context), System.currentTimeMillis())
    }
}

@Composable
fun RadiosSection(resumes: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var changes by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val received = Shizuku.OnBinderReceivedListener { changes++ }
        val dead = Shizuku.OnBinderDeadListener { changes++ }
        val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> changes++ }
        Shizuku.addBinderReceivedListener(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(answered)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(answered)
        }
    }
    val state = remember(resumes, changes) { shizukuState(context) }
    fun openShizuku() {
        runCatching { context.startActivity(shizukuIntent(context)) }
    }
    fun ask() {
        runCatching { if (Shizuku.shouldShowRequestPermissionRationale()) openShizuku() else Shizuku.requestPermission(0) }
    }
    Section(
        "Bluetooth and mobile data",
        "Turns both off one hour into sleep hours, once a night. If you skipped sleep mode or are on a call, it waits until that ends. Focus doesn't turn them back on.",
    ) {
        ToggleRow("Turn off during sleep", "Needs Shizuku, a free app, because Android doesn't let apps switch these off themselves.", on, onChange)
        if (on) {
            PermissionRow(
                "Shizuku",
                when (state) {
                    ShizukuState.MISSING -> "Not installed. Install it, then follow its steps to start it with Wireless debugging."
                    ShizukuState.STOPPED -> "Not running. Open it and tap Start. This may be needed again after the phone restarts."
                    ShizukuState.NOT_ALLOWED -> "Running. Allow Focus to use it."
                    ShizukuState.READY -> "Running, and Focus may use it"
                },
                granted = state == ShizukuState.READY,
                onGrant = { if (state == ShizukuState.NOT_ALLOWED) ask() else openShizuku() },
                grantedText = "Ready",
                actionText = when (state) {
                    ShizukuState.MISSING -> "Get it"
                    ShizukuState.STOPPED -> "Open"
                    else -> "Allow"
                },
            )
            if (state != ShizukuState.READY) {
                Text(
                    "Until Shizuku is ready, Bluetooth and mobile data stay on. The reminder before sleep hours tells you if it isn't.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
