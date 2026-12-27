package app.focus.android

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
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
import kotlin.concurrent.thread

private const val REMINDER_ID = 5
private const val SETTLE_MS = 8_000L
private const val WAKE_MS = 30_000L

private enum class Radio(val key: String, val label: String) {
    BLUETOOTH("bluetoothOffAt", "Bluetooth"),
    MOBILE_DATA("mobileDataOffAt", "mobile data"),
}

private fun isOn(context: Context, radio: Radio): Boolean = when (radio) {
    Radio.BLUETOOTH -> Settings.Global.getInt(context.contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0
    Radio.MOBILE_DATA -> runCatching { context.getSystemService(TelephonyManager::class.java).isDataEnabled }.getOrDefault(false)
}

fun bluetoothAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** An hour into sleep hours, once per night: switches Bluetooth off and reminds you to switch mobile data off. */
object Radios {
    private var scheduledFor = 0L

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
        if (due.isEmpty() || inCall(context)) return
        due.forEach { saveRadioOffAt(context, it.key, now) }
        val on = due.filter { isOn(context, it) }
        if (on.isNotEmpty()) turnOff(context.applicationContext, on)
    }

    private fun inCall(context: Context) = context.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL

    private fun turnOff(context: Context, radios: List<Radio>) {
        thread(name = "focus-radios") {
            if (Radio.BLUETOOTH in radios && turnOffBluetooth(context)) {
                val deadline = System.currentTimeMillis() + SETTLE_MS
                while (isOn(context, Radio.BLUETOOTH) && System.currentTimeMillis() < deadline) Thread.sleep(250)
            }
            val left = radios.filter { isOn(context, it) }
            logEvent(context, "sleep: turned off ${(radios - left.toSet()).map { it.label }}, still on ${left.map { it.label }}")
            if (left.isNotEmpty()) runCatching { remind(context, left) }.onFailure { logEvent(context, "ERROR radios reminder: $it") }
        }
    }

    // Works only because the app targets SDK 32: from 33 on Android ignores this call.
    @Suppress("DEPRECATION", "MissingPermission")
    private fun turnOffBluetooth(context: Context): Boolean {
        if (!bluetoothAllowed(context)) return false
        return runCatching { context.getSystemService(BluetoothManager::class.java).adapter?.disable() == true }
            .onFailure { logEvent(context, "ERROR bluetooth: $it") }.getOrDefault(false)
    }

    private fun remind(context: Context, radios: List<Radio>) {
        val names = radios.joinToString(" and ") { it.label }.replaceFirstChar { it.uppercase() }
        val screen = if (Radio.MOBILE_DATA in radios) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_BLUETOOTH_SETTINGS
        val text = "Turn ${if (radios.size == 1) "it" else "them"} off for the night: tap here, or swipe down for quick settings."
        context.getSystemService(NotificationManager::class.java).notify(
            REMINDER_ID,
            Notification.Builder(context, WIND_DOWN_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("$names still on")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 4, Intent(screen), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build(),
        )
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
        // Keeps the phone awake past onReceive, while Bluetooth switches off.
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "focus:radios").acquire(WAKE_MS)
        EnforcementService.start(context)
        Radios.tick(context, loadConfig(context), System.currentTimeMillis())
    }
}

@Composable
fun RadiosSection(resumes: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var answers by remember { mutableStateOf(0) }
    val allowed = remember(resumes, answers) { bluetoothAllowed(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        answers++
        // Android stops showing its prompt after two refusals, which leaves only the app's settings page.
        if (!granted && (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT) == false) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    }
    Section(
        "Bluetooth and mobile data",
        "One hour into sleep hours, once a night, Focus turns Bluetooth off and reminds you to turn mobile data off, because Android doesn't let apps do that. If you skipped sleep mode or are on a call, it waits until that ends. Focus doesn't turn Bluetooth back on.",
    ) {
        ToggleRow("Turn off during sleep", "Bluetooth by itself, mobile data with a reminder you tap.", on, onChange)
        if (on) {
            PermissionRow(
                "Nearby devices",
                if (allowed) "Lets Focus turn Bluetooth off" else "Lets Focus turn Bluetooth off. Until you allow it, you get a reminder for Bluetooth too.",
                granted = allowed,
                onGrant = { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
            )
        }
    }
}
