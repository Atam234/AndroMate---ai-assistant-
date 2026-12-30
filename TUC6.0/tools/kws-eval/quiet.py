"""Is a quiet order noticed at all, and is it over when it is over? Fills a folder of scenes for QuietScenesTest (core).

  quiet.py FLEURS OUT [ESC50]      then: QUIET_SCENES=OUT ./gradlew -p core test --tests '*QuietScenesTest' -i

Pieces of about 1.8 s of real people reading Filipino (Google FLEURS, CC BY 4.0), made quiet or turned into a whisper (whisper.py), in made rooms;
and, with ESC-50 (CC BY-NC, for measuring only, nothing of it is in the app), among real rain, wind, engines and vacuum cleaners.
"""
import csv, json, os, re, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
from scipy.signal import resample_poly
import whisper as w
FLEURS, OUT = sys.argv[1:3]; ESC = sys.argv[3] if len(sys.argv) > 3 else None
SR = 16000
KINDS = [('voice', 50, 30, -5), ('voice', 42, 30, -5), ('voice', 36, 30, -5), ('voice', 45, 40, -3), ('whisper', 50, 30, -5), ('whisper', 42, 30, -5), ('whisper', 38, 30, -5), ('whisper', 46, 38, -3)]
STEADY = ['rain', 'wind', 'engine', 'vacuum_cleaner', 'washing_machine', 'airplane', 'train', 'sea_waves', 'insects']


def rows(n=12):
    out = {}
    for l in open(f'{FLEURS}/dev.tsv', encoding='utf8'):
        p = l.rstrip('\n').split('\t'); f = f'{FLEURS}/audio/dev/{p[1]}'
        if os.path.exists(f) and not re.search(r'\d', p[3]): out.setdefault(p[0], (int(p[5]), f))
    return [(f, i) for i, (_, f) in enumerate(sorted(out.values())[:n])]


def piece(f, sec=1.8):
    c = sf.read(f, dtype='float32')[0]; loud = np.flatnonzero(np.abs(c) > .05 * np.abs(c).max()); c = c[max(0, loud[0] - 400):loud[-1] + 400]
    r = np.sqrt(np.convolve(c ** 2, np.ones(800) / 800, 'same')); a = int(sec * SR); c = c[:a // 2 + int(np.argmin(r[a // 2:a * 3 // 2]))]
    loud = np.flatnonzero(np.abs(c) > .04 * np.abs(c).max()); return c[loud[0]:loud[-1] + 1]


def real(cat, i, n, dba):
    """[n] samples of a real noise as loud as [dba]."""
    r = [r['filename'] for r in csv.DictReader(open(f'{ESC}/meta/esc50.csv')) if r['category'] == cat]; x = resample_poly(sf.read(f'{ESC}/audio/{r[i % len(r)]}', dtype='float32')[0], 160, 441)
    x = np.tile(x, n // len(x) + 1)[:n]; a = np.fft.irfft(np.fft.rfft(x) * w.a_weight(np.fft.rfftfreq(n, 1 / SR)), n)
    return x / max(1e-9, np.sqrt((a ** 2).mean())) * 10 ** ((dba - 112) / 20)


def make(j):
    (f, i), k = j; c = piece(f)
    if k[0] == 'whisper': c = w.whisper(c, i)
    if isinstance(k[3], str):
        x, a, b = w.scene(c, k[1], 20, -5, np.random.default_rng(i), pre=1.5, post=5); x = w.as_phone(x + real(k[3], i, len(x), k[2]))
    else: x, a, b = w.scene(c, *k[1:], np.random.default_rng(i), pre=1.5, post=2.6)
    n = f"{k[0]}_{k[1]}_{k[2]}_{k[3]}_{i}.wav"; sf.write(f'{OUT}/{n}', x, SR, subtype='PCM_16'); return dict(file=n, kind=list(k), a=a, b=b)


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True); kinds = KINDS + ([('voice', 55, 40, s) for s in STEADY] + [('whisper', 55, 40, s) for s in STEADY[:4]] if ESC else [])
    with Pool(4) as p: meta = p.map(make, [(r, k) for k in kinds for r in rows()])
    rng = np.random.default_rng(5)
    for dba, sl in ((25, -5), (30, -5), (40, -3), (45, -3)): sf.write(f'{OUT}/room_{dba}.wav', w.as_phone(w.room(120 * SR, dba, sl, rng)), SR, subtype='PCM_16')
    for s in STEADY if ESC else []: sf.write(f'{OUT}/room_{s}.wav', w.as_phone(np.concatenate([real(s, i, 5 * SR, 40) for i in range(12)])), SR, subtype='PCM_16')
    json.dump(meta, open(f'{OUT}/meta.json', 'w')); print(len(meta), 'scenes')
