package app.focus.android

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import android.provider.AlarmClock
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import app.focus.core.Config
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.focus.core.categoriesOf
import app.focus.core.categoryOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
private const val SETTINGS = "focus:settings"
private const val LOCK_CHECK_MS = 2_000L


/**
 * Optional home screen that looks like the sleep screen: clock, the apps chosen under Modes, Phone and Camera at the
 * bottom. Swipe left for every app (category groups, search), right for Google, down for notifications.
 * Sleep hours still show the lock, because this activity counts as Focus's own UI.
 */
class HomeActivity : ComponentActivity() {
    private var resumes by mutableStateOf(0)
    private var homePresses by mutableIntStateOf(0)
    private var lockDue by mutableStateOf(true)

    private fun lockIsDue(): Boolean {
        val config = loadConfig(this)
        return lockShown(this, config)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        onBackPressedDispatcher.addCallback(this) {}
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(LOCK_CHECK_MS)
                    if (!lockDue) giveWayToLock()
                }
            }
        }
        lockDue = lockIsDue()
        setContent { ScreenRoot(dark = true) { HomeScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homePresses++
    }

    override fun onResume() {
        super.onResume()
        resumes++
        giveWayToLock()
    }

    private fun giveWayToLock() {
        lockDue = lockIsDue()
        if (lockDue) {
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        }
    }

    private fun open(intent: Intent?) {
        if (intent == null) return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { logEvent(this, "ERROR home open: $it") }
    }

    private fun openEntry(entry: String) =
        if (launchClone(this, entry)) Unit else open(if (entry == SETTINGS) Intent(this, MainActivity::class.java) else packageManager.getLaunchIntentForPackage(entry))

    private fun openGoogle() =
        open(packageManager.getLaunchIntentForPackage(GOOGLE_APP) ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))

    private fun openDefault(action: DefaultAction, packageName: String?) {
        val scoped = actionIntent(action, packageName)
        open(if (packageManager.resolveActivity(scoped, 0) != null) scoped else Intent(action.intent))
    }

    @Composable
    private fun HomeScreen() {
        val labels = remember(resumes) { launchableApps(this).associate { it.packageName to appLabel(this, it.packageName) } }
        val config = remember(resumes) { loadConfig(this) }
        val clones = remember(resumes) { cloneApps(this) }
        val favorites = remember(labels, config) {
            val own = config.homeApps.filter { it in labels }.map { it to (config.homeNames[it] ?: labels[it].orEmpty()) }
            val copies = pickedClones(clones, labels.keys, { it in config.homeApps }, config.homeNames).map { it.packageName to it.label }
            (own + copies).sortedBy { it.second.lowercase() }
        }
        val now by produceState(LocalDateTime.now()) {
            while (true) {
                value = LocalDateTime.now()
                delay(10_000)
            }
        }
        Box(Modifier.fillMaxSize().background(SleepBackdrop)) {
            if (lockDue) return@Box
            val pages = rememberHomePages()
            LaunchedEffect(homePresses) { if (homePresses > 0) pages.animateScrollToPage(0) }
            HomePager(
                pages,
                onPullRight = ::openGoogle,
                home = { list, showApps -> HomePage(now, favorites, config, list, showApps) },
                apps = { list, active, goBack -> AppsPage(labels, list, active, goBack) },
            )
            SettingsCog({ openEntry(SETTINGS) }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 20.dp))
        }
    }

    @Composable
    private fun HomePage(now: LocalDateTime, favorites: List<Pair<String, String>>, config: Config, listState: LazyListState, showApps: () -> Unit) {
        val defaults = remember(resumes) { defaultApps(this) }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                now.format(DateTimeFormatter.ofPattern("HH:mm")),
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp),
                modifier = Modifier.clip(MaterialTheme.shapes.large).clickable { open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = MaterialTheme.colorScheme.onSurfaceVariant)
            CodeChip()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                state = listState,
                reverseLayout = true,
                horizontalAlignment = Alignment.Start,
            ) {
                items(favorites.reversed(), key = { it.first }) { (pkg, name) -> AppName(name) { openEntry(pkg) } }
            }
            PageHint("Swipe left for all apps", 0, showApps, Modifier.padding(bottom = 10.dp))
            Dock(defaults, config.showMessages) { action, pkg -> openDefault(action, pkg) }
        }
    }

    @Composable
    private fun AppsPage(labels: Map<String, String>, listState: LazyListState, active: Boolean, goBack: () -> Unit) {
        val config = remember(resumes) { loadConfig(this) }
        val apps = remember(labels) { launchableApps(this).sortedBy { labels[it.packageName].orEmpty().lowercase() } }
        val entries = remember(apps) { withClones(apps.map { SleepApp(it.packageName, labels[it.packageName].orEmpty()) }, cloneApps(this)) }

        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CategorizedApps(
                entries, config.definitions, listState, ::openEntry, active,
                Modifier.weight(1f).padding(top = 8.dp),
                Modifier.padding(end = 60.dp),
            )
            PageHint("Swipe right to go back", 1, goBack, Modifier.padding(vertical = 10.dp))
        }
    }
}
