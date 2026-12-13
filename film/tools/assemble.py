#!/usr/bin/env python3
"""assemble.py — build the MomoStack launch cuts from the captured clips.

Three cuts, same capture, deliberately different directions:

  A  The Vault    40s  9:16 + 16:9  slow, captions, one low pulse
  B  One Gesture  15s  9:16 only    fast, hook first, no captions until the name
  C  The Proof    25s  9:16 + 16:9  no music, no titles, screen only, name at the end

Plus a 6s silent loop for store listings.

Every app frame is a trim of a real adb screenrecord clip. Captions and end
cards are HTML/CSS rendered in headless Chrome (overlay/). Nothing is invented.

usage: assemble.py captions | endcard | segments <A|B|C|LOOP> | masters <A|B|C> | all
"""
import json
import os
import subprocess
import sys

FF = '/opt/instinct/media/bin/ffmpeg'
FP = '/opt/instinct/media/bin/ffprobe'
RAW = os.environ.get('RAW', '/tmp/film/raw')
OVL = '/tmp/film/overlay/out'
BUILD = '/tmp/film/build'
OUT = '/tmp/film/out'
FPS = 30
RENDER = '/tmp/film/overlay/render.sh'

# ---- edit decision list -------------------------------------------------
# parts: list of (clip, in_point, take_seconds). A beat is one or more real clips
# cut together inside its slot. The first 0.5s of each A beat is air.

CUT_A = dict(
    name='A-vault', aspect=['p', 'l'], audio='/tmp/film/audio/pulse.wav',
    beats=[
        dict(key='mess', t=4.0, label='The mess', line='Screenshots you never find again',
             p=[('01c-roll-p.mp4', 1.2, 4.0)], l=[('01c-roll-l.mp4', 1.2, 4.0)]),
        dict(key='gesture', t=5.0, label='One gesture', line='Share it to MomoStack',
             p=[('02a-share-p.mp4', 1.0, 5.0)], l=[('02a-share-l.mp4', 1.0, 5.0)]),
        dict(key='fill', t=7.0, label='The vault', line='It files itself',
             p=[('03a-fill-p.mp4', 1.0, 7.0)], l=[('03a-fill-l.mp4', 1.0, 7.0)]),
        dict(key='ocr', t=8.0, label='On-device OCR', line='Text, out of the picture',
             p=[('04a-import-p.mp4', 1.0, 4.0), ('04f-vault-p.mp4', 1.0, 4.0)],
             l=[('04a-import-l.mp4', 1.0, 4.0), ('04f-vault-l.mp4', 1.0, 4.0)]),
        dict(key='search', t=6.0, label='Search', line='A word that was only in the image',
             p=[('05a-search-p.mp4', 0.6, 6.0)], l=[('05a-search-l.mp4', 0.6, 6.0)]),
        dict(key='offline', t=5.0, label='Airplane mode', line='Still all there',
             p=[('06a-offline-p.mp4', 0.6, 5.0)], l=[('06a-offline-l.mp4', 0.6, 5.0)]),
    ],
    end=5.0,
)

# B: hook in the first two seconds, no captions, name at the end.
CUT_B = dict(
    name='B-gesture', aspect=['p'], audio='/tmp/film/audio/pulse-b.wav',
    beats=[
        dict(key='hook', t=2.0, label='', line='',
             p=[('03a-fill-p.mp4', 4.0, 2.0)], l=None),
        dict(key='gesture', t=6.5, label='', line='',
             p=[('02a-share-p.mp4', 0.8, 6.5)], l=None),
        dict(key='landed', t=4.0, label='', line='',
             p=[('03a-fill-p.mp4', 1.0, 4.0)], l=None),
    ],
    end=2.5,
)

# C: no music, no titles, screen only, the name at the end. Six things in a row.
CUT_C = dict(
    name='C-proof', aspect=['p', 'l'], audio=None,
    beats=[
        dict(key='share', t=4.0, label='', line='', p=[('02a-share-p.mp4', 1.2, 4.0)],
             l=[('02a-share-l.mp4', 1.2, 4.0)]),
        dict(key='vault', t=4.0, label='', line='', p=[('03a-fill-p.mp4', 1.2, 4.0)],
             l=[('03a-fill-l.mp4', 1.2, 4.0)]),
        dict(key='import', t=4.0, label='', line='', p=[('04a-import-p.mp4', 1.2, 4.0)],
             l=[('04a-import-l.mp4', 1.2, 4.0)]),
        dict(key='text', t=4.0, label='', line='', p=[('04f-vault-p.mp4', 1.2, 4.0)],
             l=[('04f-vault-l.mp4', 1.2, 4.0)]),
        dict(key='search', t=4.0, label='', line='', p=[('05a-search-p.mp4', 1.2, 4.0)],
             l=[('05a-search-l.mp4', 1.2, 4.0)]),
        dict(key='offline', t=5.0, label='', line='', p=[('06a-offline-p.mp4', 0.8, 5.0)],
             l=[('06a-offline-l.mp4', 0.8, 5.0)]),
    ],
    end=2.5,
)

