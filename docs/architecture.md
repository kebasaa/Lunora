# Lunora architecture

## Stack

| Concern | Choice | Why |
|---|---|---|
| Language | Kotlin 2.4 (JVM 17) | First-class on Android; the same language for app and pure logic. |
| UI | Jetpack Compose + Material 3 | Small, declarative, no XML layouts; Apache-2.0. |
| Storage | Room (SQLite) + SharedPreferences | Typed queries and migrations; all data stays in app-private storage. |
| Background | Foreground `Service` + `AlarmManager.setAlarmClock` + broadcast receivers | The only APIs that give exact, Doze-exempt alarms and an all-night microphone. WorkManager is used for nothing time-critical. |
| Audio | `AudioRecord` (PCM 16-bit mono, 44.1 kHz) + own DSP in `:core` | No native code to build; testable on the JVM. |
| Sound classifier | YAMNet (Apache-2.0, TFLite on LiteRT) behind the `ChunkClassifier` interface, fused with the DSP rules in `:core` | Resampling, class mapping, grid interpolation and fusion are pure Kotlin in `:core` and unit-tested; `:app` holds only the interpreter wrapper (decisions.md D23). |
| Build | Gradle 9.7 wrapper, AGP 9.3, GitHub Actions | Built only in CI. |

Every dependency is Apache-2.0 or MIT/BSD and GPL-3.0 compatible. There is no Google Play Services, Firebase, analytics,
ads, billing or accounts. The only network use is the opt-in weather lookup: one request per night to open-meteo.com (no key), carrying a position rounded to about 1 km. `dependenciesInfo` is excluded from the APK so
F-Droid can build it reproducibly.

## Modules

```
:core   pure Kotlin/JVM library, no Android imports
        alarm/      wake-window planning, the smart-wake decision rule (05), the suggested wake-up time (UsualWake)
        audio/      mel front-end, levels, event rules, snore episodes, breathing rate (03)
        analysis/   movement epochs, asleep/awake timeline, stage heuristic (04)
        metrics/    per-night metrics, quality score, consistency, trends, weekly report (06)
        sound/      synthesised alarm tones and sleep-aid noises (no bundled audio)
:app    Android application
        data/       Room entities/DAOs, repository, settings, export/import (zip + CSV)
        tracking/   TrackingService (foreground), audio + accelerometer capture, clip writer
        alarm/      AlarmScheduler, receivers (boot, time zone, time set, package replaced, keep-alive),
                    AlarmRingActivity, AlarmRinger (fade-in, vibration, gestures), AlarmSound (sounds and their
                    copies), AlarmOnly (nights without tracking), bedtime reminders
        sleepaid/   sleep-aid playback service
        ui/         Compose screens: alarm (first tab), journal, trends + weekly report, night, sound picker, sleep
                    sounds, onboarding. StartNight holds the checks between Start and the night, Components the
                    shared parts, settings/ the profile tab and its pages, theme/ the colours and the drawn sky
```

All decision logic (when to ring, what is asleep, which sound is a snore, every metric) lives in `:core` and is covered by
plain JUnit tests that run with `./gradlew test`. The app only feeds it samples and timestamps and persists the result.

## Meeting the platform requirements (01-platform.md)

### Exact alarms
- `AlarmScheduler` uses `AlarmManager.setAlarmClock()` only. That form is exempt from Doze and app standby, and shows the
  alarm icon. Each purpose has its own request code: `ARM` (window start), `DEADLINE` (window end), `NO_SNOOZE`
  (intelligent-snooze cut-off), `KEEP_ALIVE` (watchdog), so none replaces another.
- The `PendingIntent` targets a broadcast receiver (`AlarmReceiver`), not the service, so it also fires when the process is
  dead. The receiver forwards to the running service, or, if there is none, rings directly via the ringing notification.
- Permissions: `USE_EXACT_ALARM` (API 33+, alarm-clock apps) and `SCHEDULE_EXACT_ALARM` with `maxSdkVersion=32`.
  Before starting a session with an alarm, `canScheduleExactAlarms()` is checked; if false the session is not started
  and the user is sent to the "Alarms & reminders" page.
- Triggers are always computed from the stored **local wall-clock time and zone** (`LocalDate` + `LocalTime` →
  `ZonedDateTime` → instant), never by adding 24 h to an instant, so DST and zone changes are correct.

### Suggested wake-up time
`UsualWake` in `:core` picks the time that the alarm screen, the widget and the tile offer, from the usual times of the
weekdays (`Settings.nextWakeMinutes`, decisions.md D47). It schedules nothing: Start saves the shown time and sets the
alarm as before.

