#!/system/bin/sh
# PadPIN diagnostic for Retroid handhelds
# READ-ONLY: this script changes nothing on the device.
#
# Two ways to run it:
#   1. From the PadPIN app (via Shizuku): output appears in the app.
#   2. From Retroid Settings > "Run script as root": output is saved as text
#      files in /sdcard/Download/rp_diag/ (open them with PadPIN's
#      "Open a results file" button).
#
# Timeline after it starts:
#   0-20 s : press each control ONCE, in this order:
#            D-pad Up, Down, Left, Right, A, B, X, Y,
#            L1, R1, L2, R2, Start, Select, L3 (left stick click), R3
#   20-38 s: press the power button to lock the device and leave it locked
#   ~40 s  : done - unlock the device
#
# Run it once in Xbox layout and once in Retro layout.

MODE=file
[ "$1" = "--stdout" ] && MODE=stdout
TS=$(date +%Y%m%d_%H%M%S)

if [ "$MODE" = "file" ]; then
  OUT=/sdcard/Download/rp_diag
  mkdir -p "$OUT"
  exec 3>"$OUT/diag_$TS.txt" 4>"$OUT/getevent_$TS.txt" 5>"$OUT/locked_$TS.txt"
else
  exec 3>&1 4>&1 5>&1
fi

{
  echo "##### PADPIN DIAGNOSTIC $TS (mode: $MODE)"
  echo
  echo "== identity"
  id
  echo "selinux mode: $(getenforce 2>&1)"
  echo "selinux context: $(cat /proc/self/attr/current 2>&1)"
  echo

  echo "== build"
  echo "model:   $(getprop ro.product.model)"
  echo "android: $(getprop ro.build.version.release) (sdk $(getprop ro.build.version.sdk))"
  echo "build:   $(getprop ro.build.display.id)"
  echo

  echo "== properties that may hold the controller layout"
  getprop | grep -iE 'layout|xbox|retro|abxy|swap|controller|gamepad|joypad'
  echo

  echo "== settings that may hold the controller layout"
  for ns in system secure global; do
    settings list "$ns" 2>/dev/null \
      | grep -iE 'layout|xbox|retro|abxy|swap|controller|gamepad|joypad|handheld' \
      | sed "s/^/$ns: /"
  done
  echo

  echo "== raw input devices (getevent -pl)"
  getevent -pl 2>&1
  echo

  echo "== Android input devices and key layout files"
  dumpsys input 2>&1 | grep -iE 'Device [0-9]+:|Identifier|Descriptor|KeyLayoutFile|KeyCharacterMapFile|Sources|ControllerNumber'
  echo

  echo "== key layout files on disk (names only)"
  ls -l /odm/usr/keylayout /vendor/usr/keylayout /system/usr/keylayout /data/system/devices/keylayout 2>&1 \
    | grep -iE 'Vendor_|Generic|gpio|retroid|controller|gamepad|:$'
  echo

  echo "== lock state while UNLOCKED (baseline)"
  dumpsys window 2>&1 | grep -iE 'keyguard|isStatusBarKeyguard|mShowingLockscreen|showing' | head -40
  echo

  echo "== tools"
  ls -l /system/bin/input 2>&1
  echo "timeout: $(command -v timeout)"
  echo
} >&3 2>&1

# Phase 1: raw button capture (20 s)
echo "@@PHASE PRESS 20"
{
  echo "##### RAW BUTTON CAPTURE (getevent -lt, 20 s)"
  echo "Order pressed: Up Down Left Right A B X Y L1 R1 L2 R2 Start Select L3 R3"
  timeout 20 getevent -lt 2>&1
  echo
} >&4 2>&1

# Phase 2: wait for the user to lock the device, then record lock state
echo "@@PHASE LOCK 18"
sleep 18
{
  echo "##### LOCK STATE WHILE LOCKED"
  dumpsys window 2>&1 | grep -iE 'keyguard|isStatusBarKeyguard|mShowingLockscreen|showing' | head -40
  echo
  echo "== power state"
  dumpsys power 2>&1 | grep -iE 'mWakefulness|Display Power'
  echo
} >&5 2>&1

echo "@@PHASE DONE 0"
[ "$MODE" = "file" ] && echo "done" > "$OUT/DONE_$TS"
exit 0
