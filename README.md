# PadPIN

Unlock an Android gaming handheld with a controller button sequence that types your
**real Android PIN**. Android's own PIN check (Gatekeeper) stays in charge, so passkeys,
banking apps and other secure prompts keep working.

This is version 0.1, the **setup lab**. It only collects information:

- **Status:** device, Android version, Shizuku state, controllers found.
- **Step 1 – Button test:** shows what Android reports for every button, D-pad (hat) and trigger.
  Needs no special access.
- **Step 2 – Raw diagnostic (Shizuku):** reads the controller below Android's button mapping,
  lists key layout files and records how the lock screen reports itself. Read-only.
- **Step 2 (other way) – Retroid "Run script as root":** saves the same script to Downloads and
  opens the result files it writes.
- **Log:** save to Downloads or copy.

The button-to-digit setup and the unlock helper come next, once the diagnostic results are in.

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

Each build is signed with a fresh debug key, so to install a newer build you may need to
uninstall the old one first.

## Using it

1. Open Shizuku and make sure it's running, then open PadPIN and tap **Grant Shizuku access**.
2. Run **Step 1** in Xbox layout, then switch to Retro layout and run it again.
3. Run **Step 2** in both layouts, following the on-screen countdown.
4. Tap **Save log**. The file lands in `Download/padpin_log_….txt`.

## Safety

- Nothing in this version changes your lock screen, PIN, settings or system files.
- The diagnostic script is plain text in `app/src/main/assets/rp_duo_diag.sh`. Read it before
  running it as root.
- Commands sent through Shizuku run with shell (ADB) privileges, or root if Shizuku itself was
  started by root.
