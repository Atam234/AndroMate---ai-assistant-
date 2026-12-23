"""How often the name is heard: by the keyword spotter alone, by TUC's own net (net_train.py) alone, and by the two together.

  net_test.py MODEL CLIPS OLD TALK NET [EARS]
MODEL: the spotter's; CLIPS: net_make.py's, of which only voices never trained on are used; OLD: clips of teach.py (three more
voices, and the way a Filipino says it); TALK: real speech without the name (FLEURS dev); EARS: real whispers (Facebook EARS).
Env: LIMIT talk clips, NAMES names per scene.
"""
import glob, json, os, re, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
import whisper as w
MODEL, CLIPS, OLD, TALK, NET = sys.argv[1:6]; EARS = sys.argv[6] if len(sys.argv) > 6 else ''
HERE = os.path.dirname(os.path.abspath(__file__)); CORE = f'{HERE}/../../core/src/main/kotlin/com/tuc6/core/wake'
argv, sys.argv = sys.argv, ['x', CLIPS, TALK, NET, 'none']
import net_train as t
sys.argv = ['x', MODEL, 'x', OLD, 'x']
import control as c
JARVIS = [l.split(' @')[0].strip() for l in open(f'{HERE}/../../app/src/main/assets/kws/keywords.txt', encoding='utf8') if l.strip()]
WHISPERED = re.findall(r'"([^"]+)"', open(f'{CORE}/WakeWords.kt', encoding='utf8').read().split('JARVIS_WHISPERED = listOf(')[1].split(')')[0])
# kind, dB SPL of the voice, dB(A) of the room, its slope
SCENES = [('voice', 60, 30, -5), ('voice', 46, 28, -5), ('voice', 52, 40, -3), ('whisper', 47, 30, -5), ('whisper', 42, 27, -5), ('whisper', 50, 38, -3)]
CUTS = [round(.3 + .05 * i, 2) for i in range(14)] + [.97, .98, .99]
LIMIT, NAMES = int(os.environ.get('LIMIT', 60)), int(os.environ.get('NAMES', 60))


def load():
    global K, P, RUN
    import sherpa_onnx
    f = f'{NET}/never{os.getpid()}.txt'; open(f, 'w').write('▁QU IT E ▁QU IT E ▁QU IT E ▁QU IT E @NO')
    K = sherpa_onnx.KeywordSpotter(**c.files(), num_threads=1, max_active_paths=4, keywords_file=f, keywords_score=2.0, keywords_threshold=.05, num_trailing_blanks=1, provider='cpu')
    z = np.load(f'{NET}/net.npz', allow_pickle=True); P, RUN = list(z['p']), [tuple(x) for x in z['run']]


def score(X):
    """net_train.net in numpy. X: windows, time, bands."""
    x = X
    for (k, st, o, dil), b, (mu, sd) in zip(t.BLOCKS, P[:-1], RUN):
        n = (x.shape[1] - (k - 1) * dil - 1) // st + 1
        y = sum(b['d'][i] * x[:, i * dil:i * dil + n * st:st][:, :n] for i in range(k)); x = np.maximum((y @ b['p'] - mu) / sd * b['g'] + b['b'], 0)
    return 1 / (1 + np.exp(-(np.concatenate([x.mean(1), x.max(1)], -1) @ P[-1]['w'] + P[-1]['b'])))


def own(x):
    """The net's surety every 100 ms."""
    f = t.feats(x); at = np.arange(t.T, len(f) + 1, 10)
    return score(t.shape(np.stack([f[a - t.T:a] for a in at]).astype(np.float32))) if len(at) else np.zeros(1)


def spotter(x, whispered):
    y = c.lift(x, 150); s = K.create_stream('/'.join(JARVIS + (WHISPERED if whispered else []))); hits = []
    for i in range(0, len(y) - c.CH + 1, c.CH):
        s.accept_waveform(c.SR, y[i:i + c.CH])
        while K.is_ready(s):
            K.decode_stream(s)
            if K.get_result(s): hits.append(i / c.SR); K.reset_stream(s)
    return hits


def times(at, gap=1.5):
    n, last = 0, -9
    for a in sorted(at):
        if a - last >= gap: n += 1; last = a
    return n


def one(job):
    f, kind, spl, dba, slope, seed, name = job; rng = np.random.default_rng(seed); x, sr = sf.read(f, dtype='float32')
    if sr == 48000: from scipy.signal import resample_poly; x = resample_poly(x, 1, 3).astype(np.float32)
    if kind == 'whisper': x = w.whisper(x, seed)
    x = w.scene(x, spl, dba, slope, rng, pre=1.6, post=.7)[0]; s = own(x); k = spotter(x, kind != 'voice'); at = 1.4 + np.arange(len(s)) * .1
    if name: return job, [len(k) > 0] + [bool((s > q).any()) for q in CUTS] + [len(k) > 0 or bool((s > q).any()) for q in CUTS]
    return job, [times(k)] + [times(at[s > q]) for q in CUTS] + [times(k + list(at[s > q])) for q in CUTS], len(x) / c.SR


if __name__ == '__main__':
    meta = [m for f in glob.glob(CLIPS + '/meta*.json') for m in json.load(open(f)) if m['kind'] == 'name' and t.held(m['who'])]; meta.sort(key=lambda m: m['file']); meta = meta[::max(1, len(meta) // NAMES)]
    old = [m for m in json.load(open(f'{OLD}/teach/meta.json')) if m['word'] == 'jarvis' and m['part'] == 'test' and not m['who'].endswith('/0')]
    sets = {'new voices': [f"{CLIPS}/{m['file']}" for m in meta], 'alan, amy, ryan (Filipino r)': [f"{OLD}/{m['file']}" for m in old]}
    J = [((f, *s, i, True), n) for s in SCENES for n, fs in sets.items() for i, f in enumerate(fs)]
    dev = sorted(glob.glob(TALK + '/**/dev/*.wav', recursive=True)); dev = dev[::max(1, len(dev) // LIMIT)][:LIMIT]
    J += [((f, *s, i, False), 'talk') for s in (SCENES[0], SCENES[3]) for i, f in enumerate(dev)]
    if EARS: J += [((f, 'real whisper', 50, 30, -5, i, False), 'talk') for i, f in enumerate(sorted(glob.glob(EARS + '/*whisper.wav'))[::13][:40])]
    with Pool(4, load) as p: R = p.map(one, [j for j, _ in J], 4)
    print('one number per surety', CUTS); G = {}
    for (_, g), r in zip(J, R): G.setdefault((g, r[0][1:5]), []).append(r)
    for (g, s), rs in G.items():
        a = np.array([r[1] for r in rs], float).sum(0); q = len(CUTS)
        if g == 'talk': h = sum(r[2] for r in rs) / 3600; print(f'{g} {s}: {h * 60:.0f} min; wrongly each hour: spotter {a[0] / h:.1f} | net {(a[1:1 + q] / h).round(1).tolist()}')
        else: print(f'{g} {s}: of {len(rs)}: spotter {a[0]:.0f} | net {a[1:1 + q].astype(int).tolist()} | both {a[1 + q:].astype(int).tolist()}')
    for f in glob.glob(f'{NET}/never*.txt'): os.remove(f)
