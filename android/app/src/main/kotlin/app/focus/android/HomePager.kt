package app.focus.android

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val HOME_PAGE = 0
private const val APPS_PAGE = 1
private val PULL_DISTANCE = 88.dp
private val FLICK_DISTANCE = 24.dp
private val FLICK_SPEED = 900.dp
private const val PULL_DAMPING = 0.35f
private const val EDGE_SWIPE_MS = 1_500L

@Composable
fun rememberHomePages(): PagerState = rememberPagerState { 2 }

/**
 * The home page and the apps page beside it, shared by the sleep and home screens. Sideways drags follow the finger;
 * [onPullRight] runs for a right swipe on the home page.
 */
@Composable
fun HomePager(
    pages: PagerState,
    onPullRight: (() -> Unit)?,
    home: @Composable (LazyListState, showApps: () -> Unit) -> Unit,
    apps: @Composable (LazyListState, active: Boolean, goBack: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val homeList = rememberLazyListState()
    val appsList = rememberLazyListState()
    val pullRight by rememberUpdatedState(onPullRight)
    var pulled by remember { mutableFloatStateOf(0f) }
    val pullPx = with(LocalDensity.current) { PULL_DISTANCE.toPx() }
    fun show(page: Int) {
        scope.launch { pages.animateScrollToPage(page) }
    }

    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val edgeSwipeAt = remember { longArrayOf(0L) }
    LaunchedEffect(keyboardOpen) {
        // The keyboard takes an edge swipe for itself and only closes, so the page change is done here.
        if (!keyboardOpen && pages.currentPage == APPS_PAGE && SystemClock.uptimeMillis() - edgeSwipeAt[0] < EDGE_SWIPE_MS) show(HOME_PAGE)
    }

    PredictiveBackHandler { progress ->
        var swiped = false
        var edge = BackEventCompat.EDGE_LEFT
        progress.collect {
            swiped = swiped || it.progress > 0f
            edge = it.swipeEdge
        }
        // A swipe that starts at the screen's edge arrives as Back, so it is treated as the swipe it looks like.
        when {
            pages.currentPage == APPS_PAGE -> show(HOME_PAGE)
            swiped && edge == BackEventCompat.EDGE_RIGHT -> show(APPS_PAGE)
            swiped -> pullRight?.invoke()
        }
    }

    Box(
        Modifier.fillMaxSize().pulls(
            canPullDown = { if (pages.currentPage == HOME_PAGE) !homeList.canScrollForward else !appsList.canScrollBackward },
            canPullRight = { pages.currentPage == HOME_PAGE && !pages.isScrollInProgress },
            onPull = { distance ->
                if (pullRight != null && pulled < pullPx && distance >= pullPx) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                pulled = distance
            },
            onRelease = { scope.launch { animate(pulled, 0f) { value, _ -> pulled = value } } },
            onRight = { pullRight?.invoke() },
            onTaken = { edgeSwipeAt[0] = SystemClock.uptimeMillis() },
            onDown = { expandNotifications(context) },
        ),
    ) {
        if (pullRight != null) {
            Text(
                "Google",
                style = MaterialTheme.typography.titleMedium,
                color = if (pulled >= pullPx) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp).graphicsLayer {
                    alpha = (pulled / pullPx).coerceIn(0f, 1f)
                    translationX = (pulled.coerceAtMost(pullPx) - pullPx) * 0.3f
                },
            )
        }
        HorizontalPager(
            state = pages,
            beyondViewportPageCount = 1,
            overscrollEffect = null,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = pulled * PULL_DAMPING
                alpha = if (pullRight == null) 1f else 1f - 0.5f * (pulled / pullPx).coerceIn(0f, 1f)
            },
        ) { page ->
            if (page == HOME_PAGE) home(homeList) { show(APPS_PAGE) }
            else apps(appsList, pages.settledPage == APPS_PAGE && pages.targetPage == APPS_PAGE) { show(HOME_PAGE) }
        }
    }
}

/** Tells where the other page is, and goes there when tapped. */
@Composable
fun PageHint(text: String, page: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) { Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (it == page) 0.8f else 0.25f))) }
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private enum class Axis { ACROSS, DOWN, OTHER }

/** Down and right swipes, by distance or by a quick flick. Left swipes belong to the pager inside. */
private fun Modifier.pulls(
    canPullDown: () -> Boolean,
    canPullRight: () -> Boolean,
    onPull: (Float) -> Unit,
    onRelease: () -> Unit,
    onRight: () -> Unit,
    onDown: () -> Unit,
    onTaken: () -> Unit,
): Modifier = pointerInput(Unit) {
    val far = PULL_DISTANCE.toPx()
    val flick = FLICK_DISTANCE.toPx()
    val fast = FLICK_SPEED.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val rightAllowed = canPullRight()
        val downAllowed = canPullDown()
        val speed = VelocityTracker().apply { addPointerInputChange(down) }
        var axis: Axis? = null
        var drag = Offset.Zero
        var opened = false
        var lifted = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val takenOver = !change.pressed && change.isConsumed
                speed.addPointerInputChange(change)
                drag = change.position - down.position
                if (axis == null && drag.getDistance() > viewConfiguration.touchSlop) {
                    axis = when {
                        event.changes.size > 1 -> Axis.OTHER
                        drag.x > abs(drag.y) && rightAllowed -> Axis.ACROSS
                        drag.y > abs(drag.x) && downAllowed -> Axis.DOWN
                        else -> Axis.OTHER
                    }
                }
                if (axis == Axis.ACROSS) onPull(drag.x.coerceAtLeast(0f))
                if (axis == Axis.DOWN) {
                    change.consume()
                    if (!opened && drag.y > far) {
                        opened = true
                        onDown()
                    }
                }
                if (!change.pressed) {
                    // Android took the swipe over for its Back gesture when the end arrives already consumed.
                    lifted = !takenOver
                    if (takenOver && drag.x > 0) onTaken()
                    break
                }
            }
        } finally {
            if (axis == Axis.ACROSS) onRelease()
        }
        if (!lifted) return@awaitEachGesture
        val velocity = speed.calculateVelocity()
        if (axis == Axis.ACROSS && (drag.x > far || drag.x > flick && velocity.x > fast)) onRight()
        if (axis == Axis.DOWN && !opened && drag.y > flick && velocity.y > fast) onDown()
    }
}
