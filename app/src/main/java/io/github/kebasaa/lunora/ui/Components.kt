package io.github.kebasaa.lunora.ui

import android.graphics.Paint
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kebasaa.lunora.ui.theme.SKY_DIM
import io.github.kebasaa.lunora.ui.theme.SkyBackground
import kotlinx.coroutines.launch

/** A pushed page: back arrow, title and scrolling content over the dimmed sky. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    SkyBackground(strength = SKY_DIM) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            },
        ) { pad ->
            val m = Modifier.fillMaxSize().padding(pad)
            Column(if (scroll) m.verticalScroll(rememberScrollState()).padding(bottom = 24.dp) else m, content = content)
        }
    }
}

/** Large heading at the top of a tab. */
@Composable
fun TabTitle(title: String, sub: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            sub?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        actions()
    }
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick, modifier.fillMaxWidth(0.62f).height(60.dp), shape = CircleShape) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
}

/** One choice out of a few, side by side. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)).padding(4.dp)) {
        options.forEach { (k, label) ->
            val on = k == value
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onChange(k) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A row that shows a setting and opens its page. Use inside [Section]. */
@Composable
fun SettingRow(icon: ImageVector, title: String, value: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.padding(end = 14.dp), tint = MaterialTheme.colorScheme.tertiary)
        Text(title, Modifier.weight(1f))
        value?.let {
            Text(it, Modifier.padding(start = 8.dp).weight(0.8f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

class Stat(val icon: ImageVector, val label: String, val value: String)

/** Figures in two columns. */
@Composable
fun StatGrid(stats: List<Stat>) {
    stats.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            pair.forEach { s ->
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(s.icon, null, Modifier.padding(end = 10.dp).size(22.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Column {
                        Text(s.value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(s.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
}

private val WHEEL_ROW = 54.dp

/**
 * Time of day as turning wheels. A tap on the chosen number opens the clock dialog, where the time can also be typed.
 * [minutes] and [onChange] are minutes after midnight.
 */
@Composable
fun TimeWheel(minutes: Int, onChange: (Int) -> Unit) {
    val c = LocalContext.current
    val h24 = use24h(c)
    val current by rememberUpdatedState(minutes)
    val change by rememberUpdatedState(onChange)
    var typing by remember { mutableStateOf(false) }
    val hour = minutes / 60
    val minute = minutes % 60
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.width(if (h24) 210.dp else 270.dp).height(WHEEL_ROW + 6.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (h24) Wheel(24, hour, { "$it" }, "Hour", { typing = true }) { change(it * 60 + current % 60) }
            else Wheel(12, hour % 12, { if (it == 0) "12" else "$it" }, "Hour", { typing = true }) { change((current / 720 * 12 + it) * 60 + current % 60) }
            Text(":", fontSize = 38.sp, fontWeight = FontWeight.Light)
            Wheel(60, minute, { "%02d".format(it) }, "Minute", { typing = true }) { change(current / 60 * 60 + it) }
            if (!h24) TextButton(onClick = { change((current + 720) % 1440) }) { Text(if (hour < 12) "AM" else "PM", fontSize = 20.sp) }
        }
    }
    if (typing) TimeDialog(minutes, { typing = false }) { typing = false; onChange(it) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Wheel(count: Int, value: Int, text: (Int) -> String, name: String, onTap: () -> Unit, onPick: (Int) -> Unit) {
    // Long enough that nobody reaches an end.
    val turns = 400
    val state = rememberLazyListState(count * turns / 2 + value)
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onPick)
    val shown by rememberUpdatedState(value)
    val row = with(LocalDensity.current) { WHEEL_ROW.roundToPx() }
    val middle by remember(row) { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > row / 2) 1 else 0 } }
    // The time was changed elsewhere, e.g. in the dialog.
    LaunchedEffect(value) {
        if (!state.isScrollInProgress && middle % count != value) state.scrollToItem(count * turns / 2 + value)
    }
    LaunchedEffect(state, count) {
        snapshotFlow { if (state.isScrollInProgress) null else middle % count }.collect { if (it != null && it != shown) pick(it) }
    }
    LazyColumn(
        Modifier.width(84.dp).height(WHEEL_ROW * 3).semantics { contentDescription = "$name ${text(value)}" },
        state = state,
        contentPadding = PaddingValues(vertical = WHEEL_ROW),
        flingBehavior = rememberSnapFlingBehavior(state),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count * turns) { i ->
            val on = i == middle
            Box(
                Modifier.fillMaxWidth().height(WHEEL_ROW).clickable(interactionSource = null, indication = null) {
                    if (i == middle) onTap() else scope.launch { state.animateScrollToItem(i) }
                },
                contentAlignment = Alignment.Center,
            ) { Text(text(i % count), Modifier.alpha(if (on) 1f else 0.4f), fontSize = if (on) 40.sp else 28.sp, fontWeight = FontWeight.Light) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(minutes: Int, onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    val st = rememberTimePickerState(minutes / 60, minutes % 60, use24h(LocalContext.current))
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onSet(st.hour * 60 + st.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = { TimePicker(st) },
    )
}

/** Paint for axis labels in the secondary text colour. */
@Composable
fun rememberLabelPaint(): Paint {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val px = with(LocalDensity.current) { 11.sp.toPx() }
    return remember(color, px) { Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = px } }
}

/** Writes [text] with its baseline at [y]; [align] says which side of [x] it is on. */
fun DrawScope.label(text: String, x: Float, y: Float, paint: Paint, align: Paint.Align = Paint.Align.LEFT) {
    paint.textAlign = align
    drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
}
