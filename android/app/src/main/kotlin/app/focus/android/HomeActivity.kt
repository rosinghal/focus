package app.focus.android

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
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
private const val ALL = "all"
private const val UNSORTED = "unsorted"

/**
 * Optional home screen: apps by category on the left, Focus settings as the first app, swipe right for Google and
 * down for notifications. Sleep hours still show the lock, because this activity counts as Focus's own UI.
 */
class HomeActivity : ComponentActivity() {
    private var resumes by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { ScreenRoot(dark = true) { HomeScreen() } }
    }

    override fun onResume() {
        super.onResume()
        resumes++
        val config = loadConfig(this)
        if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), isConfigured(config), loadPreviewUntil(this))) {
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        }
    }

    @Deprecated("Home has nothing to go back to")
    override fun onBackPressed() = Unit

    private fun open(intent: Intent?) {
        if (intent == null) return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { logEvent(this, "ERROR home open: $it") }
    }

    private fun openGoogle() =
        open(packageManager.getLaunchIntentForPackage(GOOGLE_APP) ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))

    @SuppressLint("WrongConstant", "PrivateApi")
    private fun openNotifications() {
        runCatching {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar"))
        }.onFailure { logEvent(this, "ERROR notifications: $it") }
    }

    @Composable
    private fun HomeScreen() {
        val config = remember(resumes) { loadConfig(this) }
        val apps = remember(resumes) {
            launchableApps(this).map { it to appLabel(this, it.packageName) }.sortedBy { it.second.lowercase() }
        }
        val groups = remember(apps, config) { apps.groupBy { categoryOf(it.first, config.definitions) } }
        val categories = remember(groups, config) { categoriesOf(config.definitions).filter { it in groups.keys } }
        var selected by rememberSaveable { mutableStateOf(ALL) }
        val shown = when (selected) {
            ALL -> apps
            UNSORTED -> groups[null].orEmpty()
            else -> categories.firstOrNull { it.id == selected }?.let { groups[it] }.orEmpty()
        }
        val listState = rememberLazyListState()
        val now by produceState(LocalDateTime.now()) {
            while (true) {
                value = LocalDateTime.now()
                delay(10_000)
            }
        }

        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .pointerInput(Unit) {
                    val farEnough = 96.dp.toPx()
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val startedAtTop = !listState.canScrollBackward
                        var dx = 0f
                        var dy = 0f
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.firstOrNull()?.let { dx += it.positionChange().x; dy += it.positionChange().y }
                        } while (event.changes.any { it.pressed })
                        when {
                            dx > farEnough && abs(dx) > 2 * abs(dy) -> openGoogle()
                            dy > farEnough && abs(dy) > 2 * abs(dx) && startedAtTop -> openNotifications()
                        }
                    }
                },
        ) {
            Column(Modifier.width(112.dp).padding(top = 24.dp)) {
                CategoryLabel("All apps", selected == ALL) { selected = ALL }
                categories.forEach { category -> CategoryLabel(category.label, selected == category.id) { selected = category.id } }
                if (groups.containsKey(null)) CategoryLabel("Other", selected == UNSORTED) { selected = UNSORTED }
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    now.format(DateTimeFormatter.ofPattern("h:mm")),
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    item { AppRow("Focus settings", strong = true) { open(Intent(this@HomeActivity, MainActivity::class.java)) } }
                    items(shown, key = { it.first.packageName }) { (app, label) ->
                        AppRow(label) { open(packageManager.getLaunchIntentForPackage(app.packageName)) }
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

    @Composable
    private fun AppRow(label: String, strong: Boolean = false, onClick: () -> Unit) {
        Text(
            label,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
            color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        )
    }
}
