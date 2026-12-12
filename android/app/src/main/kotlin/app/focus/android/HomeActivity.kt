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
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
private const val SETTINGS = "focus:settings"

private enum class Page { HOME, APPS }

/**
 * Optional home screen that looks like the sleep screen: clock, the apps chosen under Modes, Phone and Camera at the
 * bottom. Swipe left for every app (category groups, search), right for Google, down for notifications.
 * Sleep hours still show the lock, because this activity counts as Focus's own UI.
 */
class HomeActivity : ComponentActivity() {
    private var resumes by mutableStateOf(0)
    private var page by mutableStateOf(Page.HOME)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { ScreenRoot(dark = true) { HomeScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        page = Page.HOME
    }

    override fun onResume() {
        super.onResume()
        resumes++
        val config = loadConfig(this)
        if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), isConfigured(config), loadPreviewUntil(this))) {
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        }
    }

    @Deprecated("Back returns to the home page")
    override fun onBackPressed() {
        page = Page.HOME
    }

    private fun open(intent: Intent?) {
        if (intent == null) return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { logEvent(this, "ERROR home open: $it") }
    }

    private fun openEntry(entry: String) =
        open(if (entry == SETTINGS) Intent(this, MainActivity::class.java) else packageManager.getLaunchIntentForPackage(entry))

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
        val favorites = remember(labels, config) {
            config.homeApps.filter { it in labels }.map { it to (config.homeNames[it] ?: labels[it].orEmpty()) }.sortedBy { it.second.lowercase() }
        }
        val now by produceState(LocalDateTime.now()) {
            while (true) {
                value = LocalDateTime.now()
                delay(10_000)
            }
        }
        Box(Modifier.fillMaxSize().background(SleepBackdrop)) {
            if (page == Page.HOME) HomePage(now, favorites, config) else AppsPage(labels)
        }
    }

    @Composable
    private fun HomePage(now: LocalDateTime, favorites: List<Pair<String, String>>, config: Config) {
        val defaults = remember(resumes) { defaultApps(this) }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp).swipes(onLeft = { page = Page.APPS }, onRight = ::openGoogle, onDown = { expandNotifications(this) }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                now.format(DateTimeFormatter.ofPattern("HH:mm")),
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp),
                modifier = Modifier.clip(MaterialTheme.shapes.large).clickable { open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                reverseLayout = true,
                horizontalAlignment = Alignment.Start,
            ) {
                items(favorites.reversed(), key = { it.first }) { (pkg, name) -> AppName(name) { openEntry(pkg) } }
            }
            Text(
                "Swipe left for all apps",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(bottom = 10.dp),
            )
            Dock(defaults, config.showMessages) { action, pkg -> openDefault(action, pkg) }
        }
    }

    @Composable
    private fun AppsPage(labels: Map<String, String>) {
        val config = remember(resumes) { loadConfig(this) }
        val apps = remember(labels) { launchableApps(this).sortedBy { labels[it.packageName].orEmpty().lowercase() } }
        var query by rememberSaveable { mutableStateOf("") }
        var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
        val searching = query.isNotBlank()
        val matching = if (searching) apps.filter { labels[it.packageName].orEmpty().contains(query.trim(), ignoreCase = true) } else apps
        val groups = matching.groupBy { categoryOf(it, config.definitions) }
        val listState = rememberLazyListState()

        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)
                .swipes(canPullDown = { !listState.canScrollBackward }, onRight = { page = Page.HOME }, onDown = { expandNotifications(this) }),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("Search apps") },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!searching) item { AppName("Focus settings") { openEntry(SETTINGS) } }
                (categoriesOf(config.definitions) + null).forEach { category ->
                    val inGroup = groups[category].orEmpty()
                    if (inGroup.isNotEmpty()) {
                        val key = category?.id ?: "none"
                        val open = searching || key in expanded
                        item(key = key) {
                            CategoryCard(category?.label ?: "No category", inGroup.size, open, { expanded = if (key in expanded) expanded - key else expanded + key }) {
                                inGroup.forEach { app -> AppName(labels[app.packageName].orEmpty()) { openEntry(app.packageName) } }
                            }
                        }
                    }
                }
            }
            Text(
                "Swipe right to go back",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
            )
        }
    }

    @Composable
    private fun CategoryCard(label: String, count: Int, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (open) "▾" else "▸", fontSize = 20.sp, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(if (count == 1) "1 app" else "$count apps", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (open) Column(Modifier.padding(start = 14.dp, end = 12.dp, bottom = 8.dp)) { content() }
        }
    }
}
