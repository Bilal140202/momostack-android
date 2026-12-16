#!/usr/bin/env python3
"""Tap (or scroll to) on-screen text via uiautomator dump. CI screenshot helper.

Usage: ci_tap_text.py [--scroll N] [--no-tap] "Exact or partial text"
Exit 0 when found (and tapped unless --no-tap), 1 otherwise. Callers use || true.
"""
import html, re, subprocess, sys, time

def dump():
    subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/window_dump.xml"],
                   capture_output=True, timeout=30)
    out = subprocess.run(["adb", "exec-out", "cat", "/sdcard/window_dump.xml"],
                         capture_output=True, text=True, timeout=30)
    return out.stdout

def find(xml, needle):
    for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
        if needle.lower() in html.unescape(m.group(1)).lower():
            x1, y1, x2, y2 = map(int, m.groups()[1:])
            if x2 > x1 and y2 > y1:
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None

def main():
    args, scrolls, tap = sys.argv[1:], 0, True
    while args and args[0].startswith("--"):
        a = args.pop(0)
        if a == "--scroll": scrolls = int(args.pop(0))
        elif a == "--no-tap": tap = False
    needle = " ".join(args)
    for attempt in range(scrolls + 1):
        pos = find(dump(), needle)
        if pos:
            if tap:
                subprocess.run(["adb", "shell", "input", "tap", str(pos[0]), str(pos[1])], timeout=30)
            print(f"found '{needle}' at {pos}")
            return 0
        if attempt < scrolls:
            subprocess.run(["adb", "shell", "input", "swipe", "540", "1400", "540", "700", "400"], timeout=30)
            time.sleep(2)
    print(f"not found: {needle}")
    return 1

if __name__ == "__main__":
    sys.exit(main())
