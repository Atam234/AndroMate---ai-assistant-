"""How well the app hears a voice and a whisper: scenes, and the real keyword spotter on the app's own code.

  scenes.py MODEL CLIPS OUT make      writes the scenes (clips from make_clips.py, made into whispers by whisper.py)
  WHISPER_SCENES=OUT gradle :core:test --tests '*WhisperScenes'      the app's code hears them
  scenes.py MODEL CLIPS OUT run       the spotter hears what that code hands it; prints the tables

Loudness: 0 dB full scale is 112 dB SPL, as Android asks of VOICE_RECOGNITION microphones (90 dB = RMS 2500).
"""
import json, os, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
import whisper as w

MODEL, CLIPS, OUT, WHAT = sys.argv[1:5]
sys.argv = [sys.argv[0], MODEL, CLIPS, '']
SR, CH = 16000, 1600
HERE = os.path.dirname(os.path.abspath(__file__))
KEYWORDS = os.path.join(HERE, '../../app/src/main/assets/kws/keywords.txt')
META = json.load(open(f'{CLIPS}/meta.json'))
POS = [(j, m) for j, m in enumerate(META) if m['kind'] == 'pos' and m['speed'] == 1.0]
NEG = [(j, m) for j, m in enumerate(META) if m['kind'] == 'neg']
# How it is said, dB SPL at the phone, the room in dB(A), the slope of its noise.
NAMES = [('whisper', 55, 30, -5), ('whisper', 47, 30, -5), ('whisper', 40, 30, -5), ('whisper', 55, 40, -3), ('whisper', 47, 40, -3), ('voice', 60, 30, -5), ('voice', 48, 40, -3), ('voice', 45, 30, -5), ('voice', 38, 30, -5)]
ORDERS = [c for c in NAMES if c[:2] not in (('voice', 48), ('voice', 45), ('voice', 38))] + [('voice', 55, 40, -3)]


def clip(j, m, kind):
    c = sf.read(f"{CLIPS}/{m['file']}", dtype='float32')[0]
    return w.whisper(c, j) if kind == 'whisper' else c


def at(c, spl): return c / w.active_rms(c) * 10 ** ((spl - 112) / 20)


def save(name, x, t0=0., t1=0.):
    (x * 32768).astype('<i2').tofile(f'{OUT}/{name}.raw')
    return f'{name}\t{t0:.3f}\t{t1:.3f}'


def title(c): return f'{c[0]}{c[1]}-{"fan" if c[2] == 40 else "quiet"}'


