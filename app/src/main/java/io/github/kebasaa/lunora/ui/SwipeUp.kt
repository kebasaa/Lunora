package io.github.kebasaa.lunora.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.ui.theme.Dawn

/**
 * Swipe up to do something that must not happen by accident in the dark. [text] follows the finger; past the threshold
 * the phone vibrates and the text becomes [release], and letting go runs [onDone]. A screen reader can simply activate it.
 */
@Composable
fun SwipeUp(text: String, release: String, modifier: Modifier = Modifier, color: Color = Color.White, onStart: () -> Unit = {}, onDone: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val needed = with(LocalDensity.current) { 110.dp.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val started by rememberUpdatedState(onStart)
    val done by rememberUpdatedState(onDone)
    val far = offset <= -needed

    Column(
        modifier.fillMaxWidth()
            .draggable(
                rememberDraggableState { d ->
                    val before = offset
                    offset = (offset + d).coerceIn(-needed * 1.2f, 0f)
                    if (before > -needed && offset <= -needed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                Orientation.Vertical,
                onDragStarted = { dragging = true; started() },
                onDragStopped = {
                    dragging = false
                    if (offset <= -needed) done()
                    animate(offset, 0f) { v, _ -> if (!dragging) offset = v }
                },
            )
            .semantics(mergeDescendants = true) { onClick(text) { done(); true } }
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tint = lerp(color, Dawn, (-offset / needed).coerceIn(0f, 1f))
        Column(Modifier.graphicsLayer { translationY = offset }, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.KeyboardArrowUp, null, Modifier.size(36.dp), tint = tint)
            Text(if (far) release else text, color = tint)
        }
    }
}
