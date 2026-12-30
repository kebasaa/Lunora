# Answers for Google's forms

In the Play Console: **Monitor and improve → Policy and programs → App content**. Each form has its own **Start** button there. The answers below fit version 0.3.0 of the app. They are based on its code and on Google's help pages of 30 December 2026. **You sign for them, so read each one and check that you agree.** The wording in the Console can differ.

"Uncertain" means that Google's pages don't answer the question clearly.

## Privacy policy

```text
https://kebasaa.github.io/Lunora/privacy
```

It must be online before you enter it, with the contact address filled in. See step 2 of the [release guide](release-guide.md).

## App access

All parts of the app can be used without special access. There is no account and no login.

## Ads

No, the app contains no ads.

If the Console asks about the advertising ID: no, the app doesn't use one.

## Age rating

**Start questionnaire** → your contact address → category for tools and other apps (not game, not social network).

| Question about | Answer |
|---|---|
| Violence, fear, sexuality, bad language, drugs, gambling | No |
| Users can talk to each other or share content inside the app | No |
| Shows the user's location to other users | No |
| Buying digital goods | No |
| Web browser or search engine | No |

Clips and exports go through Android's own share menu. That isn't a function for users to talk to each other inside the app.

## Target audience

Only **18 and over**. Lunora isn't made for children, and it records sound in the bedroom. Could it appeal to children without meaning to? No.

## News, government, financial features

Not a news app, not a government app, no financial features.

## Health apps

Every app has to fill this in. Choose **Health and fitness → Sleep management**. Nothing under "Medical", no research on people.

If a text is asked for:

```text
Lunora is an alarm clock that estimates sleep phases from sound or movement, so that it can ring in light sleep and show the user how the night went. All analysis happens on the phone. Lunora is not a medical device and does not diagnose, treat, cure or prevent any medical condition. This is stated in the app, in the privacy policy and in the store description.
```

Lunora doesn't use Health Connect.

## Data safety

For Google, "collected" means that data leaves the phone. What stays on the phone isn't collected. In Lunora only one thing leaves it: the approximate location for the weather, and only if the user turns weather on.

**Data collection and security**

| Question | Answer |
|---|---|
| Does the app collect or share any of the required types of user data? | Yes |
| Is all of this data encrypted in transit? | Yes (https) |
| Ways to create an account | The app has no accounts |
| Can users ask for their data to be deleted? | No. You receive no data, so there is nothing you could delete. |

**Data types:** tick only **Location → Approximate location**.

**Usage and handling of approximate location**

| Question | Answer |
|---|---|
| Collected, shared or both? | Both |
| Processed ephemerally? | No |
| Required, or can users choose? | Users can choose |
| Why collected? | App functionality |
| Why shared? | App functionality |

Why these answers:
- **Shared:** the location goes to Open-Meteo, another company. Google has exceptions, for example if the user was clearly told and agreed. Saying "shared" is the careful answer.
- **Not ephemeral:** Open-Meteo says that its server logs can contain locations and are deleted after 90 days.
- **Approximate:** Lunora only asks Android for the approximate location and rounds it to two decimal places, about 1 km. Google draws the line at an area of 3 km². *Uncertain:* the rounding alone is finer than that, but Android's approximate location is not.

**Not ticked, and why:**

| Data | Reason |
|---|---|
| Voice or sound recordings | Stay on the phone. Sharing a clip is the user's own action. |
| Health info (sleep) | Stays on the phone |
| Precise location | Lunora doesn't ask for it |
| Crash logs, diagnostics, device IDs | Lunora sends none |

*Uncertain:* Android may back up nights and settings to the user's own Google account. Google's page doesn't mention this. You never receive this data, so it isn't ticked here, but the privacy policy explains it.

## Exact alarms

The app declares `USE_EXACT_ALARM`. Core function: **alarm clock**.

```text
Lunora is an alarm clock. The user sets a wake-up time, and the alarm has to ring at exactly this time, also when the phone is idle. This is the main function of the app and the first screen that opens.
```

## Full-screen intent

The app declares `USE_FULL_SCREEN_INTENT`. Core function: **setting an alarm**.

```text
When the alarm rings, Lunora shows its alarm screen over the lock screen, so that the user can stop or snooze it. The permission is used for nothing else.
```

Android then allows it without a question to the user. This counts for apps from Google Play whose declaration was accepted.

## Foreground services

For each type: a description, what happens if the service is delayed or stopped, and the link to a video ([videos.md](videos.md)).

### Microphone

Use case: background audio access, or voice recording. If nothing fits: **Other**.

```text
The user starts a night with the button "Start" on the alarm screen. Until the user ends the night or the alarm is stopped, Lunora listens with the microphone, also when the screen is off. It notices movement, breathing, snoring and talking, estimates sleep phases and rings the alarm in light sleep. The sound is analysed on the phone and is not sent anywhere. Before the first use, a notice in the app explains this and asks for consent. A notification is shown the whole time, with a button to stop.
```

If delayed or interrupted:

```text
The night would have a gap. Lunora could not notice light sleep, so the smart alarm would ring only at the latest time. The user expects tracking to begin at once and to last all night.
```

### Health

Use case: *uncertain.* Google's example is syncing data from fitness devices, which isn't what Lunora does. If **Other** is offered, choose it and use this text.

```text
Instead of the microphone, the user can choose the motion sensor. The user starts a night with the button "Start". Lunora then reads the accelerometer until the night ends, estimates sleep phases from movement and rings the alarm in light sleep. The values stay on the phone. A notification is shown the whole time, with a button to stop.
```

If delayed or interrupted:

```text
Movement would be missed, the night would have a gap, and the smart alarm would ring only at the latest time. The user expects tracking to begin at once and to last all night.
```

### Media playback

Use case: media playback.

```text
The user starts a sleep sound, for example rain, which goes on while the screen is off. It ends with a timer, once the user is asleep, or with the button in the notification.
```

If delayed or interrupted:

```text
The sound would not start or would break off while the user is falling asleep.
```

### System exempted

*Uncertain:* none of Google's pages about this form mentions the type. Android itself allows it to apps with the permission for exact alarms, and a ringing alarm is what it is used for here. If the Console asks:

```text
Used only while an alarm of the user rings or is snoozed, without sleep tracking or before the phone is unlocked for the first time after a restart. The app is an alarm clock and declares USE_EXACT_ALARM. The service starts at the time the user set and ends when the user stops the alarm.
```

If delayed or interrupted:

```text
The alarm would not ring, and the user would oversleep.
```

If Google rejects the type, ask for a change in the app. The alarm of a night without tracking needs another type then. Don't just delete it from the file, because the alarm may no longer ring.

## Question for Google Play support

In the Play Console, the question mark at the top → **Contact support**; without an account: <https://support.google.com/googleplay/android-developer/>. Keep the answer.

```text
Hello,

I am a single person and would like to publish an alarm clock with sleep tracking. It estimates sleep phases from the microphone or the motion sensor. All analysis happens on the phone. It is not a medical device, makes no medical claims and does not use Health Connect. In the Health apps declaration I would choose "Health and fitness: Sleep management".

Your help page on account types says that health apps, such as medical apps and human subjects research apps, need an organisation account. Does this also apply to an app that only offers sleep management, or can I publish it with a personal account?

Also, the app uses the foreground service type "systemExempted" for the ringing alarm, together with USE_EXACT_ALARM. Do I have to declare this type in the form for foreground services, and if so, how?

Thank you!
```
