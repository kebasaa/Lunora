package io.github.kebasaa.lunora.ui.theme

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.stream.IntStream
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Sky strength behind pages with a lot of text. */
const val SKY_DIM = 0.45f

/**
 * A starry sky with the Milky Way and a first glow of dawn at the horizon, behind [content]. [strength] below 1 dims it
 * so that text stays readable; [dawn] is how far the light has risen, 0 to 1.
 */
@Composable
fun SkyBackground(modifier: Modifier = Modifier, strength: Float = 1f, dawn: Float = 0.4f, content: @Composable BoxScope.() -> Unit) {
    val dimmed by animateFloatAsState(strength, tween(400), label = "strength")
    val risen by animateFloatAsState(dawn, tween(1_500), label = "dawn")
    val c = LocalContext.current
    BoxWithConstraints(modifier.fillMaxSize().background(Night)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        var sky by remember(w, h) { mutableStateOf(NightSky.now(c, w, h)) }
        val ready = remember(w, h) { sky != null }
        LaunchedEffect(w, h) { if (sky == null) sky = withContext(Dispatchers.Default) { NightSky.get(c, w, h) } }
        // Only the very first time on this phone it has to be drawn, and fades in; after that it is there at once.
        val shown by animateFloatAsState(if (sky != null) 1f else if (ready) 1f else 0f, tween(400), label = "sky")
        if (shown < 1f) Box(Modifier.fillMaxSize().alpha(dimmed).background(Brush.verticalGradient(listOf(Color(0xFF090D1E), Color(0xFF161D34)))))
        sky?.let { Image(it, null, Modifier.fillMaxSize().alpha(shown * dimmed), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().drawBehind {
            if (size.minDimension <= 0f) return@drawBehind // a gradient needs a radius
            // The light spreads from below the edge, wider than the screen, so it reads as a horizon.
            val light = 0.35f + 0.65f * risen
            val center = Offset(size.width / 2, size.height * 1.12f)
            drawRect(Brush.radialGradient(
                0f to Color(0xFFFFA060).copy(alpha = 0.85f * light),
                0.40f to Color(0xFFE8788A).copy(alpha = 0.50f * light),
                0.70f to Color(0xFF6048AA).copy(alpha = 0.22f * light),
                1f to Color.Transparent,
                center = center, radius = size.height * (0.42f + 0.50f * risen),
            ), alpha = dimmed)
        })
        content()
    }
}

/**
 * Draws the sky itself, so there is no picture to license: the haze on a coarse grid that is scaled up, the stars at
 * full size. That takes a moment, so it is done once per screen size and the result is kept in the app's cache.
 */
object NightSky {
    private const val GRID = 4
    /** Raise this when the drawing changes, so that kept pictures of the old one are dropped. */
    private const val LOOK = "sky-2-"
    @Volatile private var last: Triple<Int, Int, ImageBitmap>? = null

    private fun cached(w: Int, h: Int): ImageBitmap? = last?.takeIf { it.first == w && it.second == h }?.third
    private fun file(c: Context, w: Int, h: Int) = File(c.cacheDir, "$LOOK${w}x$h.jpg")

    /** Loads or draws the sky for the window of [a] in the background, ahead of its first frame. */
    fun preload(a: Activity) {
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) a.windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
        else DisplayMetrics().also { @Suppress("DEPRECATION") a.windowManager.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        val app = a.applicationContext
        if (cached(w, h) == null) thread(name = "lunora-sky") { get(app, w, h) }
    }

    /** The sky if it can be had without drawing it. Loading takes a few hundredths of a second, so the first frame waits. */
    fun now(c: Context, w: Int, h: Int): ImageBitmap? =
        cached(w, h) ?: if (runCatching { file(c, w, h).exists() }.getOrDefault(false)) get(c, w, h) else null

    @Synchronized
    fun get(c: Context, w: Int, h: Int): ImageBitmap? {
        cached(w, h)?.let { return it }
        if (w <= 0 || h <= 0 || w > 8_192 || h > 8_192) return null
        val kept = runCatching { file(c, w, h).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } }.getOrNull()
        val sky = kept ?: runCatching { render(w, h) }.getOrNull() ?: return null
        if (kept == null) thread(name = "lunora-sky-save") { runCatching { save(c, sky, file(c, w, h)) } }
        return sky.asImageBitmap().also { last = Triple(w, h, it) }
    }

    /** Written beside the target and renamed, so a half-written picture is never loaded. */
    private fun save(c: Context, sky: Bitmap, to: File) {
        c.cacheDir.listFiles()?.filter { it.name.startsWith("sky-") && !it.name.startsWith(LOOK) }?.forEach { it.delete() }
        val tmp = File(to.path + ".tmp")
        val ok = tmp.outputStream().use { sky.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        if (!ok || !tmp.renameTo(to)) tmp.delete()
    }

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1274126177
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 65535f
    }

    private fun noise(x: Float, y: Float, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        var fx = x - xi
        var fy = y - yi
        fx = fx * fx * (3 - 2 * fx)
        fy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, seed)
        val b = hash(xi + 1, yi, seed)
        val c = hash(xi, yi + 1, seed)
        val d = hash(xi + 1, yi + 1, seed)
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy
    }

    /** Several layers of noise, each finer and fainter than the one before; about 0 to 1. */
    private fun cloud(x0: Float, y0: Float, seed: Int, layers: Int): Float {
        var x = x0
        var y = y0
        var sum = 0f
        var weight = 0.5f
        for (i in 0 until layers) {
            sum += weight * noise(x, y, seed + i)
            x *= 2.03f; y *= 2.03f; weight /= 2
        }
        return sum / (1 - 0.5f.pow(layers))
    }

    private fun bell(d: Float, width: Float) = exp(-(d / width) * (d / width))

    /** Distance from the middle of the Milky Way, which crosses the screen diagonally and wavers a little. */
    private fun band(x: Float, y: Float, aspect: Float): Float {
        val angle = Math.toRadians(-62.0)
        val dx = x - 0.56f
        val dy = y - aspect * 0.42f
        return (-dx * sin(angle) + dy * cos(angle)).toFloat() + (cloud(x * 1.6f, y * 1.6f, 11, 3) - 0.5f) * 0.22f
    }

    private fun render(w: Int, h: Int): Bitmap {
        val gw = (w / GRID).coerceAtLeast(2)
        val gh = (h / GRID).coerceAtLeast(2)
        val aspect = gh / gw.toFloat()
        val haze = IntArray(gw * gh)
        // On all cores: rows don't depend on each other.
        IntStream.range(0, gh).parallel().forEach { j ->
            val y = j / gw.toFloat()
            val t = j / gh.toFloat()
            for (i in 0 until gw) {
                val x = i / gw.toFloat()
                val d = band(x, y, aspect)
                val clouds = cloud(x * 3.2f, y * 3.2f, 23, 5)
                val wide = bell(d, 0.26f)
                val core = bell(d + 0.02f, 0.10f)
                val middle = abs(d) < 0.32f // outside it, the fine detail below can't be seen
                val fine = if (middle) cloud(x * 9, y * 9, 41, 4) else 0f
                // Dark dust in front of the bright middle.
                val lane = if (middle) bell(d - 0.012f + (cloud(x * 5, y * 5, 57, 5) - 0.5f) * 0.30f, 0.045f) else 0f
                val dust = if (lane > 0.002f) lane * ((cloud(x * 4.5f, y * 4.5f, 71, 5) - 0.40f) / 0.22f).coerceIn(0f, 1f) else 0f
                val glow = (wide * (0.12f + 0.55f * clouds) + core * (0.10f + 0.96f * fine * clouds)).coerceIn(0f, 1f) * (1 - 0.62f * dust) * 0.62f
                val warm = (core * 0.75f).coerceIn(0f, 1f)
                val grain = hash(i, j, 97) - 0.5f // hides the steps between very dark shades
                fun channel(top: Float, bottom: Float, cool: Float, warmth: Float) =
                    (top + (bottom - top) * t + (cool + (warmth - cool) * warm) * glow + grain + 0.5f).toInt().coerceIn(0, 255)
                haze[j * gw + i] = (0xFF shl 24) or (channel(9f, 22f, 112f, 214f) shl 16) or (channel(13f, 29f, 130f, 176f) shl 8) or channel(30f, 52f, 190f, 150f)
            }
        }
        val small = Bitmap.createBitmap(haze, gw, gh, Bitmap.Config.ARGB_8888)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(small, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        small.recycle()

        val rnd = Random(7)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val tints = intArrayOf(0xFFFFFF, 0xC8D8FF, 0xFFE2C4)
        val scale = w.coerceAtMost(h) / 1080f
        repeat((w / scale * (h / scale) / 420).toInt()) {
            val x = rnd.nextFloat()
            val y = rnd.nextFloat() * aspect
            val dense = 0.16f + 0.84f * bell(band(x, y, aspect), 0.17f)
            val big = rnd.nextFloat().pow(14)
            val faint = rnd.nextFloat()
            val tint = tints[rnd.nextInt(tints.size)]
            if (rnd.nextFloat() > dense) return@repeat
            val r = (0.55f + 2f * big) * scale
            val alpha = (0.12f + 0.38f * faint * faint + 0.6f * big).coerceAtMost(1f)
            fun dot(radius: Float, a: Float) {
                paint.color = tint or ((a * 255).toInt() shl 24)
                canvas.drawCircle(x * w, y * w, radius, paint)
            }
            if (big > 0.5f) { dot(r * 3.2f, 0.07f); dot(r * 1.9f, 0.14f) }
            dot(r, alpha)
        }
        return out
    }
}
