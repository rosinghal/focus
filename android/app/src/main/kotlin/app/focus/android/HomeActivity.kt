package app.focus.android

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateListOf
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
private const val ALL = "all"
private const val UNSORTED = "unsorted"

private enum class Page { HOME, APPS }

/**
 * Optional home screen in the style of minimalist launchers: a clock, a short plain-text list of favourite apps,
 * Phone and Camera at the bottom. Swipe left for every app (by category, with search), right for Google, down for
 * notifications. Sleep hours still show the lock, because this activity counts as Focus's own UI.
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

    @SuppressLint("WrongConstant", "PrivateApi")
    private fun openNotifications() {
        runCatching {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar"))
        }.onFailure { logEvent(this, "ERROR notifications: $it") }
    }

    private fun Modifier.swipes(canPullDown: () -> Boolean, onLeft: () -> Unit, onRight: () -> Unit, onDown: () -> Unit): Modifier =
        pointerInput(Unit) {
            val farEnough = 96.dp.toPx()
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startedAtTop = canPullDown()
                var dx = 0f
                var dy = 0f
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.firstOrNull()?.let { dx += it.positionChange().x; dy += it.positionChange().y }
                } while (event.changes.any { it.pressed })
                when {
                    dx > farEnough && abs(dx) > 2 * abs(dy) -> onRight()
                    dx < -farEnough && abs(dx) > 2 * abs(dy) -> onLeft()
                    dy > farEnough && abs(dy) > 2 * abs(dx) && startedAtTop -> onDown()
                }
            }
        }

    @Composable
    private fun HomeScreen() {
        val labels = remember(resumes) { launchableApps(this).associate { it.packageName to appLabel(this, it.packageName) } }
        val favorites = remember { mutableStateListOf<String>().apply { addAll(loadHomeFavorites(this@HomeActivity)) } }
        fun toggleFavorite(entry: String) {
            if (entry in favorites) favorites.remove(entry) else favorites.add(entry)
            saveHomeFavorites(this, favorites.toList())
        }
        val now by produceState(LocalDateTime.now()) {
            while (true) {
                value = LocalDateTime.now()
                delay(10_000)
            }
        }
        if (page == Page.HOME) HomePage(now, favorites, labels, ::toggleFavorite) else AppsPage(favorites, labels, ::toggleFavorite)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun HomePage(now: LocalDateTime, favorites: List<String>, labels: Map<String, String>, onToggle: (String) -> Unit) {
        val defaults = remember(resumes) { defaultApps(this) }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 32.dp).swipes({ true }, { page = Page.APPS }, ::openGoogle, ::openNotifications),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.padding(top = 48.dp)) {
                Text(now.format(DateTimeFormatter.ofPattern("h:mm")), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onBackground)
                Text(now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(40.dp))
                favorites.filter { it == SETTINGS || it in labels }.forEach { entry ->
                    Text(
                        if (entry == SETTINGS) "Focus settings" else labels[entry].orEmpty(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = { openEntry(entry) }, onLongClick = { onToggle(entry) }).padding(vertical = 10.dp),
                    )
                }
                Text(
                    "Swipe left for all apps. Hold an app there to add it here, hold it here to remove it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                defaults.phone?.let { pkg -> Text("Phone", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.clickable { openEntry(pkg) }.padding(8.dp)) }
                defaults.camera?.let { pkg -> Text("Camera", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.clickable { openEntry(pkg) }.padding(8.dp)) }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun AppsPage(favorites: List<String>, labels: Map<String, String>, onToggle: (String) -> Unit) {
        val config = remember(resumes) { loadConfig(this) }
        val apps = remember(labels) { launchableApps(this).sortedBy { labels[it.packageName].orEmpty().lowercase() } }
        val groups = remember(apps, config) { apps.groupBy { categoryOf(it, config.definitions) } }
        val categories = remember(groups, config) { categoriesOf(config.definitions).filter { it in groups.keys } }
        var selected by rememberSaveable { mutableStateOf(ALL) }
        var query by rememberSaveable { mutableStateOf("") }
        val listState = rememberLazyListState()
        val inCategory = when (selected) {
            ALL -> apps
            UNSORTED -> groups[null].orEmpty()
            else -> categories.firstOrNull { it.id == selected }?.let { groups[it] }.orEmpty()
        }
        val shown = if (query.isBlank()) inCategory else apps.filter { labels[it.packageName].orEmpty().contains(query.trim(), ignoreCase = true) }

        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp).swipes({ !listState.canScrollBackward }, {}, { page = Page.HOME }, ::openNotifications)) {
            Column(Modifier.width(112.dp).padding(top = 24.dp)) {
                CategoryLabel("All apps", selected == ALL) { selected = ALL; query = "" }
                categories.forEach { category -> CategoryLabel(category.label, selected == category.id) { selected = category.id; query = "" } }
                if (groups.containsKey(null)) CategoryLabel("Other", selected == UNSORTED) { selected = UNSORTED; query = "" }
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Search apps") },
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
                )
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    if (query.isBlank() && selected == ALL) item {
                        AppRow("Focus settings", SETTINGS in favorites, { openEntry(SETTINGS) }, { onToggle(SETTINGS) }, strong = true)
                    }
                    items(shown, key = { it.packageName }) { app ->
                        AppRow(labels[app.packageName].orEmpty(), app.packageName in favorites, { openEntry(app.packageName) }, { onToggle(app.packageName) })
                    }
                }
            }
        }
    }

    @Composable
    private fun CategoryLabel(text: String, selected: Boolean, onClick: () -> Unit) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        )
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun AppRow(label: String, onHome: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, strong: Boolean = false) {
        Column(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
                color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            )
            if (onHome) Text("On home screen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
