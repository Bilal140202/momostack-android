#!/usr/bin/env bash
# scripts/film/capture.sh
#
# Records the MomoStack launch film from a booted emulator. Every clip is
# `adb shell screenrecord` off the live device while the app is driven with real
# input events (input tap / swipe / text). No screenshots are stitched into a
# clip, and nothing here edits or fakes a frame of the app.
#
# Output: /tmp/filmwork/clips/*.mp4 (raw), /tmp/filmwork/shots/* (step screenshots
# and uiautomator dumps, used to check the run and to re-derive coordinates).

set -uo pipefail

PKG="com.momostack.app.debug"
MAIN="$PKG/com.momostack.app.ui.MainActivity"
SHARE="$PKG/com.momostack.app.ui.ShareCaptureActivity"
CHROME="com.android.chrome"

WORK=/tmp/filmwork
CLIPS="$WORK/clips"
SHOTS="$WORK/shots"
mkdir -p "$CLIPS" "$SHOTS" "$WORK/logs"
DEV=/sdcard/film
adb shell mkdir -p "$DEV" >/dev/null 2>&1

# The word that only exists inside the screenshot, never in a saved link's title.
OCR_WORD="crema"
OCR_PAGE="https://en.wikipedia.org/wiki/Espresso"
OCR_PNG="Screenshot_20261213-0920-14-821_com.android.chrome.png"

log() { echo "[film] $(date -u +%H:%M:%S) $*"; }

shot() { adb exec-out screencap -p > "$SHOTS/$1.png" 2>/dev/null || true; }

uidump() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$SHOTS/$1.xml" >/dev/null 2>&1 || true
}

# Print "x y" for the first node whose text or content-desc contains $1 (case-insensitive).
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
  local pid
  pid="$(cat "$WORK/$1.pid" 2>/dev/null || true)"
  adb shell pkill -INT screenrecord >/dev/null 2>&1 || true
  sleep 3
  [ -n "${pid:-}" ] && kill "$pid" 2>/dev/null || true
  adb pull "$DEV/$1.mp4" "$CLIPS/$1.mp4" >/dev/null 2>&1 || true
  adb shell rm -f "$DEV/$1.mp4" >/dev/null 2>&1 || true
  local size
  size="$(stat -c%s "$CLIPS/$1.mp4" 2>/dev/null || echo 0)"
  log "REC stop $1 (${size} bytes)"
}

seed_link() {
  # The app's own share entry point, headless and instant: this is what a real
  # share does after the user picks MomoStack in the chooser.
  adb shell am start -a android.intent.action.SEND -t text/plain \
    --es android.intent.extra.TEXT "$1" -n "$SHARE" >/dev/null 2>&1
}

open_home() {
  adb shell am start -W -n "$MAIN" >/dev/null 2>&1
  sleep 3
}

# ---------------------------------------------------------------- probe
probe() {
  log "probe"
  {
    echo "display: $(adb shell wm size | tr -d '\r')"
    echo "density: $(adb shell wm density | tr -d '\r')"
    echo "sdk: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    echo "chrome: $(adb shell pm list packages | grep -c chrome)"
    echo "browser pkgs:"; adb shell pm list packages | grep -iE 'chrome|browser|webview'
    echo "launcher: $(adb shell cmd package resolve-activity -c android.intent.category.HOME 2>/dev/null | grep -oE 'packageName=[^ ]+' | head -1)"
  } > "$WORK/logs/probe.txt" 2>&1
  adb shell settings put global window_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global transition_animation_scale 1 >/dev/null 2>&1
  adb shell settings put global animator_duration_scale 1 >/dev/null 2>&1
  adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
  adb shell wm dismiss-keyguard >/dev/null 2>&1
  sleep 1
  shot "00-probe-home-screen"
  adb shell input swipe 540 1600 540 400 200
  sleep 2
  shot "00-probe-app-drawer"
  uidump "00-probe-app-drawer"
  open_home
  shot "00-probe-app-first-run"
  uidump "00-probe-app-first-run"
}

