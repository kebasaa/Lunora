# From the account to the release

Google moves its buttons now and then. If something isn't where it says here, use the search at the top of the Play Console.

## 1. Before you begin

- [ ] Google Play support has answered whether a personal account is enough ([text](forms.md#question-for-google-play-support))
- [ ] You can read and answer mail to `kebasaa.dev@gmail.com`
- [ ] Lunora was checked on a real phone ([checklist](../device-test-checklist.md)), above all the alarm
- [ ] The key exists and the `.aab` file was built ([guide](upload-key.md))

## 2. Put the privacy policy online

1. `docs/privacy.md` has to be in the branch `main`.
2. On GitHub: **Settings → Pages**. Under **Build and deployment** choose **Deploy from a branch**, then branch **main**, folder **/docs**, and **Save**.
3. Wait a few minutes and open <https://kebasaa.github.io/Lunora/privacy>. The page must open, and at the end it must show `kebasaa.dev@gmail.com`.

## 3. Create the app

1. <https://play.google.com/console> → **Create app**.
2. Name `Lunora: Smart Alarm & Sleep`, language English, **App**, **Free**. If asked, the package name is `io.github.kebasaa.lunora`. A free app can't be changed to a paid one later.
3. Read and accept the declarations → **Create app**.

## 4. Internal test: just you

This checks that the file is accepted and the version from Google Play works. No review is needed for it in most cases.

1. **Test and release → Testing → Internal testing**, tab **Testers** → **Create email list**. Give it a name, add your own Google address, **Save changes**, **Create**.
2. Tick the list, enter `kebasaa.dev@gmail.com` for feedback, **Save**.
3. **Create new release**. When asked about app signing, let Google create and keep the key. Nothing else to do there.
4. Drag in the `.aab` file. It is on the newest [release](https://github.com/kebasaa/Lunora/releases) on GitHub, under **Assets**.
5. Release notes:

```text
<en-US>
First test version. Smart alarm, sleep phases, snoring and sound clips, journal and trends. All analysis happens on your phone. Please set a second alarm when it matters.
</en-US>
```

6. **Next** → read errors and warnings. Errors must be solved, warnings often don't matter → **Save and publish**.
7. Tab **Testers** → **Copy link** → open it on your phone, accept, install.

If you have a version from GitHub on the phone, export your nights first and check the file. See the [README](../../README.md#installing).

- [ ] The alarm rings with the phone locked
- [ ] The alarm rings after a restart
- [ ] The alarm rings with tracking off
- [ ] A night with tracking by motion works
- [ ] A whole night with the microphone works

## 5. Fill in everything else

1. The store page: [listing.md](listing.md)
2. The videos: [videos.md](videos.md)
3. All forms under **App content**: [forms.md](forms.md)
4. The **Dashboard** shows what is still missing.

## 6. Closed test: at least 12 people for 14 days

New personal accounts must do this before they may release.

1. **Test and release → Testing → Closed testing → Manage track**.
2. Choose the countries of your testers.
3. Tab **Testers** → **Create email list** → paste the addresses, separated by commas → **Save changes**. Tick the list, add `kebasaa.dev@gmail.com` for feedback, **Save**.
4. **Create new release** → **Add from library** and take the file from the internal test, or upload a new one with a higher `versionCode` → release notes → **Next** → **Save**.
5. **Publishing overview** → send for review. This can take a few days.
6. After that, copy the link in the tab **Testers** and send the [invitation](testers.md#invitation).
7. The 14 days count from the moment when 12 people have joined. The Dashboard shows how many there are.
8. Ask your three questions every week, write the answers down, repair what is broken and upload new versions. New versions don't stop the count.

## 7. Ask for the release

**Dashboard → Apply for production**. Google asks three groups of questions. Write what really happened; these are only the topics:

| Google asks | Note this during the test |
|---|---|
| Was it easy to find testers? | How you found them |
| Did they use all parts? Like normal users? | Nights per week, what they used and what not |
| What did they say, and how did you collect it? | Weekly message, summary of the answers |
| Who is the app for, and what is its value? | Adults who want to wake up in light sleep and know their nights, without an account |
| How many installs in the first year? | Your honest guess |
| What did you change because of the test? | Your table from [testers.md](testers.md#keep-a-record) |
| How do you know that it is ready? | For example: the alarm rang on every night, no open serious problem |

The answer usually comes within 7 days.

## 8. Release

1. **Test and release → Production** → **Countries / regions**: choose them.
2. **Create new release** → take the last tested file → release notes → **Next** → **Save**.
3. **Publishing overview** → send for review.
4. Look at **Policy status** and your email in the days after. If Google rejects something, read which rule it names, and change that before you send it again.

## Later versions

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, publish a release on GitHub, and upload its `.aab` file to the closed test first.
2. If the app then handles data differently: change `docs/privacy.md`, `PrivacyScreen.kt` and the data safety form together.
3. A new permission or service type needs new answers in **App content**. A test in the app fails if a permission is added, as a reminder.
