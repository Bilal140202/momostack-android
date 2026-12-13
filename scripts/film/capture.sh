#!/usr/bin/env bash
# scripts/film/capture.sh  (v2)
#
# Records the MomoStack launch film from a booted emulator. Every clip is
# `adb shell screenrecord` off the live device while the app is driven with real
# input events (input tap / swipe / text). Nothing is stitched or faked.
#
# v2 changes, after run 1:
#   - dark theme (the app's own dark scheme), so the film matches the brand
#   - beat 1 drops "eleven tabs": the emulator image has no Chrome, only the
#     WebView tester. The beat is the real screenshot pile in Files instead.
#   - beat 4 imports the screenshot through the Files app's own Share, because a
#     hand-built content:// SEND intent did not reach the Screenshot Vault
#   - beat 5/6 search inside the Screenshot Vault, which is where OCR text lives
#   - no Chrome menu fumbling (there is no Chrome)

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

tap_text() {
  local xy
  xy="$(find_xy "$1")"
  if [ -z "$xy" ]; then log "MISS tap '$1'"; return 1; fi
  # shellcheck disable=SC2086
  adb shell input tap $xy
  log "tap '$1' -> $xy"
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

# ---------------------------------------------------------------- probe
probe() {
  log "probe"
  {
    echo "display: $(adb shell wm size | tr -d '\r')"
    echo "sdk: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    echo "chrome: $(adb shell pm list packages | grep -c chrome)"
    echo "ui mode: $(adb shell cmd uimode night | tr -d '\r')"
  } > "$WORK/logs/probe.txt" 2>&1
  adb shell settings put global window_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global transition_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global animator_duration_scale 1 >/dev/null 2>&1
  adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
  adb shell wm dismiss-keyguard >/dev/null 2>&1
  # The app's own dark scheme, so the film matches the product's dark identity.
  adb shell cmd uimode night yes >/dev/null 2>&1
  sleep 3
  open_home
  shot "00-app-dark"
  uidump "00-app-dark"
}

# ---------------------------------------------------------------- beat 1: the mess
beat1_mess() {
  local s="$1"
  log "beat1 mess ($s)"
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  # Real screenshots of real pages, taken off the device, then buried under
  # generated filenames exactly the way a phone names them.
  local urls="https://en.wikipedia.org/wiki/Espresso
https://news.ycombinator.com/
https://en.wikipedia.org/wiki/SQLite
https://kotlinlang.org/docs/coroutines-overview.html
https://developer.android.com/jetpack/compose
https://en.wikipedia.org/wiki/Coffee
https://en.wikipedia.org/wiki/Android_(operating_system)
https://kotlinlang.org/docs/flow.html
https://developer.android.com/guide/topics/media/mediasession
https://en.wikipedia.org/wiki/Espresso_machine"
  local i=0
  while IFS= read -r u; do
    i=$((i + 1))
    browse "$u"
    sleep 2.4
    adb shell input swipe 540 1300 540 900 300 >/dev/null 2>&1
    sleep 0.8
    adb exec-out screencap -p > "/tmp/roll-$i.png" 2>/dev/null
    adb push "/tmp/roll-$i.png" "/sdcard/Pictures/Screenshots/Screenshot_202612$(printf %02d $((9 + (i / 6))))-$(printf %02d $((10 + i % 6)))-$(printf %02d $((20 + i % 9)))-$((100 + i)).png" >/dev/null 2>&1
  done <<< "$urls"
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1
  sleep 1

  # Recents: the pile of open apps.
  rec_start "01a-recents-$s"
  adb shell input keyevent KEYCODE_APP_SWITCH >/dev/null 2>&1
  sleep 2.5
  adb shell input swipe 800 900 200 900 220 >/dev/null 2>&1
  sleep 1
  adb shell input swipe 800 900 200 900 220 >/dev/null 2>&1
  sleep 1.2
  rec_stop "01a-recents-$s"
  shot "01a-recents-$s"
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1
  sleep 1

  # The camera roll: a wall of screenshots with generated names.
  rec_start "01c-roll-$s"
  adb shell am start -a android.intent.action.VIEW \
    -d "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots" \
    -t "vnd.android.document/directory" >/dev/null 2>&1
  sleep 3.5
  shot "01b-roll-$s"
  uidump "01b-roll-$s"
  adb shell input swipe 540 1500 540 500 150 >/dev/null 2>&1
  sleep 0.9
  adb shell input swipe 540 1500 540 500 150 >/dev/null 2>&1
  sleep 0.9
  adb shell input swipe 540 1500 540 500 150 >/dev/null 2>&1
  sleep 1.5
  rec_stop "01c-roll-$s"
  shot "01c-roll-$s"
}

# ---------------------------------------------------------------- beat 2: one gesture
beat2_share() {
  local s="$1"
  log "beat2 share ($s)"
  browse "$OCR_PAGE"
  sleep 5
  # Drop Wikipedia's donation banner so the page behind the sheet is clean.
  tap_text "MAYBE LATER" >/dev/null 2>&1 || tap_text "Maybe later" >/dev/null 2>&1
  sleep 1.5
  shot "02a-page-$s"
  rec_start "02a-share-$s"
  # The system share sheet, over the page, the way a share actually looks.
  adb shell am start -a android.intent.action.SEND -t text/plain \
    --es android.intent.extra.TEXT "$OCR_PAGE" >/dev/null 2>&1
  sleep 2.5
  shot "02b-chooser-$s"
  uidump "02b-chooser-$s"
  tap_text "MomoStack"
  sleep 4.5
  rec_stop "02a-share-$s"
  shot "02c-after-$s"
  uidump "02c-after-$s"
}

# ---------------------------------------------------------------- beat 3: the vault filling
beat3_fill() {
  local s="$1"
  log "beat3 fill ($s)"
  open_home
  sleep 2
  shot "03a-before-$s"
  rec_start "03a-fill-$s"
  local u
  for u in "https://github.com/Bilal140202/momostack-android" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ"; do
    seed_link "$u"
    sleep 7
  done
  sleep 3
  adb shell input swipe 540 1400 540 700 300 >/dev/null 2>&1
  sleep 2
  adb shell input swipe 540 1400 540 800 300 >/dev/null 2>&1
  sleep 2
  rec_stop "03a-fill-$s"
  shot "03b-after-$s"
  uidump "03b-after-$s"
}

# ---------------------------------------------------------------- beat 4: OCR
beat4_ocr() {
  local s="$1"
  log "beat4 ocr ($s)"
  # The screenshot is a real screenshot: the browser showing a real page,
  # captured off the device, then handed over the way a person hands it over.
  browse "$OCR_PAGE"
  sleep 6
  tap_text "MAYBE LATER" >/dev/null 2>&1 || tap_text "Maybe later" >/dev/null 2>&1
  sleep 2
  adb exec-out screencap -p > /tmp/ocr-source.png 2>/dev/null
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  adb push /tmp/ocr-source.png "/sdcard/Pictures/Screenshots/$OCR_PNG" >/dev/null 2>&1

  rec_start "04a-import-$s"
  # Files -> the folder -> the screenshot -> Share -> MomoStack.
  adb shell am start -a android.intent.action.VIEW \
    -d "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots" \
    -t "vnd.android.document/directory" >/dev/null 2>&1
  sleep 4
  shot "04b-folder-$s"
  uidump "04b-folder-$s"
  # The newest screenshot sits first in the grid.
  adb shell input tap 270 560 >/dev/null 2>&1
  sleep 4
  shot "04c-preview-$s"
  uidump "04c-preview-$s"
  if ! tap_text "Share"; then
    adb shell input tap 900 140 >/dev/null 2>&1
  fi
  sleep 3
  shot "04d-chooser-$s"
  uidump "04d-chooser-$s"
  tap_text "MomoStack"
  sleep 8
  rec_stop "04a-import-$s"
  shot "04e-after-import-$s"

  # Settings -> Screenshot Vault, where the text now lives.
  open_home
  rec_start "04f-vault-$s"
  tap_text "Settings"
  sleep 2.5
  if ! tap_text "Screenshot Vault"; then
    adb shell input swipe 540 1400 540 700 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 4
  shot "04g-vault-$s"
  uidump "04g-vault-$s"
  adb shell input tap 540 700 >/dev/null 2>&1
  sleep 4
  rec_stop "04f-vault-$s"
  shot "04h-ocr-text-$s"
  uidump "04h-ocr-text-$s"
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
    adb shell input swipe 540 1400 540 700 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3
  rec_start "05a-search-$s"
  if ! tap_text "Search text inside screenshots"; then
    adb shell input tap 540 550 >/dev/null 2>&1
  fi
  sleep 1.5
  adb shell input text "$OCR_WORD"
  sleep 4
  shot "05b-results-$s"
  uidump "05b-results-$s"
  if ! tap_text "$OCR_WORD"; then
    adb shell input tap 540 620 >/dev/null 2>&1
  fi
  sleep 5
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
    adb shell input swipe 540 1400 540 700 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3
  if ! tap_text "Search text inside screenshots"; then
    adb shell input tap 540 550 >/dev/null 2>&1
  fi
  sleep 1.5
  adb shell input text "$OCR_WORD"
  sleep 4
  shot "06c-offline-results-$s"
  uidump "06c-offline-results-$s"
  if ! tap_text "$OCR_WORD"; then
    adb shell input tap 540 620 >/dev/null 2>&1
  fi
  sleep 5
  shot "06d-offline-hit-$s"
  rec_stop "06a-offline-$s"
  uidump "06d-offline-hit-$s"
  adb shell cmd connectivity airplane-mode disable >/dev/null 2>&1 || true
  back
  back
}

rotate_landscape() {
  adb shell settings put system accelerometer_rotation 0 >/dev/null 2>&1
  adb shell settings put system user_rotation 1 >/dev/null 2>&1
  sleep 3
}
rotate_portrait() {
  adb shell settings put system user_rotation 0 >/dev/null 2>&1
  sleep 3
}

main() {
  adb wait-for-device
  sleep 3
  adb install -r "$WORK/momostack-debug.apk" 2>&1 | tail -2
  probe

  # Seed first and let the vault settle, so the film never shows an empty app.
  for u in "https://github.com/hamza140202/link-vault" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
           "https://kotlinlang.org/docs/coroutines-overview.html"; do
    seed_link "$u"; sleep 4
  done
  sleep 15
  open_home
  shot "00b-vault-seeded"

  rotate_portrait
  beat1_mess "p" || log "beat1 failed"
  beat2_share "p" || log "beat2 failed"
  beat3_fill "p" || log "beat3 failed"
  beat4_ocr "p" || log "beat4 failed"
  beat5_search "p" || log "beat5 failed"
  beat6_offline "p" || log "beat6 failed"

  rotate_landscape
  beat2_share "l" || log "beat2 landscape failed"
  beat3_fill "l" || log "beat3 landscape failed"
  beat4_ocr "l" || log "beat4 landscape failed"
  beat5_search "l" || log "beat5 landscape failed"
  beat6_offline "l" || log "beat6 landscape failed"
  rotate_portrait

  adb logcat -d > "$WORK/logs/logcat.txt" 2>/dev/null || true
  log "done: $(ls -1 "$CLIPS" | wc -l) clips, $(ls -1 "$SHOTS" | wc -l) screenshots"
}

main
