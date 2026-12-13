#!/usr/bin/env bash
# render.sh — render one HTML/CSS overlay frame (or a range) with headless Chrome.
# usage: render.sh <out.png> <W> <H> <query-string>
set -euo pipefail
out=$1; w=$2; h=$3; qs=$4
google-chrome \
  --headless=new --disable-gpu --hide-scrollbars --no-sandbox \
  --force-device-scale-factor=1 \
  --window-size="${w},${h}" \
  --default-background-color=00000000 \
  --virtual-time-budget=1500 \
  --screenshot="$out" \
  "file:///tmp/film/overlay/overlay.html?w=${w}&h=${h}&${qs}" >/dev/null 2>&1
