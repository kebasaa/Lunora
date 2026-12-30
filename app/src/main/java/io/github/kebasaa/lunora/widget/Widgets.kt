package io.github.kebasaa.lunora.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import io.github.kebasaa.lunora.MainActivity
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.tracking.RecoveryStore
import io.github.kebasaa.lunora.tracking.TrackingService
import java.text.DateFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

/** What the widget and the tile show: the running night, or tonight's alarm (08 §10.4). */
internal object WidgetState {
    /** [tracking]: a night is running. [alarmOnly]: it is only an alarm, without tracking. */
    data class View(val tracking: Boolean, val title: String, val sub: String, val alarmOnly: Boolean = false)

    fun of(c: Context): View {
        val rec = RecoveryStore(c).load()
        if (rec != null) {
            val since = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(rec.startMs))
            val alarm = rec.alarm?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.deadline)) }
            if (rec.source == AlarmOnly.SOURCE) return View(true, alarm ?: "–", c.getString(R.string.widget_alarm_set), alarmOnly = true)
            return View(true, c.getString(R.string.widget_tracking), c.getString(R.string.widget_since, since) + (alarm?.let { " · ⏰ $it" } ?: ""))
        }
        val s = Settings(c)
        if (s.alarmType == AlarmType.NONE) return View(false, c.getString(R.string.widget_no_alarm), c.getString(R.string.widget_tap_start))
        val fmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        val minutes = s.nextWakeMinutes()
        val t = LocalTime.of(minutes / 60, minutes % 60)
        val sub = if (s.alarmType == AlarmType.SMART && s.windowSeconds > 0 && NightMode.canTrack(c, s))
            c.getString(R.string.widget_window, t.minusSeconds(s.windowSeconds.toLong()).format(fmt)) else c.getString(R.string.widget_exact)
        return View(false, t.format(fmt), sub)
    }

    fun openApp(c: Context, action: String?, code: Int, method: String? = null): PendingIntent = PendingIntent.getActivity(
        c, code,
        Intent(c, MainActivity::class.java).apply {
            action?.let { setAction(it) }; method?.let { putExtra(MainActivity.EXTRA_METHOD, it) }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Refreshes every widget and the tile. Cheap; call when a night starts/stops or the alarm changes. */
    fun refresh(c: Context) {
        runCatching {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, NextAlarmWidget::class.java))
            if (ids.isNotEmpty()) NextAlarmWidget.render(c, m, ids)
        }
        runCatching { TileService.requestListeningState(c, ComponentName(c, TrackingTile::class.java)) }
    }
}

/** 2×1 widget: next alarm or window, with a start button; while tracking, time since start and an open button. */
class NextAlarmWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = render(c, m, ids)

    companion object {
        fun render(c: Context, m: AppWidgetManager, ids: IntArray) {
            val v = WidgetState.of(c)
            val rv = RemoteViews(c.packageName, R.layout.widget_next).apply {
                setTextViewText(R.id.widget_title, v.title)
                setTextViewText(R.id.widget_sub, v.sub)
                setTextViewText(R.id.widget_button, c.getString(if (v.tracking) R.string.widget_open else R.string.widget_start))
                // Starting goes through the activity: the microphone may only start from the foreground (01 §3).
                setOnClickPendingIntent(R.id.widget_button,
                    if (v.tracking) WidgetState.openApp(c, null, 40) else WidgetState.openApp(c, MainActivity.ACTION_START_ALARM, 41, "widget"))
                setOnClickPendingIntent(R.id.widget_root, WidgetState.openApp(c, null, 40))
            }
            m.updateAppWidget(ids, rv)
        }
    }
}

/** Quick-settings tile: starts a night (through the app) or stops the running one. */
class TrackingTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val v = WidgetState.of(this)
        qsTile?.apply {
            state = if (v.tracking) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = getString(if (v.alarmOnly) R.string.tile_cancel else if (v.tracking) R.string.tile_stop else R.string.tile_start)
            if (Build.VERSION.SDK_INT >= 29) subtitle = if (v.tracking && !v.alarmOnly) v.sub else v.title
            icon = Icon.createWithResource(this@TrackingTile, R.drawable.ic_stat_moon)
            updateTile()
        }
    }

    // The Intent overload is used only below API 34, where the PendingIntent one doesn't exist.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        if (WidgetState.of(this).tracking) {
            if (AlarmOnly.pending(this) != null) AlarmOnly.cancel(this) else TrackingService.send(this, TrackingService.ACTION_STOP)
            qsTile?.apply { state = Tile.STATE_INACTIVE; label = getString(R.string.tile_start); updateTile() }
            return
        }
        val start = { if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(WidgetState.openApp(this, MainActivity.ACTION_START_ALARM, 42, "tile"))
            else startActivityAndCollapse(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_START_ALARM).putExtra(MainActivity.EXTRA_METHOD, "tile").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (isLocked) unlockAndRun(start) else start()
    }
}