# ---------------------------------------------------------------- beat 1: the mess
beat1_mess() {
  local s="$1"
  log "beat1 mess ($s)"
  adb shell am force-stop "$CHROME" >/dev/null 2>&1
  adb shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 1
  # A pile of tabs, opened the way a person opens them.
  local urls="https://en.wikipedia.org/wiki/Espresso
https://news.ycombinator.com/
https://github.com/Bilal140202/momostack-android
https://developer.android.com/jetpack/compose
https://en.wikipedia.org/wiki/SQLite
https://www.reddit.com/r/androiddev/
https://kotlinlang.org/docs/coroutines-overview.html
https://www.youtube.com/watch?v=dQw4w9WgXcQ
https://en.wikipedia.org/wiki/Coffee
https://stackoverflow.com/questions/23049215/room-database-migration"
  local i=0
  while IFS= read -r u; do
    i=$((i + 1))
    adb shell am start -a android.intent.action.VIEW -d "$u" >/dev/null 2>&1
    sleep 1.4
  done <<< "$urls"
  sleep 2
  shot "01a-tabs-opened-$s"
  rec_start "01a-tabs-$s"
  # The tab counter sits top-right in Chrome; fall back to the coordinate if the
  # accessibility tree does not name it.
  if ! tap_text "tab"; then adb shell input tap 995 145; fi
  sleep 2.5
  adb shell input swipe 540 1450 540 550 180
  sleep 0.8
  adb shell input swipe 540 1450 540 550 180
  sleep 1.2
  rec_stop "01a-tabs-$s"
  shot "01b-tab-switcher-$s"
  uidump "01b-tab-switcher-$s"

  # The camera roll: real screenshots of real pages, buried under generated names.
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  local n=0
  for u in "https://en.wikipedia.org/wiki/SQLite" "https://news.ycombinator.com/" \
           "https://kotlinlang.org/docs/coroutines-overview.html" "https://en.wikipedia.org/wiki/Coffee"; do
    adb shell am start -a android.intent.action.VIEW -d "$u" >/dev/null 2>&1
    sleep 2.2
    n=$((n + 1))
    adb exec-out screencap -p > "/tmp/roll-$n.png" 2>/dev/null
    adb push "/tmp/roll-$n.png" "/sdcard/Pictures/Screenshots/Screenshot_2026$((10 + n))-0$((n % 9 + 1))-1$((n % 9))-4$((n % 9)).png" >/dev/null 2>&1
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
      -d "file:///sdcard/Pictures/Screenshots/Screenshot_2026$((10 + n))-0$((n % 9 + 1))-1$((n % 9))-4$((n % 9)).png" >/dev/null 2>&1
  done
  rec_start "01c-roll-$s"
  adb shell am start -a android.intent.action.VIEW -d "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots" -t "vnd.android.document/directory" >/dev/null 2>&1
  sleep 3
  adb shell input swipe 540 1500 540 600 160
  sleep 0.7
  adb shell input swipe 540 1500 540 600 160
  sleep 0.7
  adb shell input swipe 540 1500 540 600 160
  sleep 1.2
  rec_stop "01c-roll-$s"
  shot "01d-roll-$s"
  uidump "01d-roll-$s"
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1
  sleep 1
}

# ---------------------------------------------------------------- beat 2: one gesture
beat2_share() {
  local s="$1"
  log "beat2 share ($s)"
  adb shell am force-stop "$CHROME" >/dev/null 2>&1
  sleep 1
  adb shell am start -a android.intent.action.VIEW -d "$OCR_PAGE" >/dev/null 2>&1
  sleep 5
  shot "02a-chrome-$s"
  rec_start "02a-share-$s"
  # A real share, out of Chrome's own menu.
  if ! tap_text "More options"; then adb shell input tap 1000 145; fi
  sleep 1.5
  if ! tap_text "Share"; then adb shell input tap 700 400; fi
  sleep 2.5
  if ! wait_text "MomoStack"; then
    log "chrome menu share did not surface the chooser; using the system chooser directly"
    adb shell am start -a android.intent.action.SEND -t text/plain \
      --es android.intent.extra.TEXT "$OCR_PAGE" >/dev/null 2>&1
    sleep 2.5
  fi
  shot "02b-chooser-$s"
  uidump "02b-chooser-$s"
  tap_text "MomoStack"
  sleep 4.5
  rec_stop "02a-share-$s"
  shot "02c-after-share-$s"
  uidump "02c-after-share-$s"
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
  for u in "https://github.com/hamza140202/link-vault" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ" \
           "https://kotlinlang.org/docs/coroutines-overview.html" \
           "https://developer.android.com/jetpack/compose" \
           "https://en.wikipedia.org/wiki/SQLite"; do
    seed_link "$u"
    sleep 2.6
  done
  sleep 2
  adb shell input swipe 540 1400 540 700 300
  sleep 2
  rec_stop "03a-fill-$s"
  shot "03b-after-$s"
  uidump "03b-after-$s"
}

