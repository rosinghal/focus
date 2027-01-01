package app.focus.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

enum class SettingsTab(val title: String) { MODES("Modes"), CATEGORIES("Categories"), POMODORO("Pomodoro"), REPORT("Report"), SETUP("Setup") }

@Composable
fun SettingsTabBar(selected: SettingsTab, onSelect: (SettingsTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant)
    NavigationBar(containerColor = colors.background, tonalElevation = 0.dp, windowInsets = WindowInsets(0, 0, 0, 0)) {
        SettingsTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = { TabGlyph(tab) },
                label = { Text(tab.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.primary,
                    selectedTextColor = colors.primary,
                    indicatorColor = colors.primary.copy(alpha = 0.14f),
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
private fun TabGlyph(tab: SettingsTab) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        when (tab) {
            SettingsTab.MODES -> moon(color)
            SettingsTab.CATEGORIES -> grid(color)
            SettingsTab.POMODORO -> clock(color)
            SettingsTab.REPORT -> bars(color)
            SettingsTab.SETUP -> sliders(color)
        }
    }
}

private fun DrawScope.at(x: Float, y: Float) = Offset(size.width * x, size.height * y)

private val DrawScope.line get() = Stroke(size.width * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.moon(color: Color) {
    val full = Path().apply { addOval(Rect(at(0.5f, 0.5f), size.width * 0.4f)) }
    val cut = Path().apply { addOval(Rect(at(0.72f, 0.34f), size.width * 0.34f)) }
    drawPath(Path.combine(PathOperation.Difference, full, cut), color, style = line)
}

private fun DrawScope.grid(color: Color) = listOf(0.1f, 0.56f).forEach { x ->
    listOf(0.1f, 0.56f).forEach { y ->
        drawRoundRect(color, at(x, y), Size(size.width * 0.34f, size.height * 0.34f), CornerRadius(size.width * 0.08f), style = line)
    }
}

private fun DrawScope.clock(color: Color) {
    drawCircle(color, size.width * 0.4f, style = line)
    drawLine(color, center, at(0.5f, 0.27f), line.width, StrokeCap.Round)
    drawLine(color, center, at(0.66f, 0.58f), line.width, StrokeCap.Round)
}

private fun DrawScope.bars(color: Color) = listOf(0.2f to 0.55f, 0.5f to 0.15f, 0.8f to 0.38f).forEach { (x, top) ->
    drawLine(color, at(x, 0.87f), at(x, top), size.width * 0.14f, StrokeCap.Round)
}

private fun DrawScope.sliders(color: Color) = listOf(0.2f to 0.68f, 0.5f to 0.32f, 0.8f to 0.6f).forEach { (y, knob) ->
    val radius = 0.1f
    drawLine(color, at(0.1f, y), at(knob - radius, y), line.width, StrokeCap.Round)
    drawLine(color, at(knob + radius, y), at(0.9f, y), line.width, StrokeCap.Round)
    drawCircle(color, size.width * radius, at(knob, y), style = line)
}
