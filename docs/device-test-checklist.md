# Device test checklist

Manual checks for a real phone, ideally on Android 14 or newer and on one Android 10–13 phone. CI only checks the
build, lint, the JVM tests in `:core`, and the Robolectric tests in `:app` (manifest, notification channels,
device-protected storage, locked-boot re-arm).

Useful commands (USB debugging on):

```
adb shell dumpsys alarm | grep -A3 lunora           # scheduled alarms and alarm clocks
adb shell dumpsys activity services lunora          # foreground service and its type
adb shell cmd appops get io.github.kebasaa.lunora.debug   # RECORD_AUDIO, exact alarm, FSI state
adb logcat -s ActivityManager:* AudioRecord:*        # FGS start denials, silenced microphone
```

## 1. First run and permissions
- [ ] The setup screens show the microphone notice and then Android's question, ask for notifications (API 33+), offer the exact-alarm page (API 31–32) and, only if the microphone was allowed, Android's battery list. Each can be skipped.
- [ ] Microphone notice: **Agree** leads to Android's question. **Not now** doesn't, and nights are alarm only. Going back or tapping outside changes nothing. It also appears when **Track sleep phases** is switched on.
- [ ] Update from 0.2 with the microphone allowed: the notice appears once at the next Start, and not again after **Agree**. Older nights are all there.
- [ ] Battery: the button opens Android's list, and the instruction fits this phone.
- [ ] Deny the microphone: the alarm screen says nights are alarm only. Start doesn't ask again and sets a plain alarm. Turning on **Track sleep phases** asks again, and the switch stays off if it's refused.
- [ ] The app opens on the alarm screen, also after it was closed on another tab.
- [ ] Text is easy to read over the sky on every tab, in the system's light and dark theme.
- [ ] The time wheel, the figures on Profile and the floating tab bar fit without cut-off text, also with the largest system font.
- [ ] API 34+: revoke "full-screen notifications" in system settings. The start screen warns, and **Fix** opens the right page.
- [ ] API 31–32: revoke "Alarms & reminders". Starting a night with an alarm shows the explanation and does not start.

## 1a. Alarm sound
- [ ] The picker lists the phone's own alarms and ringtones. A tap plays a sound, another tap or leaving the page stops it.
- [ ] Set an alarm 2 min ahead and lock the phone. It starts silent, rises without a jump, is still soft after 30 s and is full after a minute. Note when you first hear it; about 10 to 15 s is intended.
- [ ] Set the phone's alarm volume to zero: the alarm screen warns, and the alarm can still be heard.
- [ ] Choose an own file, reboot, don't unlock: the alarm rings with that file.

## 1b. Alarm only
- [ ] Switch tracking off and press Start: no charging prompt, no microphone indicator, no Lunora notification. The alarm tab shows the set alarm. **Change** and **Cancel alarm** work, and so does cancelling from the tile.
- [ ] It rings at the exact time, snoozes and stops. No mood question, and no night in the journal.
- [ ] While it rings, `dumpsys activity services` shows the type **systemExempted** (API 34+; `types=00000400`).
- [ ] Reboot with the alarm set, without unlocking and with unlocking: it rings once.

## 1c. Usual wake-up times
- [ ] After updating, with no usual times set, the wheel shows the same time as before.
- [ ] Set Monday to Friday together, then one day differently, and switch one day off. In the evening the wheel shows tomorrow's time and "usual for" that day. After midnight it still does.
- [ ] Change the time for tonight, close Lunora and open it again: the changed time is there, and the usual times are unchanged. After that time has passed, the usual time is suggested again.
- [ ] Leave Lunora open in the background until the next day: the wheel shows the new day's time.
- [ ] With an alarm set, change the usual times: the alarm stays (`dumpsys alarm`).
- [ ] The widget and the tile show the same time as the wheel, and starting from them uses it.
- [ ] The page fits with the largest system font, and TalkBack reads the day at each switch.

## 1d. Charging
- [ ] With tracking on and unplugged, Start asks to plug in. Plugging in starts the night. **Alarm only** sets the plain alarm, **Track anyway** starts tracking.
- [ ] Unplug during the night: tracking goes on. Below 20 % (`adb shell dumpsys battery set level 15`, `dumpsys battery unplug`) the night is saved within 10 min, a notice appears, and the alarm stays set. Afterwards: `dumpsys battery reset`.