# ---------------------------------------------------------------- beat 4: OCR
beat4_ocr() {
  local s="$1"
  log "beat4 ocr ($s)"
  # The screenshot is a real screenshot: Chrome showing a real page, captured off
  # the device, then handed to the app the way a person hands it over.
  adb shell am force-stop "$CHROME" >/dev/null 2>&1
  adb shell am start -a android.intent.action.VIEW -d "$OCR_PAGE" >/dev/null 2>&1
  sleep 6
  adb exec-out screencap -p > "/tmp/ocr-source.png" 2>/dev/null
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  adb push /tmp/ocr-source.png "/sdcard/Pictures/Screenshots/$OCR_PNG" >/dev/null 2>&1
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
    -d "file:///sdcard/Pictures/Screenshots/$OCR_PNG" >/dev/null 2>&1
  sleep 2
  rec_start "04a-image-share-$s"
  adb shell am start -a android.intent.action.SEND -t image/png --grant-read-uri-permission \
    --eu android.intent.extra.STREAM \
    "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots%2F$OCR_PNG" \
    >/dev/null 2>&1
  sleep 3
  shot "04b-image-chooser-$s"
  uidump "04b-image-chooser-$s"
  tap_text "MomoStack"
  sleep 5
  rec_stop "04a-image-share-$s"
  shot "04c-after-image-$s"
  uidump "04c-after-image-$s"

  # Settings -> Screenshot Vault, the way it is actually reached.
  open_home
  rec_start "04d-vault-$s"
  tap_text "Settings"
  sleep 2.5
  adb shell input swipe 540 1400 540 800 300
  sleep 1
  if ! tap_text "Screenshot Vault"; then
    adb shell input swipe 540 1400 540 600 300
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3.5
  shot "04e-vault-$s"
  uidump "04e-vault-$s"
  # Open the item so the extracted text is on screen.
  adb shell input tap 540 700
  sleep 3.5
  rec_stop "04d-vault-$s"
  shot "04f-ocr-text-$s"
  uidump "04f-ocr-text-$s"
}

# ---------------------------------------------------------------- beat 5: search
beat5_search() {
  local s="$1"
  log "beat5 search ($s)"
  open_home
  sleep 2
  rec_start "05a-search-$s"
  if ! tap_text "Search"; then adb shell input tap 540 330; fi
  sleep 1.5
  adb shell input text "$OCR_WORD"
  sleep 3
  shot "05b-results-$s"
  uidump "05b-results-$s"
  # Open the hit: it is the screenshot, found by a word that was only ever in the image.
  if ! tap_text "$OCR_WORD"; then adb shell input tap 540 620; fi
  sleep 4
  rec_stop "05a-search-$s"
  shot "05c-hit-$s"
  uidump "05c-hit-$s"
  back
}

# ---------------------------------------------------------------- beat 6: offline
beat6_offline() {
  local s="$1"
  log "beat6 offline ($s)"
  adb shell cmd connectivity airplane-mode enable >/dev/null 2>&1 || \
    adb shell settings put global airplane_mode_on 1 >/dev/null 2>&1
  sleep 3
  adb shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 1
  rec_start "06a-offline-$s"
  open_home
  shot "06b-offline-home-$s"
  if ! tap_text "Search"; then adb shell input tap 540 330; fi
  sleep 1.5
  adb shell input text "$OCR_WORD"
  sleep 3.5
  shot "06c-offline-results-$s"
  uidump "06c-offline-results-$s"
  if ! tap_text "$OCR_WORD"; then adb shell input tap 540 620; fi
  sleep 4.5
  shot "06d-offline-hit-$s"
  rec_stop "06a-offline-$s"
  uidump "06d-offline-hit-$s"
  adb shell cmd connectivity airplane-mode disable >/dev/null 2>&1 || true
  back
}

# ---------------------------------------------------------------- run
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

  # Seed the vault so the film never shows an empty app.
  for u in "https://github.com/hamza140202/link-vault" \
           "https://huggingface.co/google/gemma-2-2b" \
           "https://www.youtube.com/watch?v=dQw4w9WgXcQ"; do
    seed_link "$u"; sleep 2
  done

  rotate_portrait
  beat1_mess "p" || log "beat1 failed"
  beat2_share "p" || log "beat2 failed"
  beat3_fill "p" || log "beat3 failed"
  beat4_ocr "p" || log "beat4 failed"
  beat5_search "p" || log "beat5 failed"
  beat6_offline "p" || log "beat6 failed"

  # Second pass, same beats, for the 16:9 cut.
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
