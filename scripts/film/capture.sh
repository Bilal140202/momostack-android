#!/usr/bin/env bash
# scripts/film/capture.sh  (v3)
#
# Records the MomoStack launch film from a booted emulator. Every clip is
# `adb shell screenrecord` off the live device while the app is driven with real
# input events (input tap / swipe / text). Nothing is stitched or faked.
#
# v3: smaller display (the AVD profile, not a wm override) to lift the capture
# frame rate, portrait only because the film now frames the footage on a canvas
# rather than going full bleed, and a dedicated frame-rate probe that is a
# continuous scroll so every captured frame differs from the last.

set -uo pipefail

PKG="com.momostack.app.debug"
MAIN="$PKG/com.momostack.app.ui.MainActivity"
SHARE="$PKG/com.momostack.app.ui.ShareCaptureActivity"

WORK=/tmp/filmwork
CLIPS="$WORK/clips"
SHOTS="$WORK/shots"
mkdir -p "$CLIPS" "$SHOTS" "$WORK/logs"
DEV=/sdcard/film
adb shell mkdir -p "$DEV" >/dev/null 2>&1

SIZE="$(adb shell wm size | sed 's/.*: //' | tr -d '\r')"
W="${SIZE%x*}"; H="${SIZE#*x}"
CX=$((W / 2)); HIGH=$((H * 3 / 4)); LOW=$((H / 3))

OCR_WORD="crema"
OCR_PAGE="https://en.wikipedia.org/wiki/Espresso"
OCR_PNG="Screenshot_20261213-092014.png"

log() { echo "[film] $(date -u +%H:%M:%S) $*"; }
shot() { adb exec-out screencap -p > "$SHOTS/$1.png" 2>/dev/null || true; }
uidump() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$SHOTS/$1.xml" >/dev/null 2>&1 || true
}

find_xy() {
  local want="$1"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  [ -s /tmp/ui.xml ] || return 1
  python3 - "$want" <<'PY'
import html, re, sys
want = sys.argv[1].lower()
try:
    doc = open('/tmp/ui.xml', encoding='utf-8', errors='ignore').read()
except OSError:
    sys.exit(1)
for tag in re.finditer(r'<node[^>]*>', doc):
    t = tag.group(0)
    vals = []
    for attr in ('text', 'content-desc'):
        m = re.search(attr + r'="([^"]*)"', t)
        vals.append(html.unescape(m.group(1)) if m else '')
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', t)
    if not b:
        continue
    if any(v and want in v.lower() for v in vals):
        x1, y1, x2, y2 = map(int, b.groups())
        if x2 - x1 < 4 or y2 - y1 < 4:
            continue
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
}

