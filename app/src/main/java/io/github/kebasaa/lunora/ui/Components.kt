package io.github.kebasaa.lunora.ui

import android.graphics.Paint
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.DawnBrush
import io.github.kebasaa.lunora.ui.theme.OnDawn
import io.github.kebasaa.lunora.ui.theme.SKY_DIM
import io.github.kebasaa.lunora.ui.theme.SkyBackground
import io.github.kebasaa.lunora.ui.theme.StageRem
import io.github.kebasaa.lunora.ui.theme.glass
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

/** The time in large, thin digits. Smaller with AM/PM, so that it always fits on one line. */
@Composable
fun BigClock(text: String, color: Color = Color.Unspecified) {
    val size = with(LocalDensity.current) { (if (text.length > 5) 62.dp else 92.dp).toSp() }
    Text(text, color = color, fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.ExtraLight, maxLines = 1, softWrap = false)
}

/** The one thing to do on a screen. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, height: Dp = 62.dp, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().height(height).shadow(18.dp, CircleShape, ambientColor = Dawn, spotColor = Dawn)
            .clip(CircleShape).background(DawnBrush).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = OnDawn, fontSize = 19.sp, fontWeight = FontWeight.SemiBold) }
}

/** A quieter button beside or below [MainButton]. */
@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, height: Dp = 48.dp, onClick: () -> Unit) {
    Box(
        modifier.height(height).clip(CircleShape).background(Color(0x1FFFFFFF)).border(1.dp, Color(0x26FFFFFF), CircleShape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = FontWeight.Medium) }
}

/** The tabs, as a bar that floats over the sky. */
@Composable
fun FloatingTabs(tabs: List<Triple<String, String, ImageVector>>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 10.dp).height(66.dp)
            .clip(CircleShape).background(Color(0xE6141A2E)).border(1.dp, Color(0x1AFFFFFF), CircleShape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (key, name, icon) ->
            val on = key == selected
            val color by animateColorAsState(if (on) Dawn else MaterialTheme.colorScheme.onSurfaceVariant, label = "tab")
            Column(
                Modifier.weight(1f).clip(CircleShape).selectable(on, role = Role.Tab) { onSelect(key) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(icon, null, Modifier.size(24.dp), tint = color)
                Text(name, color = color, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

/** Lets scrolling content fade out at the bottom instead of being cut off. */
fun Modifier.fadeBottom(length: Dp = 28.dp): Modifier = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - length.toPx(), endY = size.height), blendMode = BlendMode.DstIn)
}

/** One choice out of a few, side by side. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    Row(modifier.fillMaxWidth().glass(22.dp).padding(4.dp)) {
        options.forEach { (k, label) ->
            val on = k == value
            val back by animateColorAsState(if (on) Color(0x26FFFFFF) else Color.Transparent, label = "segment")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(back)
                    .selectable(on, role = Role.RadioButton) { onChange(k) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** An icon on a small tile of its own colour. */
@Composable
fun IconTile(icon: ImageVector, tint: Color) {
    Box(Modifier.padding(end = 14.dp).size(38.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(21.dp), tint = tint)
    }
}

/** A row that shows a setting and opens its page. Use inside [Section]. */
@Composable
fun SettingRow(icon: ImageVector, title: String, value: String? = null, tint: Color = StageRem, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, tint)
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        value?.let {
            Text(it, Modifier.padding(start = 8.dp).weight(0.8f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

class Stat(val icon: ImageVector, val label: String, val value: String, val tint: Color = StageRem)

/** Figures as small tiles. */
@Composable
fun StatGrid(stats: List<Stat>, columns: Int = 2) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        stats.chunked(columns).forEach { line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                line.forEach { s ->
                    Column(Modifier.weight(1f).fillMaxHeight().glass(20.dp).padding(horizontal = if (columns > 2) 12.dp else 14.dp, vertical = 12.dp)) {
                        Icon(s.icon, null, Modifier.size(18.dp), tint = s.tint)
                        Text(s.value, Modifier.padding(top = 6.dp), fontSize = if (columns > 2) 17.sp else 19.sp, fontWeight = FontWeight.SemiBold)
                        Text(s.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                repeat(columns - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private val WHEEL_ROW = 66.dp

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
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (h24) Wheel(24, hour, { "$it" }, "Hour", { typing = true }) { change(it * 60 + current % 60) }
            else Wheel(12, hour % 12, { if (it == 0) "12" else "$it" }, "Hour", { typing = true }) { change((current / 720 * 12 + it) * 60 + current % 60) }
            Text(":", Modifier.padding(bottom = 8.dp), fontSize = with(LocalDensity.current) { 54.dp.toSp() }, fontWeight = FontWeight.Light)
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
    val density = LocalDensity.current
    val row = with(density) { WHEEL_ROW.roundToPx() }
    // The rows have a fixed height, so the digits don't grow with the system font size: they are large already.
    val large = with(density) { 62.dp.toSp() }
    val small = with(density) { 30.dp.toSp() }
    val middle by remember(row) { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > row / 2) 1 else 0 } }
    // The time was changed elsewhere, e.g. in the dialog.
    LaunchedEffect(value) {
        if (!state.isScrollInProgress && middle % count != value) state.scrollToItem(count * turns / 2 + value)
    }
    LaunchedEffect(state, count) {
        snapshotFlow { if (state.isScrollInProgress) null else middle % count }.collect { if (it != null && it != shown) pick(it) }
    }
    LazyColumn(
        Modifier.width(108.dp).height(WHEEL_ROW * 3).semantics { contentDescription = "$name ${text(value)}" },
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
            ) { Text(text(i % count), Modifier.alpha(if (on) 1f else 0.38f), fontSize = if (on) large else small, fontWeight = FontWeight.Light,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum", lineHeight = large)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(minutes: Int, onDismiss: () -> Unit, title: String? = null, onSet: (Int) -> Unit) {
    val st = rememberTimePickerState(minutes / 60, minutes % 60, use24h(LocalContext.current))
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onSet(st.hour * 60 + st.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = title?.let { t -> { Text(t, style = MaterialTheme.typography.titleMedium) } },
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
