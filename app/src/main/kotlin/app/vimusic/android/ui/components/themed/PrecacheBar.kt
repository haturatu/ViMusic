package app.vimusic.android.ui.components.themed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vimusic.android.R
import app.vimusic.android.service.downloadState
import app.vimusic.android.service.precacheProgress
import app.vimusic.core.ui.LocalAppearance
import kotlin.math.abs

@Composable
fun PrecacheBar(insets: WindowInsets, content: @Composable () -> Unit) {
    val downloading by downloadState.collectAsStateWithLifecycle()
    val progress by precacheProgress.collectAsStateWithLifecycle()
    val batch = progress
    val active = batch?.finished == false
    var expanded by remember(active) { mutableStateOf(false) }
    // Observe the parent so taps and horizontal gestures still reach the toolbar.
    val swipe = if (!active) Modifier else Modifier.pointerInput(insets, expanded) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val y = down.position.y - insets.getTop(this@pointerInput)
            if (y !in 0f..(if (expanded) 60.dp else 32.dp).toPx()) return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    ?: break
                if (!change.pressed) break
                val delta = change.position - down.position
                if (abs(delta.x) > viewConfiguration.touchSlop) break
                if (abs(delta.y) > viewConfiguration.touchSlop) {
                    if ((delta.y > 0) != expanded) {
                        change.consume()
                        expanded = !expanded
                    }
                    break
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().then(swipe)) {
        content()
        if (batch == null && !downloading) return@Box
        val (colors, typography) = LocalAppearance.current
        val label = when {
            batch == null -> null
            !batch.finished -> stringResource(R.string.precache_progress, batch.saved, batch.total)
            batch.failed > 0 -> stringResource(R.string.precache_failed, batch.saved, batch.total, batch.failed)
            else -> stringResource(R.string.precache_complete, batch.saved)
        }
        val toggle = stringResource(if (expanded) R.string.precache_hide else R.string.precache_show)
        Column(Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            AnimatedVisibility(expanded || batch?.finished == true) {
                if (label != null) BasicText(
                    text = label,
                    style = typography.xs.copy(color = colors.text),
                    modifier = Modifier.fillMaxWidth().background(colors.background1)
                        .clickable(enabled = active, onClickLabel = toggle) { expanded = false }
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                )
            }
            if (batch?.finished != true) LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().semantics {
                    if (active) onClick(toggle) { expanded = !expanded; true }
                },
                progress = if (expanded && batch != null) batch.saved.toFloat() / batch.total else null
            )
        }
    }
}