CUTS = {'A': CUT_A, 'B': CUT_B, 'C': CUT_C}


def sh(cmd, check=True):
    p = subprocess.run(cmd, capture_output=True, text=True)
    if check and p.returncode != 0:
        print('FAILED:', ' '.join(cmd)[:400])
        print(p.stderr[-2000:])
        raise SystemExit(1)
    return p


def dur_of(path):
    out = subprocess.run([FP, '-v', 'error', '-show_entries', 'format=duration',
                          '-of', 'csv=p=0', path], capture_output=True, text=True).stdout.strip()
    try:
        return float(out)
    except ValueError:
        return 0.0


def dims(tag):
    return (1080, 1920) if tag == 'p' else (1920, 1080)


def exists(name):
    return bool(name) and os.path.exists(os.path.join(RAW, name))


# ---------------------------------------------------------------- overlays
def cmd_captions():
    os.makedirs(OVL, exist_ok=True)
    for cut in CUTS.values():
        for b in cut['beats']:
            if not b['label'] and not b['line']:
                continue
            for tag in cut['aspect']:
                w, h = dims(tag)
                out = os.path.join(OVL, f"cap-{b['key']}-{w}x{h}.png")
                q = ('kind=caption&op=1&dy=0&label=' + b['label'].replace(' ', '%20')
                     + '&line=' + b['line'].replace(' ', '%20').replace(',', '%2C'))
                sh([RENDER, out, str(w), str(h), q])
    print('captions done')


def cmd_endcard():
    os.makedirs(BUILD, exist_ok=True)
    for tag in ('p', 'l'):
        w, h = dims(tag)
        seq = os.path.join(BUILD, f"end-{w}x{h}")
        os.makedirs(seq, exist_ok=True)
        n = 21
        for i in range(n):
            t = i / (n - 1)
            scale = 0.955 + 0.045 * (1 - (1 - t) ** 3)
            op = min(1.0, t * 2.2)
            sh([RENDER, os.path.join(seq, f"f{i:03d}.png"), str(w), str(h),
                f"kind=end&scale={scale:.4f}&op={op:.3f}"])
        sh([RENDER, os.path.join(seq, f"f{n:03d}.png"), str(w), str(h), "kind=end&scale=1&op=1"])
    print('endcard frames done')


# ---------------------------------------------------------------- segments
def part_segment(clip, in_pt, take, tag, out, with_caption=None, slot=None):
    """One continuous trim, scaled/padded to the cut's frame."""
    w, h = dims(tag)
    base = (f"scale={w}:{h}:force_original_aspect_ratio=decrease,"
            f"pad={w}:{h}:(ow-iw)/2:(oh-ih)/2:color=0x0D0D12,setsar=1,fps={FPS}")
    if slot and take < slot:
        base += f",tpad=stop_mode=clone:stop_duration={slot - take:.3f}"
    base += f",trim=duration={slot or take},setpts=PTS-STARTPTS"
    cmd = [FF, '-hide_banner', '-loglevel', 'error', '-y',
           '-ss', str(in_pt), '-t', f'{take + 0.3:.3f}', '-i', os.path.join(RAW, clip)]
    if with_caption and os.path.exists(with_caption):
        graph = (f"[0:v]{base}[v0];"
                 f"[1:v]format=rgba,fade=in:st=0.55:d=0.35:alpha=1,"
                 f"fade=out:st={(slot or take) - 0.45:.2f}:d=0.4:alpha=1[cap];"
                 f"[v0][cap]overlay=0:0:format=auto,format=yuv420p[v]")
        cmd += ['-loop', '1', '-t', str(slot or take), '-i', with_caption,
                '-filter_complex', graph, '-map', '[v]']
    else:
        cmd += ['-vf', base + ',format=yuv420p']
    cmd += ['-an', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16',
            '-pix_fmt', 'yuv420p', '-r', str(FPS), out]
    sh(cmd)


