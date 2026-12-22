package io.github.kebasaa.lunora.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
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
    BoxWithConstraints(modifier.fillMaxSize().background(Night)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        var sky by remember(w, h) { mutableStateOf(NightSky.cached(w, h)) }
        val ready = remember(w, h) { sky != null }
        LaunchedEffect(w, h) { if (sky == null) sky = withContext(Dispatchers.Default) { NightSky.get(w, h) } }
        // The first time it fades in; after that it is there at once.
        val shown by animateFloatAsState(if (sky != null) 1f else if (ready) 1f else 0f, tween(600), label = "sky")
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
 * Draws the sky itself, so there is no picture to license. It is drawn once per screen size and then reused: the haze
 * on a coarse grid that is scaled up, the stars at full size.
 */
object NightSky {
    private const val GRID = 4
    private var last: Triple<Int, Int, ImageBitmap>? = null

    fun cached(w: Int, h: Int): ImageBitmap? = last?.takeIf { it.first == w && it.second == h }?.third

    @Synchronized
    fun get(w: Int, h: Int): ImageBitmap? {
        cached(w, h)?.let { return it }
        if (w <= 0 || h <= 0 || w > 8_192 || h > 8_192) return null
        return runCatching { render(w, h).asImageBitmap() }.getOrNull()?.also { last = Triple(w, h, it) }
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
        val rnd = Random(7)
        val haze = IntArray(gw * gh)
        for (j in 0 until gh) {
            val y = j / gw.toFloat()
            val t = j / gh.toFloat()
            for (i in 0 until gw) {
                val x = i / gw.toFloat()
                val d = band(x, y, aspect)
                val clouds = cloud(x * 3.2f, y * 3.2f, 23, 5)
                val fine = cloud(x * 9, y * 9, 41, 4)
                val wide = bell(d, 0.26f)
                val core = bell(d + 0.02f, 0.10f)
                // Dark dust in front of the bright middle.
                val lane = bell(d - 0.012f + (cloud(x * 5, y * 5, 57, 5) - 0.5f) * 0.30f, 0.045f)
                val dust = lane * ((cloud(x * 4.5f, y * 4.5f, 71, 5) - 0.40f) / 0.22f).coerceIn(0f, 1f)
                val glow = (wide * (0.12f + 0.55f * clouds) + core * (0.10f + 0.96f * fine * clouds)).coerceIn(0f, 1f) * (1 - 0.62f * dust) * 0.62f
                val warm = (core * 0.75f).coerceIn(0f, 1f)
                val grain = rnd.nextFloat() - 0.5f // hides the steps between very dark shades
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
