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
| D10 | Direct boot | Not direct-boot aware: alarms are re-armed after the first unlock following a reboot (`BOOT_COMPLETED`), since settings live in credential-protected storage. |
| D11 | Launcher shortcuts | Dynamic shortcuts (`ShortcutManagerCompat`), so they follow the debug/release application id. |
| D12 | Bundled content | Alarm tones and sleep-aid noises are synthesised at run time by `core/sound/Synth.kt` (self-generated, GPL-3.0 with the code). No third-party audio is bundled. |