type_slow() {
  # one character per adb call: real typing rhythm, and the screen actually
  # changes between frames so the encoder has something to record.
  local i=0 ch
  while [ $i -lt ${#1} ]; do
    ch=$(printf '%s' "$1" | cut -c$((i+1)))
    adb shell input text "$ch" >/dev/null 2>&1
    sleep 0.18
    i=$((i + 1))
  done
}

hide_keyboard() {
  adb shell input keyevent 4 >/dev/null 2>&1
  sleep 1.5
}

tap_text() {
  local xy
  xy="$(find_xy "$1")"
  if [ -z "$xy" ]; then log "MISS tap '$1'"; return 1; fi
  # shellcheck disable=SC2086
  adb shell input tap $xy
  log "tap '$1' -> $xy"
}

tap_text_dy() {
  local want="$1" dy="$2" xy x y
  xy="$(find_xy "$want")"
  if [ -z "$xy" ]; then log "MISS tap '$want' (offset)"; return 1; fi
  x="${xy% *}"; y="${xy#* }"
  adb shell input tap "$x" $((y + dy))
  log "tap '$want'+${dy} -> $x $((y + dy))"
}

# a real long press: DOWN, hold on the device, UP - all in one device shell
long_press() {
  local x="$1" y="$2"
  adb shell "input motionevent DOWN $x $y; sleep 1.2; input motionevent UP $x $y" >/dev/null 2>&1
  log "long-press $x $y"
}

wait_text() {
  local i
  for i in $(seq 1 24); do
    if [ -n "$(find_xy "$1")" ]; then return 0; fi
    sleep 0.5
  done
  return 1
}

back() { adb shell input keyevent KEYCODE_BACK; sleep 1.2; }

rec_start() {
  log "REC start $1"
  ( adb shell screenrecord --bit-rate 24000000 --time-limit 175 "$DEV/$1.mp4" >/dev/null 2>&1 & echo $! > "$WORK/$1.pid" )
  sleep 1.6
}

rec_stop() {
  local pid size
  pid="$(cat "$WORK/$1.pid" 2>/dev/null || true)"
  adb shell pkill -INT screenrecord >/dev/null 2>&1 || true
  sleep 3
  [ -n "${pid:-}" ] && kill "$pid" 2>/dev/null || true
  adb pull "$DEV/$1.mp4" "$CLIPS/$1.mp4" >/dev/null 2>&1 || true
  adb shell rm -f "$DEV/$1.mp4" >/dev/null 2>&1 || true
  size="$(stat -c%s "$CLIPS/$1.mp4" 2>/dev/null || echo 0)"
  log "REC stop $1 (${size} bytes)"
}

seed_link() {
  adb shell am start -a android.intent.action.SEND -t text/plain \
    --es android.intent.extra.TEXT "$1" -n "$SHARE" >/dev/null 2>&1
}

open_home() { adb shell am start -W -n "$MAIN" >/dev/null 2>&1; sleep 3; }
browse() { adb shell am start -a android.intent.action.VIEW -d "$1" >/dev/null 2>&1; }

open_shots_folder() {
  adb shell am start -a android.intent.action.VIEW \
    -d "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots" \
    -t "vnd.android.document/directory" >/dev/null 2>&1
}

# ---------------------------------------------------------------- probe + fps
probe() {
  log "probe: ${W}x${H}"
  {
    echo "display: ${W}x${H}"
    echo "density: $(adb shell wm density | tr -d '\r')"
    echo "sdk: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    echo "chrome: $(adb shell pm list packages | grep -c chrome)"
    echo "ui mode: $(adb shell cmd uimode night | tr -d '\r')"
    echo "refresh: $(adb shell dumpsys display | grep -oE 'fps=[0-9.]+' | head -3 | tr '\n' ' ')"
  } > "$WORK/logs/probe.txt" 2>&1
  adb shell settings put global window_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global transition_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global animator_duration_scale 1 >/dev/null 2>&1
  adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
  adb shell wm dismiss-keyguard >/dev/null 2>&1
  adb shell cmd uimode night yes >/dev/null 2>&1
  sleep 3
  open_home
  shot "00-app-dark"
  uidump "00-app-dark"
}

# A continuous six-second scroll: every captured frame differs from the last,
# so frames / duration is the real capture rate, not an idle-screen average.
fps_probe() {
  local s="$1"
  log "fps probe ($s)"
  open_home
  sleep 2
  rec_start "00-fps-probe-$s"
  adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 6000 >/dev/null 2>&1
  sleep 1
  adb shell input swipe "$CX" "$LOW" "$CX" "$HIGH" 6000 >/dev/null 2>&1
  sleep 1
  rec_stop "00-fps-probe-$s"
}

# ---------------------------------------------------------------- beat 1: the mess
beat1_mess() {
  local s="$1"
  log "beat1 mess ($s)"
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  # A plain for-loop over a one-line list. The herestring version of this ran a
  # single iteration on the runner, so only one screenshot ever landed in the
  # folder and the "mess" was one file.
  local i=0
  for u in \
    "https://en.wikipedia.org/wiki/Espresso" \
    "https://news.ycombinator.com/" \
    "https://en.wikipedia.org/wiki/SQLite" \
    "https://kotlinlang.org/docs/coroutines-overview.html" \
    "https://developer.android.com/jetpack/compose" \
    "https://en.wikipedia.org/wiki/Coffee" \
    "https://en.wikipedia.org/wiki/Android_(operating_system)" \
    "https://kotlinlang.org/docs/flow.html" \
    "https://developer.android.com/guide/topics/media/mediasession" \
    "https://en.wikipedia.org/wiki/Espresso_machine" ; do
    i=$((i + 1))
    log "pile $i/10"
    browse "$u"
    sleep 2.4
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 0.8
    adb exec-out screencap -p > "/tmp/roll-$i.png" 2>/dev/null
    adb push "/tmp/roll-$i.png" "/sdcard/Pictures/Screenshots/Screenshot_20261213-1420$(printf %02d $i)-$(printf %02d $((100 + i))).png" >/dev/null 2>&1
  done
  log "pile: $(adb shell ls /sdcard/Pictures/Screenshots 2>/dev/null | wc -l) files in the folder"
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1
  sleep 1

  rec_start "01a-recents-$s"
  adb shell input keyevent KEYCODE_APP_SWITCH >/dev/null 2>&1
  sleep 2.5
  adb shell input swipe $((W * 3 / 4)) $((H / 2)) $((W / 4)) $((H / 2)) 220 >/dev/null 2>&1
  sleep 1
  adb shell input swipe $((W * 3 / 4)) $((H / 2)) $((W / 4)) $((H / 2)) 220 >/dev/null 2>&1
  sleep 1.2
  rec_stop "01a-recents-$s"
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1
  sleep 1

  # Open on the pile. The folder has to be open and drawn BEFORE the recording
  # starts, otherwise the first frames of the film are a folder icon, not the
  # thing the line is about.
  open_shots_folder
  sleep 5
  shot "01b-roll-$s"
  uidump "01b-roll-$s"
  if ! grep -qi "Screenshot_" "$SHOTS/01b-roll-$s.xml" 2>/dev/null; then
    log "PILE NOT DRAWN: the folder did not show the screenshots"
    sleep 4
    shot "01b-roll-$s"
    uidump "01b-roll-$s"
  fi
  rec_start "01c-roll-$s"
  sleep 1.2
  # One deliberate move, then still. No continuous scrolling anywhere.
  adb shell input swipe "$CX" $((H * 74 / 100)) $((H * 40 / 100)) 700 >/dev/null 2>&1
  sleep 3.2
  rec_stop "01c-roll-$s"
  shot "01c-roll-$s"
}

# ---------------------------------------------------------------- beat 2: one gesture
beat2_share() {
  local s="$1"
  log "beat2 share ($s)"
  browse "$OCR_PAGE"
  sleep 5
  tap_text "Maybe later" >/dev/null 2>&1
  sleep 1.5
  shot "02a-page-$s"
  rec_start "02a-share-$s"
  adb shell am start -a android.intent.action.SEND -t text/plain \
    --es android.intent.extra.TEXT "$OCR_PAGE" >/dev/null 2>&1
  sleep 2.5
  shot "02b-chooser-$s"
  uidump "02b-chooser-$s"
  tap_text "MomoStack"
  sleep 4.5
  rec_stop "02a-share-$s"
  shot "02c-after-$s"
}

# ---------------------------------------------------------------- beat 3: the vault filling
beat3_fill() {
  local s="$1"
  log "beat3 fill ($s)"
  open_home
  sleep 2
  rec_start "03a-fill-$s"
  local u
  for u in "https://github.com/Bilal140202/momostack-android" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ"; do
    seed_link "$u"
    sleep 7
  done
  sleep 3
  rec_stop "03a-fill-$s"
  shot "03b-after-$s"
  uidump "03b-after-$s"
}

# ---------------------------------------------------------------- helpers for the vault
vault_open() {
  open_home
  tap_text "Settings" >/dev/null 2>&1
  sleep 2.5
  if ! tap_text "Screenshot Vault"; then
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault" >/dev/null 2>&1
  fi
  sleep 3.5
}

vault_has_item() {
  # "Screenshot Vault" alone is not proof: the Settings list has a row with that
  # label. Require the vault screen's own search box and no empty-state text.
  grep -qi "No screenshots saved yet" "$SHOTS/$1.xml" 2>/dev/null && return 1
  grep -qi "Search text inside screenshots" "$SHOTS/$1.xml" 2>/dev/null && return 0
  return 1
}

# ---------------------------------------------------------------- beat 4: the vault and its text
# The screenshot is imported before this runs, by the instrumented test that
# proves the import works (same ACTION_SEND entry point, same OCR path). So the
# beat records the result a user sees: the item in the vault, and the text that
# came out of the image.
beat4_ocr() {
  local s="$1"
  log "beat4 vault+text ($s)"
  vault_open
  shot "04a-vault-$s"
  uidump "04a-vault-$s"
  # the vault screen can take a moment to draw; check three times before calling it
  local tries=0
  while [ $tries -lt 3 ] && ! vault_has_item "04a-vault-$s"; do
    tries=$((tries + 1)); sleep 2
    shot "04a-vault-$s"; uidump "04a-vault-$s"
  done
  if ! vault_has_item "04a-vault-$s"; then
    log "OCR BEAT FAILED: vault is empty, the seeding test did not land"
    back
    back
    return 1
  fi
  log "OCR BEAT OK: vault has the imported screenshot"
  rec_start "04a-vault-$s"
  sleep 2.2
  # open the item so the extracted text is on screen. The first card sits at
  # y=512..749 on a 1280-tall screen; 37% of the height landed in the search bar.
  if ! tap_text "Shared from another app"; then
    adb shell input tap "$CX" $((H * 49 / 100)) >/dev/null 2>&1
  fi
  sleep 5
  rec_stop "04a-vault-$s"
  shot "04b-ocr-text-$s"
  uidump "04b-ocr-text-$s"
  back
  back
}

# ---------------------------------------------------------------- beat 5: search
beat5_search() {
  local s="$1"
  log "beat5 search ($s)"
  open_home
  tap_text "Settings"
  sleep 2.5
  if ! tap_text "Screenshot Vault"; then
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3
  rec_start "05a-search-$s"
  if ! tap_text "Search text inside screenshots"; then
    adb shell input tap "$CX" $((H * 29 / 100)) >/dev/null 2>&1
  fi
  sleep 1.5
  type_slow "$OCR_WORD"
  sleep 1.5
  # the keyboard covers the results; the keyboard sliding away is the reveal
  hide_keyboard
  sleep 2
  shot "05b-results-$s"
  uidump "05b-results-$s"
  if grep -qi "No screenshots saved yet" "$SHOTS/05b-results-$s.xml"; then log "SEARCH FAILED: no results on screen"; fi
  adb shell input tap "$CX" $((H * 49 / 100)) >/dev/null 2>&1
  sleep 4
  rec_stop "05a-search-$s"
  shot "05c-hit-$s"
  uidump "05c-hit-$s"
  back
  back
}

# ---------------------------------------------------------------- beat 6: offline
beat6_offline() {
  local s="$1"
  log "beat6 offline ($s)"
  adb shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || true
  sleep 3
  adb shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 1
  rec_start "06a-offline-$s"
  open_home
  shot "06b-offline-home-$s"
  tap_text "Settings"
  sleep 2.5
  if ! tap_text "Screenshot Vault"; then
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3
  if ! tap_text "Search text inside screenshots"; then
    adb shell input tap "$CX" $((H * 29 / 100)) >/dev/null 2>&1
  fi
  sleep 1.5
  type_slow "$OCR_WORD"
  sleep 1.5
  hide_keyboard
  sleep 2
  shot "06c-offline-results-$s"
  uidump "06c-offline-results-$s"
  adb shell input tap "$CX" $((H * 49 / 100)) >/dev/null 2>&1
  sleep 4
  shot "06d-offline-hit-$s"
  rec_stop "06a-offline-$s"
  uidump "06d-offline-hit-$s"
  adb shell cmd connectivity airplane-mode disable >/dev/null 2>&1 || true
  back
  back
}

# ---------------------------------------------------------------- b-roll
broll() {
  local s="$1"
  log "broll ($s)"
  open_home
  sleep 2
  rec_start "07a-vault-scroll-$s"
  adb shell input swipe "$CX" "$LOW" "$CX" "$HIGH" 400 >/dev/null 2>&1
  sleep 1.2
  adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 500 >/dev/null 2>&1
  sleep 1.2
  adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 700 >/dev/null 2>&1
  sleep 2
  rec_stop "07a-vault-scroll-$s"
}

main() {
  adb wait-for-device
  sleep 3
  # Only install if the app is missing. A reinstall here would run after the
  # seeding test and is the step that has been wiping the vault we just filled.
  if adb shell pm list packages | grep -q "$PKG"; then
    log "app already installed; leaving its data alone"
  else
    adb install -r "$WORK/momostack-debug.apk" 2>&1 | tail -2
  fi
  probe

  for u in "https://github.com/hamza140202/link-vault" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
           "https://kotlinlang.org/docs/coroutines-overview.html"; do
    seed_link "$u"; sleep 4
  done
  sleep 15
  open_home
  shot "00b-vault-seeded"

  fps_probe "p"
  beat1_mess "p" || log "beat1 failed"
  beat2_share "p" || log "beat2 failed"
  beat3_fill "p" || log "beat3 failed"
  beat4_ocr "p" || log "beat4 failed"
  beat5_search "p" || log "beat5 failed"
  beat6_offline "p" || log "beat6 failed"

  adb logcat -d > "$WORK/logs/logcat.txt" 2>/dev/null || true
  log "done: $(ls -1 "$CLIPS" | wc -l) clips, $(ls -1 "$SHOTS" | wc -l) screenshots"
}

main
