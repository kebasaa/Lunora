# Decisions

Where the spec is ambiguous, Lunora takes the [L] default from 12-open-questions.md or makes its own call, recorded here.

| # | Topic | Decision |
|---|---|---|
| D1 | SDK levels | minSdk 29, compile/target SDK 36. |
| D2 | Package id | `io.github.kebasaa.lunora` (the repository owner's GitHub namespace); debug builds add `.debug`. |
| D3 | Gradle wrapper | Wrapper jar from the official Gradle distribution; a minimal POSIX `gradlew` launcher. CI validates the jar checksum. |
| D4 | Backup | Auto-backup of the database and settings only, never audio (01 §8). |
| D5 | Sound classifier | v1 ships the DSP detector only (snore, talk, cough, movement, loud noise). The `ChunkClassifier` hook in `NightPipeline` is where an open model such as YAMNet (Apache-2.0) can plug in later; `LunoraApp.classifier` stays `null`. |
| D6 | Process death during a night | The tracking service restarts (START_STICKY) and resumes the same session from a recovery record, logging `processKilled` and `sessionRestored` events around the gap. |
| D7 | UI copy | Written fresh for Lunora, kept in Kotlin string literals for now; notification, channel and shortcut texts are in `strings.xml`. Translations would move them all to resources. |
| D8 | Auto-stop of ringing | Default 10 min, per 09; 20 and 30 min selectable. |
| D9 | Sleep-aid smart stop | Offered for both microphone and motion tracking. |
| D10 | Direct boot | Settings and the recovery record live in device-protected storage. On `LOCKED_BOOT_COMPLETED` the alarm of an interrupted night is re-armed for its deadline (or snooze end), and `LockedAlarmService` rings it on the lock screen with Stop/Snooze. Tracking needs the database, so it resumes only after unlock (`BOOT_COMPLETED`); a Stop on the lock screen ends the night at that time. |
| D11 | Launcher shortcuts | Dynamic shortcuts (`ShortcutManagerCompat`), so they follow the debug/release application id. |
| D12 | Bundled content | Alarm tones and sleep-aid noises are synthesised at run time by `core/sound/Synth.kt` (self-generated, GPL-3.0 with the code). No third-party audio is bundled. |
| D13 | Commands to the tracking service | Delivered in-process to the running service; `startForegroundService` only when it isn't running. A running service never repeats `startForeground` from the background, because on Android 14+ the microphone type would be refused. Notification buttons use a broadcast receiver. |
| D14 | Microphone after a background restart | The service restarts as special use, with motion only (02 §6.1). When any Lunora activity is visible, it sends "maintain" from the UI. The service then adds the microphone type, resumes audio, and stops the motion fallback in microphone mode. |
| D15 | Session start methods | Stored as `button`, `reminder`, `shortcutAlarm` and `shortcutNoAlarm` (the spec's "notification", "shortcut-alarm" and "shortcut-analysis"). |
| D16 | Weather | Opt-in. The rounded coarse position (2 decimals, about 1 km) is saved from the foreground when a night starts. After the night, one request goes to Open-Meteo (free, no key, open source; data CC BY 4.0). The phone's `Geocoder` supplies the city when it has one. No background or fine location, and no location FGS type. Weather and city feed the impact lists. |