## 2. A normal night (microphone)
- [ ] Start with a smart alarm 30 min ahead and a 20 min window. The tracking notification shows and the night screen opens.
- [ ] `dumpsys activity services` shows TrackingService in the foreground with type **microphone**.
- [ ] The bars on the night screen move when you speak or tap the table, and the dB value changes, within a second or two of Start.
- [ ] A short swipe up springs back; a long one ends the night. A tap does nothing. The same on the alarm screen.
- [ ] The screen turns off by itself. Turned on again while locked, it shows the night, and swiping up ends it without unlocking.
- [ ] Turn the screen off for 25 min. Snoring or talking near the phone shows up in the night's sounds afterwards.
- [ ] The alarm rings inside the window on movement, or at the deadline at the latest. With the screen locked, the alarm screen opens over the lock screen and turns the screen on.
- [ ] Snooze from the alarm screen, from the notification button, and by picking the phone up. Each snoozes, and the alarm rings again on time.
- [ ] **Throughout the window and the snooze, the microphone keeps recording.** Check that the night's graph has no gap after the window starts. *(This was the main Android 14 risk; the fix is in `TrackingService.deliver`.)*
- [ ] Stop. The mood prompt shows if it's enabled. The night opens in the journal with a quality score, graph and clips.

## 2a. Quality of the analysis (0.2)
- [ ] After updating from 0.1, older nights are analysed again by themselves: new phases, far fewer movements, quality scores recalculated.
- [ ] Note roughly when you fell asleep, were awake and got up, and compare with the journal. A calm night has no awake time in between.
- [ ] If breathing was hardly heard, the graph says "Estimated from movement only".
- [ ] Clips: no loud hiss, voices sound natural, nothing starts or ends abruptly. No clip contains only background noise.
- [ ] Snoring appears only if there really was some. Real snoring for a few minutes near the phone is found.
- [ ] Two in bed, phone on your side: the journal may say that two people were heard. The other person getting up doesn't count as you being awake. Alone in bed, the line should not appear.
- [ ] **Correct times:** choose a part of the night, mark it as asleep, then another as awake. Times, phases and quality change. "Re-analyse" keeps it. **Undo last correction** takes back one at a time.
- [ ] Use a different charger and cable for one night, then export both nights. The `minute` events show the level and the battery current.

## 3. Motion-only night
- [ ] Switch to the motion sensor. Start, then put the phone face down on the mattress. The service type is **health** (API 34+; `types=00000100`).
- [ ] Lock the phone and wait for the alarm: it rings on time, snoozes and stops.
- [ ] Movement in bed triggers the smart alarm.

## 4. Process death and restore
- [ ] During a night: `adb shell am kill io.github.kebasaa.lunora.debug` (or force-stop from recents; a swipe must **not** stop it).
- [ ] Within 10 min the watchdog restarts the service. A "tracking was interrupted" notification appears, and the alarm stays set (`dumpsys alarm`).
- [ ] Tap the notification. The app opens, the notification disappears, and the microphone records again (logcat shows no "silenced" lines; new sounds appear).
- [ ] The night shows the gap ("processKilled"/"sessionRestored" events in an export).

## 5. Reboot during a night
- [ ] Start a night with an alarm about 20 min ahead, then reboot and **don't unlock**.
- [ ] At the deadline the alarm rings on the lock screen, with Stop and Snooze buttons in the notification. Snooze works. Stop silences it. The service is LockedAlarmService with type **systemExempted** (API 34+).
- [ ] Unlock afterwards. If you pressed Stop, the night is saved and ended at that time. If you didn't, tracking resumes (type **health**, motion; tap the notification for the microphone) and the alarm takes over.
- [ ] Reboot, then unlock right away. The night resumes and the alarm still rings.

## 6. Time changes
- [ ] During an armed night, change the time zone. The alarm keeps its wall-clock time.
- [ ] Change the clock manually by +1 h. The alarm is recomputed.
- [ ] Install a new APK over the running app during a night. The night continues, with an "appUpdated" event.

## 7. Reminders, shortcuts, report
- [ ] A bedtime reminder fires at the set offset. Tapping it opens the start screen with the goal's alarm filled in.
- [ ] Long-press the launcher icon and use both shortcuts, once with the app closed and once with it open on another tab. Each starts a night (after the usual checks).
- [ ] The weekly report notification arrives on Monday 10:00 when it's enabled.

## 8. Privacy and medical notice
- [ ] Profile → Privacy matches what the app does, and `docs/privacy.md`. Profile → About shows the medical notice.
- [ ] Android's app info lists only microphone, notifications and approximate location as permissions to allow. Health Connect no longer lists Lunora as an app with access.

## 9. Sleep aid and audio focus
- [ ] Start a sound with a 15 min timer. It fades out. Clips aren't recorded while it plays.
- [ ] Another app's call or recording during the night: the session continues on motion, and the microphone warning appears after 5 min.

## 10. Battery and storage
- [ ] Battery below 20 % and unplugged at start: the warning shows. Plugging in dismisses it.
- [ ] Not exempt from battery optimisation: the start screen shows the warning, and **Fix** shows the instruction and opens Android's list.
- [ ] Less than 500 MB free with sound detection on: the warning shows at start.

## 11. Export and import
- [ ] Export the full zip with audio, erase all, then import it. Nights, notes, clips and corrections come back.
- [ ] Import an export made with 0.2 with steps from Health Connect: the nights come in and show their steps.
- [ ] Export CSV and open it in a spreadsheet.

## 12. Support page
- [ ] Profile → Support this app: all three links open the right page in the browser.
