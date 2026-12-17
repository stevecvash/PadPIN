# PadPIN

Unlock an Android gaming handheld with a controller button sequence that types your
**real Android PIN**. Android's own PIN check (Gatekeeper) stays in charge, so passkeys,
banking apps and other secure prompts keep working.

## How it works (v0.3)

1. **Map buttons to digits** in the app (D-pad, A/B/X/Y, L1/R1, L2/R2, L3/R3). Start submits,
   Select starts over. Buttons are matched by printed letter, so the Xbox/Retro layout setting
   doesn't matter.
2. **Test your sequence** in the app. It shows the PIN your sequence types; set that as your
   screen-lock PIN in Android Settings.
3. **Start the helper** (needs Shizuku). It runs in the background as the shell user, reads the
   controller directly, and only acts while the lock screen is showing.
4. **Unlock:** wake the device (power or lid), enter your sequence on the lock screen (don't swipe,
   don't press Start first), then press Start. The helper opens Android's PIN pad, clears it, types
   the digits and presses Enter. Optional: submit automatically after a set number of digits.
5. **Hidden controller (optional, on by default):** while the lock screen is showing, a small
   native tool (`native/padgrab.c`) takes exclusive access to the controller, so the lock screen
   doesn't react to your presses. It's released as soon as the device unlocks, and the kernel
   releases it automatically if the helper ever stops.
6. **Automatic start (optional):** after a restart, the helper comes back by itself once Shizuku is
   running, if you last tapped Start helper.

The PIN is never stored. In live mode the helper logs no buttons or digits. Android still
enforces its normal wrong-attempt lockout, and the touchscreen PIN pad always works.

Limits: the controller can't wake the screen (press power or open the lid first). After a restart,
Shizuku must be running before the helper can come back, and the first unlock after a restart is
always by touch.

Diagnostic tools from v0.1 are still in the app under **Diagnostics**.

## Build the APK without Android Studio

GitHub builds it for you.

1. Create a new repository on github.com (private is fine).
2. Upload the contents of this folder (**Add file → Upload files**, drag everything in,
   including the `.github` folder) and commit.
   If the `.github` folder doesn't upload, use **Actions → set up a workflow yourself**,
   name it `build.yml`, and paste in `.github/workflows/build.yml`.
3. Open the **Actions** tab. The **Build APK** run starts automatically (or press
   **Run workflow**). It takes about 3–5 minutes.
4. Open the finished run and download **PadPIN-apk** under *Artifacts*. Unzip it to get
   `app-debug.apk`.
5. Copy the APK to the handheld and install it (allow installs from your file manager), or run
   `adb install app-debug.apk`.

Builds from v0.2 on are signed with the debug key in `keystore/`, so updates install over the
previous version. (Uninstall v0.1 once first, since it used a different key.) This key is public;
it's only for testing builds.

## Using it

1. Open Shizuku and make sure it's running, then open PadPIN and tap **Grant Shizuku access**.
2. Run **Step 1** in Xbox layout, then switch to Retro layout and run it again.
3. Run **Step 2** in both layouts, following the on-screen countdown.
4. Tap **Save log**. The file lands in `Download/padpin_log_….txt`.

## Safety

- PadPIN never changes your PIN or settings. You set the PIN yourself in Android Settings.
- The diagnostic script is plain text in `app/src/main/assets/rp_duo_diag.sh`. Read it before
  running it as root.
- Commands sent through Shizuku run with shell (ADB) privileges, or root if Shizuku itself was
  started by root.
