# The key and the signed file

Google Play only accepts a file that is signed with your key. You create the key once, on your own computer. GitHub then uses it to build the file. Google calls it the **upload key**.

**Never send the key file or its password to anyone, and don't type them into a chat, also not to an AI.** They belong only on your computer, in your password manager and in the GitHub secrets below.

## 1. Get the tool

The key is made with `keytool`, which is part of Java. If you have Android Studio, you already have it. Otherwise:

1. Open <https://adoptium.net/temurin/releases/> and download **JDK 17**, Windows, x64, `.msi`.
2. Install it. The suggested settings are fine.
3. Close PowerShell and open it again. This should show a help text:

```powershell
keytool -help
```

## 2. Create the key

This puts the file `lunora-upload.jks` in your user folder. Don't put it in the Lunora folder.

```powershell
keytool -genkeypair -v -keystore "$HOME\lunora-upload.jks" -storetype PKCS12 -alias lunora -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Lunora"
```

It asks for a password, twice. Let your password manager make a long one from letters and digits, and save it there. You see nothing while typing or pasting; that is normal. `CN=Lunora` is the only name in the key, so your own name isn't in the app.

## 3. Keep a copy

Save the file `lunora-upload.jks` in a second place, for example as an attachment in your password manager. If you lose it, Google can replace it for Google Play, but phones with an APK from GitHub can then no longer update.

## 4. Give it to GitHub

GitHub can only store text, so the file is turned into text first. This copies it to the clipboard:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\lunora-upload.jks")) | Set-Clipboard
```

1. Open <https://github.com/kebasaa/Lunora>.
2. **Settings** → on the left **Secrets and variables** → **Actions** → green button **New repository secret**.
3. Create these four, one after the other. Names exactly as here, and **Add secret** after each:

| Name | Secret |
|---|---|
| `LUNORA_KEYSTORE_BASE64` | paste the clipboard (a very long text) |
| `LUNORA_KEYSTORE_PASSWORD` | the password from step 2 |
| `LUNORA_KEY_ALIAS` | `lunora` |
| `LUNORA_KEY_PASSWORD` | the same password again |

Then empty the clipboard. If you use the clipboard history (Windows key + V), delete the entry there too.

```powershell
Set-Clipboard -Value " "
```

GitHub never shows a secret again, not even to you. If something is wrong, enter it anew.

## 5. Build the file

The signed files are built when you publish a release:

1. On GitHub: **Releases** → **Draft a new release**. Enter a new tag with the version of the app, for example `v0.9.0`, target `main`, a title and a few notes.
2. For a beta version, tick **Set as a pre-release**. Then **Publish release**.
3. After about 15 minutes, the release has these files under **Assets**:
   - `Lunora-v0.9.0.aab`: for Google Play
   - `Lunora-v0.9.0.apk`: the signed app for installing by hand

If they don't appear, look under **Actions** and copy the last lines of the red step. If there is only a file ending in `-debug.apk`, one of the four secrets is missing or its name is wrong.

A build started by hand (**Actions** → **Android build** → **Run workflow**) only makes a test version, under **Artifacts** on the page of that run. It is a separate app next to the normal one.

## Each new version

Google Play accepts every version number only once. Before each new upload, raise `versionCode` in `app/build.gradle.kts` by 1, also if the last upload was only a test, and change `versionName` as you like.

## Two versions that don't mix

Google signs the app again with a key of its own. So the version from Google Play and the APK from GitHub can't update each other. Changing over means: export, check the file, uninstall, install, import. The steps are in the [README](../../README.md#installing).
