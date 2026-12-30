# Store page

In the Play Console: **Grow users → Store presence → Store listings → Main store listing**. Language: English. Copy only what is inside the boxes.

## App name (at most 30 characters)

```text
Lunora: Smart Alarm & Sleep
```

## Short description (at most 80 characters)

```text
An alarm that wakes you in light sleep and shows your nights. No account.
```

## Full description (at most 4,000 characters)

```text
Lunora is a smart alarm. You choose a time and a window before it, for example 30 minutes. Lunora listens for signs of light sleep in this window and rings then, or at the set time at the latest.

It also shows how you slept, and it does all of this on your phone. There is no account, and nothing has to be uploaded.

ALARM
• Smart alarm with a window of 10 to 90 minutes, or a normal alarm at a fixed time
• Usual wake-up times for each day of the week
• Gentle start: the sound rises slowly
• Your phone's alarm sounds, your own files or two calm built-in tones
• Snooze with a button, by picking up the phone or by tapping it twice
• Keeps working after a restart, an update or a change of time zone
• Bedtime reminders on the days you choose

YOUR NIGHTS
• Estimated sleep phases: awake, light, REM and deep
• Time asleep, time to fall asleep, sleep quality and regularity
• Snoring, coughing and talking, with short clips that you can play, share or delete
• Breathing rate, noise and light in the bedroom
• Wrong times? Mark a part of the night as asleep or awake, and Lunora calculates it again
• Journal with notes and mood, trends and a weekly report
• See which habits go with better or worse nights

FALLING ASLEEP
• White, pink and brown noise, rain, ocean and fan, or your own sounds
• A timer, or stopping once you are asleep

PRIVACY
• Sound is analysed on your phone and isn't sent anywhere
• Only short clips are kept, never the whole night, and you can switch them off
• No ads and no tracking
• Weather is off at first. If you turn it on, your approximate location is sent to Open-Meteo once per night
• Export your nights at any time, and import them again
• Free software: the source code is public

HOW IT WORKS
Put the phone next to your bed, plugged in. During a night you start, Lunora uses the microphone, also with the screen off, to notice movement, breathing and snoring. It asks for your consent first. You can use the motion sensor instead, with the phone on the mattress. Without either, Lunora is a normal alarm.

PLEASE NOTE
Lunora is not a medical device and does not diagnose, treat, cure or prevent any medical condition. Sleep phases, snoring and breathing are estimates from sound and movement. They can be wrong, and they can't replace an examination in a sleep laboratory. If you sleep badly, stop breathing at night or are very tired during the day, please see a doctor.

Lunora needs Android 10 or newer and a phone with a microphone. Tracking with the motion sensor needs a phone with an accelerometer. No watch or other device is needed. Some phones stop apps at night to save power; Lunora shows you which setting to change.
```

## Pictures

| What | File | Google's rule |
|---|---|---|
| App icon | [icon-512.png](icon-512.png) | 512 × 512, PNG, at most 1 MB |
| Feature graphic | [feature-graphic.png](feature-graphic.png) | 1024 × 500, JPEG or PNG without transparency |
| Phone screenshots | [screenshots](screenshots), more to come, see below | 2 to 8, PNG or JPEG without transparency, at most 8 MB each, the long side at most 2.3 times the short one |

## Screenshots

Use the invented nights, never your own. **Importing mixes them with the nights already in the app**, so use a phone without your own nights. The debug APK (the file ending in `-debug.apk`) also works: it is a separate app next to the normal one, with its own data.

1. The journal and the trends go by date, so make the nights fresh. `2027-01-15` is the day of the screenshots:

```powershell
uv run --no-project --with tzdata python tools/make_demo_nights.py --last 2027-01-15
```

2. Send `docs/play-store/demo-nights.zip` to the phone (USB, or Google Drive).
3. In Lunora: **Profile → Your data → Import a Lunora archive** → choose the file. It says 30 nights.
4. Switch on "Do not disturb" and close other apps, so that no private notification is in the picture.
5. Press power and volume down together for each screenshot. Good ones, in this order:
   1. Alarm with the wake window
   2. Journal: a night with its phases
   3. Journal: further down, the numbers of this night
   4. Trends
   5. The night screen, right after Start
   6. Sleep sounds
   7. Profile → Privacy
6. Check that no real place, name or night is visible. The invented place is called "Demo Town".
7. Cut off the phone's own bars and drop hidden information. Give the files in the order for the store; the results are in `docs/play-store/screenshots/`:

```powershell
uv run --no-project --with pillow python tools/make_store_screenshots.py first.png second.png
```

8. Afterwards: **Profile → Your data → Erase all data**, only in the app with the invented nights.

The invented nights have no sound clips, so the part "Sounds" of a night is empty. Leave it out of the pictures.

If you add words to a screenshot, don't use "best", "number 1", "new" or prices, no frame of a phone and no Google logo.

## Other fields

- **Store settings → App category:** App, Health & Fitness
- **Store settings → Contact details:** email `kebasaa.dev@gmail.com`, which everyone can see on the store page; website `https://github.com/kebasaa/Lunora`. The phone number is optional.
- **Not in any of these texts:** donations, or that everything would be free for ever.
