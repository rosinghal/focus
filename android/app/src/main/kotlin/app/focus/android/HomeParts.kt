package app.focus.android

import android.content.Context
import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.focus.core.Entertainment
import app.focus.core.categoriesOf
import app.focus.core.categoryOf
import app.focus.core.plural
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

val SleepBackdrop = Brush.verticalGradient(listOf(Color(0xFF0B0F19), Color(0xFF141A3B), Color(0xFF0B0F19)))

@Composable
fun AppName(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 26.sp, fontWeight = FontWeight.Light),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
        maxLines = 1,
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
    )
}

@Composable
fun CategoryCard(label: String, count: Int, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) "▾" else "▸", fontSize = 20.sp, modifier = Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(plural(count, "app"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (open) Column(Modifier.padding(start = 14.dp, end = 12.dp, bottom = 8.dp)) { content() }
    }
}

@Composable
fun CategorizedApps(
    apps: List<SleepApp>,
    definitions: Entertainment,
    listState: LazyListState,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val categories = remember(apps) {
        val byPackage = launchableApps(context).associateBy { it.packageName }
        apps.associate { it.packageName to byPackage[packageOfKey(it.packageName)]?.let { app -> categoryOf(app, definitions) } }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        searchFocus.requestFocus()
        keyboard?.show()
    }
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val searching = query.isNotBlank()
    val matching = if (searching) apps.filter { it.label.contains(query.trim(), ignoreCase = true) } else apps
    val groups = matching.groupBy { categories[it.packageName] }
    Column(modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("Search apps") },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
        )
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (categoriesOf(definitions) + null).forEach { category ->
                val inGroup = groups[category].orEmpty()
                if (inGroup.isNotEmpty()) {
                    val key = category?.id ?: "none"
                    item(key = key) {
                        CategoryCard(category?.label ?: "No category", inGroup.size, searching || key in expanded, { expanded = if (key in expanded) expanded - key else expanded + key }) {
                            inGroup.forEach { app -> AppName(app.label) { onOpen(app.packageName) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsCog(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Focus settings" },
        contentAlignment = Alignment.Center,
    ) {
        val tint = Color.White.copy(alpha = 0.6f)
        androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
            val c = center
            val gear = androidx.compose.ui.graphics.Path().apply {
                fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                val teeth = 8
                val outer = size.width * 0.48f
                val inner = size.width * 0.36f
                val step = 2 * Math.PI / teeth
                for (i in 0 until teeth) {
                    val base = i * step
                    listOf(base - step * 0.18 to inner, base - step * 0.10 to outer, base + step * 0.10 to outer, base + step * 0.18 to inner).forEachIndexed { index, (angle, radius) ->
                        val x = c.x + (Math.cos(angle) * radius).toFloat()
                        val y = c.y + (Math.sin(angle) * radius).toFloat()
                        if (i == 0 && index == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    val next = base + step * 0.5
                    lineTo(c.x + (Math.cos(next) * inner).toFloat(), c.y + (Math.sin(next) * inner).toFloat())
                }
                close()
                addOval(androidx.compose.ui.geometry.Rect(c, size.width * 0.15f))
            }
            drawPath(gear, tint)
        }
    }
}

@Composable
fun Dock(defaults: DefaultApps, showMessages: Boolean, onOpen: (DefaultAction, String?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DockButton("Phone", DockIcon.PHONE, Modifier.weight(1f)) { onOpen(DefaultAction.PHONE, defaults.phone) }
        if (showMessages) DockButton("Messages", DockIcon.MESSAGES, Modifier.weight(1f)) { onOpen(DefaultAction.MESSAGES, defaults.messages) }
        if (defaults.camera != null) DockButton("Camera", DockIcon.CAMERA, Modifier.weight(1f)) { onOpen(DefaultAction.CAMERA, defaults.camera) }
    }
}

@Composable
private fun DockButton(label: String, icon: DockIcon, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(52.dp)
            .clip(MaterialTheme.shapes.large)
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { DockGlyph(icon, Modifier.size(24.dp)) }
}

fun Modifier.swipes(
    canPullDown: () -> Boolean = { true },
    onLeft: (() -> Unit)? = null,
    onRight: (() -> Unit)? = null,
    onDown: (() -> Unit)? = null,
): Modifier = pointerInput(onLeft, onRight, onDown) {
    val farEnough = 96.dp.toPx()
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val startedAtTop = canPullDown()
        var dx = 0f
        var dy = 0f
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.firstOrNull()?.let { dx += it.positionChange().x; dy += it.positionChange().y }
            if (abs(dx) > viewConfiguration.touchSlop && abs(dx) > 2 * abs(dy)) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        when {
            dx > farEnough && abs(dx) > 2 * abs(dy) -> onRight?.invoke()
            dx < -farEnough && abs(dx) > 2 * abs(dy) -> onLeft?.invoke()
            dy > farEnough && abs(dy) > 2 * abs(dx) && startedAtTop -> onDown?.invoke()
        }
    }
}

@SuppressLint("WrongConstant", "PrivateApi")
fun expandNotifications(context: Context) {
    runCatching {
        Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(context.getSystemService("statusbar"))
    }.onFailure { logEvent(context, "ERROR notifications: $it") }
}

enum class DockIcon { PHONE, MESSAGES, CAMERA }

@Composable
internal fun DockGlyph(icon: DockIcon, modifier: Modifier) {
    val tint = Color.White.copy(alpha = 0.45f)
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.09f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        when (icon) {
            DockIcon.PHONE -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.22f, h * 0.10f)
                    lineTo(w * 0.40f, h * 0.10f)
                    lineTo(w * 0.47f, h * 0.34f)
                    lineTo(w * 0.36f, h * 0.44f)
                    cubicTo(w * 0.44f, h * 0.60f, w * 0.52f, h * 0.68f, w * 0.68f, h * 0.76f)
                    lineTo(w * 0.78f, h * 0.65f)
                    lineTo(w * 0.92f, h * 0.72f)
                    lineTo(w * 0.92f, h * 0.88f)
                    cubicTo(w * 0.52f, h * 1.00f, w * 0.0f, h * 0.48f, w * 0.22f, h * 0.10f)
                }
                drawPath(path, tint, style = stroke)
            }
            DockIcon.MESSAGES -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.06f, h * 0.12f, w * 0.94f, h * 0.74f, w * 0.18f, w * 0.18f))
                    moveTo(w * 0.28f, h * 0.74f)
                    lineTo(w * 0.24f, h * 0.94f)
                    lineTo(w * 0.50f, h * 0.74f)
                }
                drawPath(path, tint, style = stroke)
            }
            DockIcon.CAMERA -> {
                val body = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.04f, h * 0.26f, w * 0.96f, h * 0.88f, w * 0.14f, w * 0.14f))
                    moveTo(w * 0.32f, h * 0.26f)
                    lineTo(w * 0.40f, h * 0.12f)
                    lineTo(w * 0.60f, h * 0.12f)
                    lineTo(w * 0.68f, h * 0.26f)
                }
                drawPath(body, tint, style = stroke)
                drawCircle(tint, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.57f), style = stroke)
            }
        }
    }
}