### Nights without tracking
`AlarmOnly` writes the same recovery record as a tracked night, with source `none`, and sets one alarm clock. Nothing runs
overnight. When the alarm is due, `AlarmReceiver` starts `TrackingService`, which rings, snoozes and stops as usual but
skips the microphone, the sensors, the watchdog and the database. Boot, update, clock and time-zone events re-arm it.

### Overnight foreground microphone service that survives Doze
- `TrackingService` is started with `startForegroundService()` from the user's tap (the app is in the foreground, which
  Android 11+ requires for a microphone FGS) and calls `startForeground()` immediately with an ongoing, silent,
  low-importance notification.
- The service type is chosen at runtime (decisions.md D43): `MICROPHONE` when the microphone may be used, `HEALTH` (API 34+)
  for nights by motion, and `SYSTEM_EXEMPTED` (API 34+) for a ringing alarm without tracking. While a tracked night rings,
  the running service keeps its type, because a change from the background could be refused. `HEALTH` and
  `SYSTEM_EXEMPTED` stand in for each other. If Android refuses every type, nothing can run in the background, so
  `Notifications.backupAlarm` rings: a notification that repeats the phone's alarm sound without any service.
- It holds one `PARTIAL_WAKE_LOCK` for the whole session (released on stop), registers the accelerometer with an explicit
  period and `maxReportLatencyUs = 0`, and records with `AudioRecord` on its own thread. Doze does not suspend a
  foreground service holding a wake lock.
- State (session id, start, alarm plan, last epoch, smart-rule state) is persisted every 30 s epoch. The service returns
  `START_STICKY`; on a null-intent restart it resumes from persisted state (accelerometer only, since the microphone
  cannot be restarted from the background) and marks the gap as "no data".
- `KEEP_ALIVE` alarm every 10 min: if the service is gone it posts a "tracking stopped" notification and re-arms the alarm.
- Battery: before the first session, `isIgnoringBatteryOptimizations()` and `isBackgroundRestricted()` are checked and the
  user can open Android's list of exceptions (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`), with a short instruction. Sessions closed by process death are counted and re-show
  the warning.

### Reboot, app update, time-zone and clock changes
`SystemEventsReceiver` listens to `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIMEZONE_CHANGED` and
`TIME_SET`. On each it recomputes and re-arms the next alarm and bedtime reminders from wall-clock settings. After a boot
or update during a session, the session is closed at its last persisted time and a "tracking was interrupted"
notification is posted; an update during a session also sets a session flag.

### Alarm screen over the lock screen
- When the alarm fires, a notification on the `alarm` channel (importance HIGH, `CATEGORY_ALARM`) carries a
  **full-screen intent** to `AlarmRingActivity`, plus Snooze / Stop actions.
- `AlarmRingActivity` calls `setShowWhenLocked(true)` and `setTurnScreenOn(true)` and is `showOnLockScreen`/
  `excludeFromRecents`. It asks `KeyguardManager.requestDismissKeyguard()` only when the user stops the alarm.
- The sound is played by the app on `USAGE_ALARM` with a fade-in ramp (`VolumeRamp`), not by the notification. The chosen
  sound is copied to device-protected storage, so it also works before the first unlock. If it can't be played, the
  phone's default alarm and then a generated tone take over. It doesn't use the notification's sound, so it keeps ringing if the full-screen intent is denied. On API 34+ `canUseFullScreenIntent()` is checked
  and the user is warned; the heads-up notification with actions is the fallback.

## Storage and backup
Room database and SharedPreferences in app-private storage; audio clips in `files/clips/`, shared through a `FileProvider`.
Auto-backup includes only the database and settings (`dataExtractionRules` / `fullBackupContent` exclude `clips/`).

## CI
`.github/workflows/android.yml` runs only by hand (`workflow_dispatch`) or when a release is published on GitHub, never on ordinary pushes or pull requests.
The `build` job sets up JDK 17 and `gradle/actions/setup-gradle` (which validates the wrapper jar), then runs `lintDebug`, `test` (all modules) and `assembleDebug`, and saves the debug APK in the draft release *Test build*. Each run replaces that draft, and only people with write access see it. Artifacts aren't used for this, because all repositories of the account share 500 MB for them.
The `release` job builds a signed release APK and a signed app bundle (`.aab`, for Google Play, only in the draft) when the four `LUNORA_KEY*` secrets exist. For a published release it attaches the signed APK to it, or the debug APK when there are no secrets. The run stops at once if the release's tag doesn't match `versionName`.
