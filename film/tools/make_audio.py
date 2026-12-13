#!/usr/bin/env python3
"""Build the film's sound: one low pulse underneath, cuts landing on it,
half a second of silence immediately before the airplane-mode beat.

No whooshes, no risers, nothing that swells. Just a soft low pulse.
"""
import math
import struct
import sys
import wave

SR = 48000
DUR = 40.0

# Cut points from the agreed timeline.
CUTS = [0.0, 4.0, 9.0, 16.0, 24.0, 30.0, 35.0, 40.0]
AIRPLANE = 30.0
SILENCE_FROM, SILENCE_TO = AIRPLANE - 0.5, AIRPLANE

# The pulse runs on a 1s grid; every cut also gets a hit, so cuts land on the beat.
GRID = 1.0


def env(t, start, attack=0.006, decay=0.55):
    """Soft attack, exponential decay. No transient click."""
    dt = t - start
    if dt < 0:
        return 0.0
    if dt < attack:
        return dt / attack
    return math.exp(-(dt - attack) / decay)


def main(path):
    n = int(SR * DUR)
    samples = [0.0] * n

    hits = set()
    k = 0
    while k * GRID < DUR:
        hits.add(round(k * GRID, 3))
        k += 1
    for c in CUTS:
        hits.add(round(c, 3))

    for hit in sorted(hits):
        if hit >= DUR:
            continue
        accent = 1.0 if any(abs(hit - c) < 1e-6 for c in CUTS) else 0.42
        i0 = int(hit * SR)
        length = int(0.9 * SR)
        for i in range(length):
            t = i / SR
            a = env(t, 0.0)
            if a <= 0:
                break
            # 55 Hz fundamental with a touch of 110 Hz for body; nothing above that.
            s = math.sin(2 * math.pi * 55.0 * t) * 0.9 + math.sin(2 * math.pi * 110.0 * t) * 0.18
            idx = i0 + i
            if idx < n:
                samples[idx] += s * a * accent * 0.30

    # Half a second of real silence before the airplane-mode beat.
    for i in range(int(SILENCE_FROM * SR), int(SILENCE_TO * SR)):
        if 0 <= i < n:
            samples[i] = 0.0

    # Fade the very end, and the very start, so nothing clicks.
    fade = int(0.08 * SR)
    for i in range(fade):
        g = i / fade
        samples[i] *= g
        samples[n - 1 - i] *= g
    for i in range(int(39.7 * SR), n):
        samples[i] *= max(0.0, (n - i) / (n - int(39.7 * SR)))

    peak = max(1e-9, max(abs(s) for s in samples))
    scale = 0.30 / peak  # quiet bed, sits under a voice track
    with wave.open(path, 'w') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(b''.join(struct.pack('<h', int(max(-1, min(1, s * scale)) * 32767)) for s in samples))
    print(path, 'written', DUR, 's', 'peak scaled to -10.5 dBFS approx')


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else '/tmp/film/audio/pulse.wav')