def caption_card(key, slot, tag, out):
    w, h = dims(tag)
    cap = os.path.join(OVL, f"cap-{key}-{w}x{h}.png")
    if os.path.exists(cap):
        graph = (f"[0:v]format=rgba,fade=in:st=0.5:d=0.4:alpha=1,"
                 f"fade=out:st={slot-0.4:.2f}:d=0.4:alpha=1[cap];"
                 f"color=c=0x0D0D12:s={w}x{h}:r={FPS}:d={slot}[bg];"
                 f"[bg][cap]overlay=0:0,format=yuv420p[v]")
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-loop', '1', '-t', str(slot),
            '-i', cap, '-filter_complex', graph, '-map', '[v]', '-an',
            '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16', '-pix_fmt', 'yuv420p',
            '-r', str(FPS), out])
    else:
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'lavfi',
            '-i', f'color=c=0x0D0D12:s={w}x{h}:r={FPS}:d={slot}', '-an',
            '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16', '-pix_fmt', 'yuv420p', out])


def build_beat(cut, beat, idx, tag):
    slot = beat['t']
    parts = beat.get(tag)
    out = os.path.join(BUILD, f"{cut['name']}-{tag}-{idx:02d}.mp4")
    cap = os.path.join(OVL, f"cap-{beat['key']}-{dims(tag)[0]}x{dims(tag)[1]}.png") \
        if (beat['label'] or beat['line']) else None

    usable = [p for p in (parts or []) if exists(p[0])]
    if not usable:
        print(f"  {beat['key']} [{tag}]: NO CLIP -> caption card")
        caption_card(beat['key'], slot, tag, out)
        return out

    # Split the slot across the beat's parts, in proportion to what they asked for.
    want = sum(p[2] for p in usable)
    scale = slot / want
    pieces = []
    for i, (clip, in_pt, take) in enumerate(usable):
        sub = round(take * scale, 3)
        if i == len(usable) - 1:
            sub = round(slot - sum(pieces_t for _, pieces_t in pieces), 3)
        pieces.append((clip, in_pt, max(0.4, sub)))
    piece_files = []
    for i, (clip, in_pt, sub) in enumerate(pieces):
        pf = os.path.join(BUILD, f"{cut['name']}-{tag}-{idx:02d}-{i}.mp4")
        part_segment(clip, in_pt, sub, tag, pf, with_caption=None, slot=sub)
        piece_files.append(pf)
    if len(piece_files) == 1:
        os.replace(piece_files[0], out)
    else:
        lst = out + '.txt'
        with open(lst, 'w') as f:
            for pf in piece_files:
                f.write(f"file '{pf}'\n")
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'concat', '-safe', '0',
            '-i', lst, '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16',
            '-pix_fmt', 'yuv420p', '-r', str(FPS), '-an', out])
    # caption on the finished beat
    if cap and os.path.exists(cap):
        withcap = out.replace('.mp4', '-cap.mp4')
        graph = (f"[0:v]format=yuv420p[v0];"
                 f"[1:v]format=rgba,fade=in:st=0.55:d=0.35:alpha=1,"
                 f"fade=out:st={slot - 0.45:.2f}:d=0.4:alpha=1[cap];"
                 f"[v0][cap]overlay=0:0:format=auto,format=yuv420p[v]")
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-i', out,
            '-loop', '1', '-t', str(slot), '-i', cap, '-filter_complex', graph,
            '-map', '[v]', '-an', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16',
            '-pix_fmt', 'yuv420p', '-r', str(FPS), withcap])
        os.replace(withcap, out)
    print(f"  {beat['key']} [{tag}]: {len(usable)} part(s) over {slot}s")
    return out


def build_end(cut, tag):
    w, h = dims(tag)
    seq = os.path.join(BUILD, f"end-{w}x{h}")
    out = os.path.join(BUILD, f"{cut['name']}-{tag}-end.mp4")
    end_dur = cut['end']
    last = os.path.join(seq, "f021.png")
    sh([FF, '-hide_banner', '-loglevel', 'error', '-y',
        '-framerate', str(FPS), '-i', os.path.join(seq, 'f%03d.png'),
        '-loop', '1', '-t', str(end_dur), '-i', last,
        '-filter_complex',
        f"[0:v]fps={FPS},setsar=1,format=yuv420p[a];"
        f"[1:v]fps={FPS},setsar=1,format=yuv420p,trim=duration={end_dur},setpts=PTS-STARTPTS[b];"
        f"[a][b]concat=n=2:v=1:a=0,trim=duration={end_dur},setpts=PTS-STARTPTS[v]",
        '-map', '[v]', '-an', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '16',
        '-pix_fmt', 'yuv420p', '-r', str(FPS), out])
    return out