def make_name(a):
    """The name at any moment, half of the time a little after other talk."""
    c, q = a; (j, m), (kind, spl, dba, slope) = POS[q], c
    r = np.random.default_rng(1000 + j); pre = r.uniform(1.6, 3.2); lead = [np.zeros(int(pre * SR))]
    if q % 2:
        near = [n for n in NEG if n[1]['speed'] == 1.0]; t = clip(*near[j % len(near)], 'voice')
        lead = [np.zeros(SR // 4), at(t, 55)[:int(1.2 * SR)], np.zeros(int(r.uniform(.8, 2.4) * SR))]
    lead = np.concatenate(lead); v = clip(j, m, kind); x = np.concatenate([lead, at(v, spl), np.zeros(int(1.3 * SR))])
    return save(f'{title(c)}_{q}', w.as_phone(x + w.room(len(x), dba, slope, r)), len(lead) / SR, (len(lead) + len(v)) / SR)


def make_talk(a):
    """Minutes of sentences full of words like the name, without it."""
    kind, part = a; r = np.random.default_rng(part); xs = []
    for j, m in NEG:
        if m['speed'] == (1.0, .85)[part]: xs += [at(clip(j, m, kind), 50 if kind == 'whisper' else 58), np.zeros(int(r.uniform(.5, 2) * SR))]
    x = np.concatenate(xs)
    return save(f'neg-{kind}{part}_0', w.as_phone(x + w.room(len(x), 32, -5, r)))


def make_order(a):
    c, (j, m) = a; kind, spl, dba, slope = c
    x, t0, t1 = w.scene(clip(j, m, kind), spl, dba, slope, np.random.default_rng(j), pre=1.0, post=2.6)
    return save(f'order-{title(c)}_{j}', x, t0, t1)


def make_empty(i):
    """Eight seconds with nobody speaking: still air, a fan that swings, clicks and taps."""
    r = np.random.default_rng(50 + i); n = 8 * SR; kind = ('still', 'swinging', 'clicks')[i % 3]
    x = w.room(n, *((30, -5), (40, -3), (50, -3), (45, -6))[i % 4], r)
    if kind == 'swinging': x *= 1 + .25 * np.sin(2 * np.pi * r.uniform(.2, 1.5) * np.arange(n) / SR)
    if kind == 'clicks':
        for _ in range(6): a = r.integers(0, n - 800); x[a:a + 400] += r.normal(0, 3, 400) * np.exp(-np.arange(400) / 60) * 10 ** ((62 - 112) / 20)
    return save(f'nobody-{kind}_{i}', w.as_phone(x))


def feed(k, s, x):
    got = None; s.accept_waveform(SR, x)
    while k.is_ready(s):
        k.decode_stream(s); r = k.get_result(s)
        if r: got = r; k.reset_stream(s)
    return got


def ear_before(k, name):
    """One stream and twelve times the gain, as the app was up to 7.1.0."""
    from evalkws import Agc
    x = np.fromfile(f'{OUT}/{name}.raw', '<i2').astype(np.float32) / 32768; g = Agc(); s = k.create_stream()
    for i in range(0, len(x) - CH + 1, CH): yield feed(k, s, g.process(x[i:i + CH])) is not None


def ear_now(k, name):
    """KwsEar.Ears, on what SecondLook gave for each piece."""
    x = np.fromfile(f'{OUT}/{name}.f32', '<f4'); log = [list(map(int, l.split())) for l in open(f'{OUT}/{name}.log')]
    whispered = '/'.join(l.strip() for l in open(f'{OUT}/whispered.txt')); s = k.create_stream(); second = None; done = False
    for i, (take, whisper, is_open, whispering, as_voice) in enumerate(log):
        now = (i + 1) * CH; c = x[now - CH:now]; hit = feed(k, s, c) is not None
        if take: second = k.create_stream(whispered) if whisper else k.create_stream(); done = False
        elif not is_open or done: second = None
        if second is not None:
            r = feed(k, second, x[max(0, now - take):now] if take else c)
            if r == 'WHISPER1' and not whispering: second = k.create_stream(); r = feed(k, second, x[max(0, now - as_voice):now])
            hit |= r is not None
        if hit: second = None; done = True
        yield hit


def heard(row):
    global K
    if 'K' not in globals():
        from evalkws import spotter
        K = spotter(KEYWORDS, 2.0, .05)
    name, t0, t1 = row.split('\t'); out = [name.rsplit('_', 1)[0], os.path.getsize(f'{OUT}/{name}.raw') / 2 / SR / 60]
    for ear in (ear_before, ear_now):
        hits = []; last = -9
        for i, hit in enumerate(ear(K, name)):
            t = (i + 1) * CH / SR
            if hit and t - last > 1.5: hits.append(t); last = t
        out.append(len(hits) if name.startswith('neg') else int(any(float(t0) < t <= float(t1) + 1.2 for t in hits)))
    return out


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    with Pool(4) as p:
        if WHAT == 'make':
            names = p.map(make_name, [(c, q) for c in NAMES for q in range(len(POS))]) + p.map(make_talk, [(k, z) for k in ('voice', 'whisper') for z in (0, 1)])
            long = [(j, m) for j, m in enumerate(META) if m['speed'] == 1.0 and len(m['text']) >= 15]
            orders = p.map(make_order, [(c, o) for c in ORDERS for o in long]) + p.map(make_empty, range(60))
            for f, rows in (('names', names), ('orders', orders)): open(f'{OUT}/{f}.tsv', 'w').write('\n'.join(rows))
            print(len(names), 'names,', len(orders), 'orders')
        else:
            sums = {}
            for k, minutes, before, now in p.map(heard, open(f'{OUT}/names.tsv').read().split('\n'), chunksize=4):
                a = sums.setdefault(k.rstrip('01') if k.startswith('neg') else k, [0, 0, 0, 0.]); a[0] += before; a[1] += now; a[2] += 1; a[3] += minutes
            for k, (before, now, n, minutes) in sums.items(): print(f'{k:16} before {before}, now {now}, ' + (f'false wakes in {minutes:.1f} min' if k.startswith('neg') else f'of {n}'))
            print(open(f'{OUT}/orders.txt').read())
