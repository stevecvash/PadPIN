# PadPIN

Unlock an Android gaming handheld with a controller button sequence that types your
**real Android PIN**. Android checks the PIN itself, exactly as if you'd typed it on the
screen, so passkeys, banking apps and other secure prompts keep working.

Built and tested on the **Retroid Pocket Duo** (Android 16, firmware 1.0.0.157). Requires
[Shizuku](https://shizuku.rikka.app/). No root needed.

Current version: **0.5.1**

## Why not a lock screen app?

Apps like Latch draw their own lock screen on top of Android's. That's not a real screen
lock: Android doesn't count it, so passkeys and other features that need a device PIN don't
work with it alone. PadPIN takes the opposite approach. It keeps Android's own PIN lock and
just lets the controller type it.

## How it works

1. **Map buttons to digits.** D-pad, A/B/X/Y, L1/R1, L2/R2 and L3/R3 can each type a digit.
   Start submits and Select starts over. Buttons are matched by their printed letter, so the
   Retroid Xbox/Retro layout setting doesn't matter.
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
- **The log stays quiet.** Outside dry runs, the helper never logs which buttons you pressed or
  which digits it typed. Dry runs do log your presses, so clear the log afterwards.
- **The controller can't get stuck hidden.** If the helper stops or crashes, the system releases
  the controller automatically.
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
- **Tested on one device.** Built for the Retroid Pocket Duo. Other handhelds may report their
  controller or lock screen differently; the Diagnostics section helps check.

## Build the APK without Android Studio

GitHub builds it for you.

1. Create a repository on github.com (private is fine).
2. Upload the contents of this folder (**Add file → Upload files**), including the `.github`,
   `native`, `keystore` and `app/src/main/res` folders, and commit.
   If the `.github` folder doesn't upload, create `.github/workflows/build.yml` by hand
   (**Actions → set up a workflow yourself**) and paste in the file's contents.
3. Open the **Actions** tab. The **Build APK** run starts automatically (or press
   **Run workflow**). It takes about 3–5 minutes.
4. Open the finished run and download **PadPIN-apk** under *Artifacts*. Unzip it to get
   `app-debug.apk`.
5. Install it on the handheld: open the APK in a file manager, or run `adb install app-debug.apk`.

The workflow also compiles the small native tool (`native/padgrab.c`) that hides the controller.

Builds are signed with the test key in `keystore/`, so new versions install over old ones and
keep your settings. This key is public and only suitable for testing builds.

## First-time setup

1. Install and start [Shizuku](https://shizuku.rikka.app/).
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
its settings when it starts.

## Troubleshooting

You can read the helper's log from a PC while the device is locked:

```
adb shell cat /data/local/tmp/padpin/helper.log
```

| Symptom | Likely cause |
|---|---|
| Nothing happens on the lock screen | The helper isn't running (check the Helper status in the app). |
| The clock shows instead of the PIN pad | Check that **Go straight to the PIN pad** is on and that the log shows `woke up - opened the PIN pad`. Waking by anything other than power or the lid always shows the clock; press a digit to open the PIN pad. |
| Digits appear slowly | The log line `fast typing unavailable` means the helper fell back to the slower `input` command. |
| Log says `presses ignored: device is unlocked` | The lock screen wasn't detected. While locked, `adb shell "dumpsys window \| grep isKeyguardShowing"` should print `true`. |
| No vibration, or too weak | Check that vibration is on in the app, raise **Buzz length**, then restart the helper. |
| A setting change has no effect | The helper reads settings only when it starts. Tap **Stop helper**, then **Start helper**. |
| Controller dead after unlocking | It should be released within about 1.5 s. Tap Stop helper to release it at once. |

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/io/github/padpin/` | App (`MainActivity`, `Ui`), background helper (`Helper`, `KeyInjector`), launcher and auto-start |
| `native/padgrab.c` | Reads the controller and takes exclusive control of it while the device is locked |
| `app/src/main/assets/rp_duo_diag.sh` | Read-only diagnostic script |
| `app/src/main/res/` | App icon (vector, with a themed-icon layer) |
| `.github/workflows/build.yml` | GitHub Actions build |
