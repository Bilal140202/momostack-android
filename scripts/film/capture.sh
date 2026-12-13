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
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 0.8
    adb exec-out screencap -p > "/tmp/roll-$i.png" 2>/dev/null
    adb push "/tmp/roll-$i.png" "/sdcard/Pictures/Screenshots/Screenshot_202612$(printf %02d $((9 + (i / 6))))-$(printf %02d $((10 + i % 6)))-$(printf %02d $((20 + i % 9)))-$((100 + i)).png" >/dev/null 2>&1
  done <<< "$urls"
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

  rec_start "01c-roll-$s"
  open_shots_folder
  sleep 3.5
  shot "01b-roll-$s"
  uidump "01b-roll-$s"
  # One deliberate move, then still. No continuous scrolling anywhere.
  adb shell input swipe "$CX" $((H * 70 / 100)) $((H * 45 / 100)) 700 >/dev/null 2>&1
  sleep 2.5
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

# ---------------------------------------------------------------- beat 4: OCR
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
  grep -qi "No screenshots saved yet" "$SHOTS/$1.xml" 2>/dev/null && return 1
  grep -qi "Screenshot Vault" "$SHOTS/$1.xml" 2>/dev/null && return 0
  return 1
}

beat4_ocr() {
  local s="$1"
  log "beat4 ocr ($s)"
  browse "$OCR_PAGE"
  sleep 6
  tap_text "Maybe later" >/dev/null 2>&1
  sleep 2
  adb exec-out screencap -p > /tmp/ocr-source.png 2>/dev/null
  adb shell mkdir -p /sdcard/Pictures/Screenshots >/dev/null 2>&1
  adb push /tmp/ocr-source.png "/sdcard/Pictures/Screenshots/$OCR_PNG" >/dev/null 2>&1

  # Put it in MediaStore too, so the system picker's Recent list actually has it.
  local mid
  mid="$(adb shell content insert --uri content://media/external/images/media \
        --bind _display_name:s:momo_ocr.png --bind mime_type:s:image/png \
        --bind relative_path:s:Pictures/ --bind is_pending:i:1 2>/dev/null | grep -oE '[0-9]+$')"
  if [ -n "$mid" ]; then
    adb shell content write --uri "content://media/external/images/media/$mid" < /tmp/ocr-source.png >/dev/null 2>&1
    adb shell content update --uri "content://media/external/images/media/$mid" --bind is_pending:i:0 >/dev/null 2>&1
    log "media row inserted: $mid"
  else
    log "media insert failed"
  fi

  vault_open
  shot "04a-vault-empty-$s"
  uidump "04a-vault-empty-$s"

  # ---- path A: Files -> long-press the screenshot -> Share -> MomoStack
  rec_start "04a-import-$s"
  open_shots_folder
  sleep 4
  shot "04b-folder-$s"
  uidump "04b-folder-$s"
  # the tile's label sits under the thumbnail, so press above it
  local tx ty
  tx="$(find_xy "Screenshot_2026")"
  if [ -n "$tx" ]; then
    long_press "${tx% *}" "$((${tx#* } - 140))"
  else
    long_press $((W / 4)) $((H * 29 / 100))
  fi
  sleep 2.5
  shot "04c-selected-$s"
  uidump "04c-selected-$s"
  if tap_text "Share"; then
    sleep 3
    shot "04d-chooser-$s"
    uidump "04d-chooser-$s"
    tap_text "MomoStack"
    sleep 8
  else
    log "path A: no Share action after long-press"
  fi
  rec_stop "04a-import-$s"

  vault_open
  shot "04e-after-A-$s"
  uidump "04e-after-A-$s"
  if vault_has_item "04e-after-A-$s"; then
    log "OCR IMPORT OK via Files share"
  else
    log "path A did not import; trying the app picker"
    rec_start "04f-import-b-$s"
    if ! tap_text "Choose"; then
      adb shell input tap $((W * 5 / 6)) $((H * 17 / 100)) >/dev/null 2>&1
    fi
    sleep 4
    shot "04f-recent-$s"
    uidump "04f-recent-$s"
    if tap_text "momo_ocr"; then
      sleep 8
      rec_stop "04f-import-b-$s"
      vault_open
      shot "04j-after-B-$s"
      uidump "04j-after-B-$s"
      if vault_has_item "04j-after-B-$s"; then
        log "OCR IMPORT OK via the app picker (Recent)"
      else
        log "OCR IMPORT FAILED after picking from Recent"
      fi
      back
      back
      return
    fi
    if ! tap_text "Show roots"; then
      adb shell input tap $((W / 12)) $((H * 8 / 100)) >/dev/null 2>&1
    fi
    sleep 1.8
    tap_text "Android SDK built" >/dev/null 2>&1 || tap_text "Internal storage" >/dev/null 2>&1
    sleep 2.5
    shot "04g-root-$s"
    uidump "04g-root-$s"
    if ! tap_text_dy "Pictures" -90; then
      adb shell input swipe "$CX" $((H * 7 / 10)) "$CX" $((H * 45 / 100)) 300 >/dev/null 2>&1
      sleep 1
      tap_text_dy "Pictures" -90 >/dev/null 2>&1
    fi
    sleep 2.5
    shot "04h-pictures-$s"
    uidump "04h-pictures-$s"
    if ! tap_text_dy "Screenshots" -90; then
      adb shell input swipe "$CX" $((H * 7 / 10)) "$CX" $((H * 45 / 100)) 300 >/dev/null 2>&1
      sleep 1
      tap_text_dy "Screenshots" -90 >/dev/null 2>&1
    fi
    sleep 2.5
    shot "04i-folder-$s"
    uidump "04i-folder-$s"
    if ! tap_text "Screenshot_2026"; then
      adb shell input tap $((W / 2)) $((H * 25 / 100)) >/dev/null 2>&1
    fi
    sleep 8
    rec_stop "04f-import-b-$s"
    vault_open
    shot "04j-after-B-$s"
    uidump "04j-after-B-$s"
    if vault_has_item "04j-after-B-$s"; then
      log "OCR IMPORT OK via the app picker"
    else
      log "OCR IMPORT FAILED on both paths"
    fi
  fi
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
  adb shell input text "$OCR_WORD"
  sleep 4
  shot "05b-results-$s"
  uidump "05b-results-$s"
  if ! tap_text "$OCR_WORD"; then
    adb shell input tap "$CX" $((H * 32 / 100)) >/dev/null 2>&1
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
    adb shell input swipe "$CX" "$HIGH" "$CX" "$LOW" 300 >/dev/null 2>&1
    sleep 1
    tap_text "Screenshot Vault"
  fi
  sleep 3
  if ! tap_text "Search text inside screenshots"; then
    adb shell input tap "$CX" $((H * 29 / 100)) >/dev/null 2>&1
  fi
  sleep 1.5
  adb shell input text "$OCR_WORD"
  sleep 4
  shot "06c-offline-results-$s"
  uidump "06c-offline-results-$s"
  if ! tap_text "$OCR_WORD"; then
    adb shell input tap "$CX" $((H * 32 / 100)) >/dev/null 2>&1
  fi
  sleep 5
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
  adb install -r "$WORK/momostack-debug.apk" 2>&1 | tail -2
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
