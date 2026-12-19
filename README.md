# PadPIN

Unlock an Android handheld or phone with a controller button sequence that types your
**real Android PIN**. Android checks the PIN itself, exactly as if you'd typed it on the
screen, so passkeys, banking apps and other secure prompts keep working.

Works with built-in controls (gaming handhelds) and with USB or Bluetooth controllers. Built on
the **Retroid Pocket Duo** (Android 16); see [Device support](#device-support). Requires
[Shizuku](https://shizuku.rikka.app/). No root needed.

Current version: **0.7.1 (beta)**

**[Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.padpin%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fstevecvash%252FPadPIN%2522%252C%2522author%2522%253A%2522stevecvash%2522%252C%2522name%2522%253A%2522PadPIN%2522%257D)** · [Download the latest APK](../../releases/latest)

> **AI disclosure:** PadPIN's code, documentation and icon were written with Claude, an AI
> assistant made by Anthropic. See [AI disclosure](#ai-disclosure) for details.

## Install

1. Install and start [Shizuku](https://shizuku.rikka.app/).
2. Install PadPIN, either way:
   - **With [Obtainium](https://github.com/ImranR98/Obtainium)** (gets updates automatically):
     [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.padpin%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fstevecvash%252FPadPIN%2522%252C%2522author%2522%253A%2522stevecvash%2522%252C%2522name%2522%253A%2522PadPIN%2522%257D),
     or add `https://github.com/stevecvash/PadPIN` as an app source by hand.
   - **By hand:** download the latest `PadPIN-v….apk` from [Releases](../../releases) and open it
     on your device.
3. Follow [First-time setup](#first-time-setup) below.

Each release lists the SHA-256 fingerprint of its signing certificate, so you can check that an
APK really comes from this project.

## Why not a lock screen app?

Apps like Latch draw their own lock screen on top of Android's. That's not a real screen
lock: Android doesn't count it, so passkeys and other features that need a device PIN don't
work with it alone. PadPIN takes the opposite approach. It keeps Android's own PIN lock and
just lets the controller type it.

## How it works

1. **Map buttons to digits.** D-pad, A/B/X/Y, L1/R1, L2/R2 and L3/R3 can each type a digit.
   Start submits and Select starts over. Buttons use Android's own names for your controller
   (the sequence test shows them). On Retroid handhelds they match the printed letters in both
   the Xbox and Retro layout settings.
2. **Test your sequence** in the app. It shows the PIN your sequence types. Set exactly that as
   your screen-lock PIN in **Settings › Security › Screen lock** (6+ digits is best).
3. **Start the helper.** It runs in the background through Shizuku, reads the controller
   directly and only acts while the lock screen is showing.
4. **Unlock:** wake the device (power button or lid), press your sequence on the PIN pad, then
   press **Start**.
   - **Straight to the PIN pad (default):** waking with the power button or lid skips the clock
     and opens Android's PIN pad right away.
   - **Live typing (default):** each press types its digit straight away, so you see the dots
     fill in. Start presses Enter.
   - **Collect mode** (live typing off): digits are collected silently and typed all at once
     when you press Start.
   - **Select** clears what you've entered. A pause of more than 10 seconds starts over.
   - **Start** on its own opens the PIN pad so you can use the touchscreen.

## Features

| Feature | What it does | Default |
|---|---|---|
| **Straight to the PIN pad** | On wake (power button or lid), skips the clock and opens the PIN pad if the device is locked. | On |
| **Live typing** | Each press types its digit into Android's PIN pad immediately. Off = collect, then type everything on Start. | On |
| **Hide the controller from the lock screen** | While the lock screen is up, the helper takes exclusive control of the controller, so the lock screen doesn't react (no animations, B can't close the PIN pad). Released as soon as the device unlocks. | On |
| **Vibration feedback** | Short tap = digit counted, double tap = cleared, long buzz = submitted, nothing = that button has no digit. Buzz length slider: 30–120 ms. | On, 90 ms |
| **Auto-submit** | Submits as soon as you've pressed a set number of digits, so you don't need Start. Stores your PIN's length, and a mis-press counts as a wrong attempt. | Off |
| **Start automatically after a restart** | Brings the helper back by itself once Shizuku is running, if you last tapped Start helper. | Off |
| **Dry run** | The helper logs what it sees and types nothing. Use it to check your mapping. | — |
| **Diagnostics** | Button test, raw controller and lock-screen diagnostic, and a script for Retroid's "Run script as root". | Collapsed |

The helper keeps running when you close or swipe away the app.

## Security

- **Your PIN is never stored.** The app saves only which button types which digit. The helper
  types what you press, and Android decides whether it's right.
- **Android's protections stay on.** The normal wrong-attempt lockout still applies, and the
  touchscreen PIN pad always works.
- **Digits only go to Android's lock screen.** Right before typing, the helper checks that
  Android's own lock screen is the window in front and that no app is shown over it (an alarm,
  camera or call screen, for example). If anything else is in front, it types nothing. The
  controller is also left alone while an app covers the lock screen.
- **The helper's files are private.** Its folder and files are readable only by the helper itself
  (the shell user), not by other apps.
- **The log stays quiet.** Logs never contain digits. Outside dry runs they don't record which
  buttons you pressed either. Dry runs do record button names, so the helper's log file is wiped
  when you tap **Stop helper**. Clear the app's Activity panel afterwards too.
- **The controller can't get stuck hidden.** If the helper stops or crashes, the system releases
  the controller automatically.
- **Release builds are locked down.** Releases are signed with a private key that only the release
  workflow can use, and that workflow pins its third-party actions to exact versions.
- **It runs with ADB-level access.** The helper runs as the shell user (the same access ADB
  has), or as root if Shizuku was started as root. It lives in `/data/local/tmp/padpin`.
- **Your mapping reveals a little.** Anyone who sees which button types which digit and watches
  you enter your sequence learns your PIN. That's no different from watching you type it.

## Limits

- **The controller can't wake the screen.** Press power or open the lid first.
- **Shizuku has to run before the helper.** After a restart, the helper can only start once
  Shizuku is running. Whether Shizuku starts by itself depends on your Shizuku setup.
- **The first unlock after a restart is by touch.** Android always requires that.
- **Waking other ways shows the clock.** Straight-to-PIN-pad only triggers on the power button or
  lid. If something else wakes the screen, your first press opens the PIN pad instead.
- **Only the lock screen is covered.** PIN prompts inside apps (for example a passkey
  confirmation) still need the touchscreen.
- **Limited testing.** Fully tested on the Retroid Pocket Duo only. See
  [Device support](#device-support).

## Device support

PadPIN works with any controller Android recognizes as a gamepad: built-in handheld controls,
USB controllers and Bluetooth controllers. Several can be connected at once, and controllers
are picked up when they connect.

- **Button names** come from the same key layout files Android uses, so they match what the
  app's tests show for your controller.
- **Retroid handhelds** report A/B and X/Y swapped in the "Xbox" layout setting. PadPIN swaps
  them back, so the printed letters work in both layouts. Real Xbox controllers aren't affected.
- **Analog-only triggers** (such as Xbox controllers over Bluetooth) count as pressed past halfway.
- **Waking** is detected from any power button, wake gesture or lid sensor.
- **Multi-screen devices** (such as the Retroid Pocket Duo): the PIN is always typed on the main
  screen, where Android shows the lock screen, even if you last used the other screen.

| Device | Status |
|---|---|
| Retroid Pocket Duo (Android 16), built-in controls | Tested |
| Retroid Pocket 5, built-in controls | Tested |
| Other devices and controllers | Should work; please report results in an issue |

If it doesn't work on your device, start the helper, try an unlock, and include the helper log
(`adb shell cat /data/local/tmp/padpin/helper.log`) in an issue. Its `controller connected` and
`watching for wake-ups` lines show what PadPIN found. The log never contains your digits.

## Build it yourself (no Android Studio needed)

GitHub builds it for you.

1. Fork this repository, or upload its contents to a new repository, including the `.github`,
   `native` and `app/src/main/res` folders.
2. Open the **Actions** tab. The **Build APK** workflow runs on every push (or press
   **Run workflow**). It takes about 3–5 minutes.
3. Download **PadPIN-debug-apk** under *Artifacts*, unzip it and install `app-debug.apk`.

The workflow also compiles the small native tool (`native/padgrab.c`) that hides the controller.

Test builds use a throwaway debug key that changes on every run, so they don't install over
each other or over official releases. Uninstall first when switching.

## First-time setup

1. Make sure [Shizuku](https://shizuku.rikka.app/) is running.
2. Open PadPIN and tap **Grant Shizuku access**.
3. Under **Button digits**, tap **Use suggested** or pick your own digits.
4. Run **Test your sequence** and note the PIN it shows.
5. Tap **Dry run**, press a few buttons, then **Refresh**. Each press should appear in the
   Activity log. Tap **Stop helper**.
6. Tap **Start helper**. Lock the device, then wake it with the power button or lid. The PIN pad
   should open by itself after about half a second. Unlock with your current PIN by touch.
7. Set the PIN from step 4 as your screen lock in Android Settings.
8. Lock, wake, enter your sequence and press **Start**. You should see the dots fill in and feel
   a tap for each digit.

After changing any setting, tap **Stop helper**, then **Start helper**. The helper only reads
its settings when it starts. After updating PadPIN, the helper restarts itself so it runs the new
version (the app shows **Helper outdated** if that wasn't possible).

## Troubleshooting

You can read the helper's log from a PC while the device is locked:

```
adb shell cat /data/local/tmp/padpin/helper.log
```

| Symptom | Likely cause |
|---|---|
| Nothing happens on the lock screen | The helper isn't running (check the Helper status in the app), or it didn't find your controller: the log should show `controller connected`. |
| Log says `typing blocked - Android's lock screen isn't in front` | Something other than the lock screen had focus, so nothing was typed. If this happens on a plain lock screen, please open an issue with the text in brackets after the message. |
| The clock shows instead of the PIN pad | Check that **Go straight to the PIN pad** is on and that the log shows `woke up - opened the PIN pad`. Waking by anything other than power or the lid always shows the clock; press a digit to open the PIN pad. |
| Digits appear slowly | The log line `fast typing unavailable` means the helper fell back to the slower `input` command. |
| Log says `presses ignored: device is unlocked` | The lock screen wasn't detected. While locked, `adb shell "dumpsys window \| grep isKeyguardShowing"` should print `true`. |
| No vibration, or too weak | Check that vibration is on in the app, raise **Buzz length**, then restart the helper. |
| A setting change has no effect | The helper reads settings only when it starts. Tap **Stop helper**, then **Start helper**. |
| Still behaves like an older version after updating | The helper runs its own copy of PadPIN. From v0.7.1 it restarts itself after an update (if Shizuku is running); otherwise the app shows **Helper outdated**. Tap **Stop helper**, then **Start helper**. |
| Controller dead after unlocking | It should be released within about 1.5 s. Tap Stop helper to release it at once. |

## Publishing a release (maintainers)

Releases are built and signed by the **Release** workflow when a version tag is pushed. The
signing key lives only in the repository's encrypted secrets, never in the code.

**One-time key setup** (Windows PowerShell; needs Java, e.g. `winget install Microsoft.OpenJDK.17`,
then reopen PowerShell). Run these in a private folder, not inside the repository:

```powershell
keytool -genkeypair -v -keystore padpin-release.jks -alias padpin -keyalg RSA -keysize 4096 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\padpin-release.jks")) | Set-Clipboard
```

- The first command creates the key. It asks you to choose a password (typed twice) and for a
  name and organization, which can be anything.
- The second command copies the key file to your clipboard as text. It doesn't ask for a
  password.

Then add four secrets under **Settings › Secrets and variables › Actions › New repository secret**:

| Secret | Value |
|---|---|
| `PADPIN_KEYSTORE_BASE64` | Paste the clipboard from the second command |
| `PADPIN_KEYSTORE_PASSWORD` | The password you chose in the first command |
| `PADPIN_KEY_ALIAS` | `padpin` |
| `PADPIN_KEY_PASSWORD` | The same password (if `keytool` asked for a separate key password, use that) |

Not sure which password you typed? Delete `padpin-release.jks`, run both commands again and
update all four secrets. That's fine until the first release is signed with the key.

Back up `padpin-release.jks` and its password somewhere safe and private. Without them, future
releases can't update existing installs. Never commit the key or put the password in an issue.

**Each release:**

1. Make sure everything for the release is merged into `main`.
2. Set `versionName` (and raise `versionCode`) in `app/build.gradle`, and commit to `main`.
3. Create a tag matching the version, e.g. `v0.6.0`, **on the latest `main`**: on GitHub,
   **Releases › Draft a new release › Choose a tag › type `v0.6.0` › Create new tag** (target:
   `main`), then publish. Or with git: `git tag v0.6.0 && git push origin v0.6.0`.
4. The workflow checks that the tag matches the version, builds a signed APK, and attaches it with
   a SHA-256 checksum. Tags with a suffix (e.g. `v0.8.0-rc1`) are marked as pre-releases, which
   Obtainium skips unless users turn on *Include prereleases*. Watch progress in the **Actions**
   tab; if a secret is missing, the run stops and names it.

If a tag was created on the wrong commit, delete the release and the tag (**Releases › the
release › Delete**, then **Tags › the tag › Delete**) and create it again.

## AI disclosure

This project was built in a conversation between the maintainer and **Claude**, an AI assistant
made by Anthropic.

- **Written by AI:** the Android app, the background helper, the native controller tool
  (`native/padgrab.c`), the diagnostic script, the GitHub workflows, this README and the app icon.
- **Done by the maintainer:** setting the goals and requirements, running every diagnostic and
  test on a real Retroid Pocket Duo, reporting results back, and deciding what was released.
- **Testing:** the code was checked for syntax before each build, but it was compiled only by
  GitHub Actions and tested on a single device. There are no automated tests.
- **Review:** the code has not been audited by an independent human security expert. Treat it
  like any beta software that handles your unlock PIN: read the code if you can, and report
  problems through GitHub Issues.

## License

[MIT](LICENSE). Uses the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (Apache 2.0).

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/io/github/padpin/` | App (`MainActivity`, `Ui`), background helper (`Helper`, `KeyInjector`), launcher and auto-start |
| `native/padgrab.c` | Reads the controller and takes exclusive control of it while the device is locked |
| `app/src/main/assets/rp_duo_diag.sh` | Read-only diagnostic script |
| `app/src/main/res/` | App icon (vector, with a themed-icon layer) |
| `.github/workflows/build.yml` | Test builds on every push |
| `.github/workflows/release.yml` | Signed release builds on version tags |