def cmd_segments(key):
    cut = CUTS[key]
    for tag in cut['aspect']:
        segs = [build_beat(cut, b, i, tag) for i, b in enumerate(cut['beats'])]
        segs.append(build_end(cut, tag))
        lst = os.path.join(BUILD, f"concat-{cut['name']}-{tag}.txt")
        with open(lst, 'w') as f:
            for s in segs:
                f.write(f"file '{s}'\n")
        print('concat list', lst)


def cmd_masters(key):
    os.makedirs(OUT, exist_ok=True)
    cut = CUTS[key]
    for tag in cut['aspect']:
        lst = os.path.join(BUILD, f"concat-{cut['name']}-{tag}.txt")
        silent = os.path.join(BUILD, f"silent-{cut['name']}-{tag}.mp4")
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-f', 'concat', '-safe', '0',
            '-i', lst, '-c:v', 'libx264', '-preset', 'medium', '-crf', '18',
            '-pix_fmt', 'yuv420p', '-r', str(FPS), '-an', silent])
        final = os.path.join(OUT, f"momostack-{cut['name']}-{'9x16' if tag == 'p' else '16x9'}.mp4")
        if cut['audio'] and os.path.exists(cut['audio']):
            sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-i', silent, '-i', cut['audio'],
                '-map', '0:v', '-map', '1:a', '-c:v', 'copy', '-c:a', 'aac', '-b:a', '160k',
                '-shortest', '-movflags', '+faststart', final])
        else:
            os.replace(silent, final)
        print('master', final, round(dur_of(final), 2), 's')


def cmd_poster(key, at):
    """Bake a settled frame as frame 0 so every platform shows a real thumbnail."""
    cut = CUTS[key]
    for tag in cut['aspect']:
        src = os.path.join(OUT, f"momostack-{cut['name']}-{'9x16' if tag == 'p' else '16x9'}.mp4")
        if not os.path.exists(src):
            print('no master for', src)
            continue
        png = os.path.join(BUILD, f"poster-{cut['name']}-{tag}.png")
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-ss', str(at), '-i', src,
            '-frames:v', '1', png])
        tmp = src.replace('.mp4', '-poster.mp4')
        sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-i', src, '-i', png,
            '-filter_complex', "[0:v][1:v]overlay=enable='eq(n,0)':format=auto,format=yuv420p[v]",
            '-map', '[v]', '-map', '0:a?', '-c:v', 'libx264', '-preset', 'medium', '-crf', '18',
            '-c:a', 'copy', '-movflags', '+faststart', tmp])
        os.replace(tmp, src)
        print('poster baked into', src)


def cmd_loop():
    os.makedirs(OUT, exist_ok=True)
    src, in_pt, length = '04f-vault-p.mp4', 1.0, 6.0
    if not exists(src):
        src = '03a-fill-p.mp4'
    out = os.path.join(OUT, 'momostack-loop-6s.mp4')
    sh([FF, '-hide_banner', '-loglevel', 'error', '-y', '-ss', str(in_pt), '-t', str(length),
        '-i', os.path.join(RAW, src),
        '-vf', f"scale=1080:1920:force_original_aspect_ratio=decrease,"
               f"pad=1080:1920:(ow-iw)/2:(oh-ih)/2:color=0x0D0D12,fps={FPS},setsar=1",
        '-an', '-c:v', 'libx264', '-preset', 'medium', '-crf', '18',
        '-pix_fmt', 'yuv420p', '-r', str(FPS), '-movflags', '+faststart', out])
    print('loop', out, round(dur_of(out), 2), 's')


if __name__ == '__main__':
    a = sys.argv[1]
    if a == 'captions':
        cmd_captions()
    elif a == 'endcard':
        cmd_endcard()
    elif a == 'segments':
        cmd_segments(sys.argv[2])
    elif a == 'masters':
        cmd_masters(sys.argv[2])
    elif a == 'poster':
        cmd_poster(sys.argv[2], float(sys.argv[3]))
    elif a == 'loop':
        cmd_loop()
    elif a == 'all':
        cmd_captions(); cmd_endcard()
        for k in ('A', 'B', 'C'):
            cmd_segments(k); cmd_masters(k)
        cmd_loop()
