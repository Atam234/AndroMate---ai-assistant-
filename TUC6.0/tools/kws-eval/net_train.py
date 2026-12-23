"""Trains TUC's own small detector of the word "Jarvis", spoken or whispered (core/wake/NameNet.kt runs it on the phone).

The idea is that of openWakeWord and microWakeWord (GitHub): synthetic voices say the name, real talk is what must not
wake it, and a tiny network learns the difference. Here half of everything is turned into a whisper too (whisper.py).

  net_train.py CLIPS TALK WORK feats [PART OF]   sounds -> features, in many rooms, near and far, spoken and whispered
  net_train.py CLIPS TALK WORK train [STEPS]     features -> WORK/net.npz, then WORK/jarvis.bin for the app

CLIPS: from net_make.py. TALK: a folder of real speech without the name (FLEURS fil_ph and en_us, CC BY 4.0).
"""
import glob, json, os, sys
import numpy as np, soundfile as sf
CLIPS, TALK, WORK, WHAT = sys.argv[1:5]
SR, N, HOP, FFT, MEL, T = 16000, 400, 160, 512, 40, 140  # 1.4 s of sound, one line each 10 ms


def bank():
    """Triangles on the mel scale from 100 to 7600 Hz; the same as NameNet.kt."""
    m = lambda f: 1127 * np.log(1 + f / 700); p = np.linspace(m(100), m(7600), MEL + 2); f = m(np.arange(FFT // 2 + 1) * SR / FFT)
    return np.maximum(0, np.minimum((f[None] - p[:-2, None]) / (p[1:-1, None] - p[:-2, None]), (p[2:, None] - f[None]) / (p[2:, None] - p[1:-1, None]))).astype(np.float32)


BANK, WIN = bank(), (.5 - .5 * np.cos(2 * np.pi * np.arange(N) / N)).astype(np.float32)


def feats(x):
    """log-mel lines of [x], numbers -1..1 as the microphone gave them (not lifted: the net goes by shape, not loudness)."""
    if len(x) < N: return np.zeros((0, MEL), np.float32)
    f = np.lib.stride_tricks.sliding_window_view(x, N)[::HOP] * WIN
    return np.log(np.abs(np.fft.rfft(f, FFT, axis=1)).astype(np.float32) ** 2 @ BANK.T + 1e-8)


def held(who):
    """Voices kept for the test (net_test.py), never trained on."""
    v, sid = who.rsplit('/', 1); return sid != '0' and int(sid) % 13 == 0


def shape(w):
    """One window as the net sees it: each band against its own average, all by one spread."""
    w = w - w.mean(-2, keepdims=True); return w / (np.sqrt((w ** 2).mean((-2, -1), keepdims=True)) + .3)


def make(part, of):
    import whisper as w
    rng = np.random.default_rng(part); meta = sorted(sum((json.load(open(f)) for f in glob.glob(CLIPS + '/meta*.json')), []), key=lambda m: m['file'])
    meta = [m for m in meta if not held(m['who'])]
    talk = sorted(glob.glob(TALK + '/**/*.wav', recursive=True)); talk = [f for f in talk if '/dev/' not in f]  # dev is for the test
    yes, no, tag, bg = [], [], [], []

    def room(x, whispered):
        """[x] somewhere: how loud, in what room, sometimes with a tap, an echo or a phone that cuts the lows."""
        spl = rng.uniform(40, 58) if whispered else rng.uniform(42, 72); dba = rng.uniform(18, 38) if whispered else rng.uniform(22, 48)
        dba = min(dba, spl - (8 if whispered else 5)); r = w.active_rms(x) if np.abs(x).max() > 0 else 1
        y = x / max(r, 1e-6) * 10 ** ((spl - 112) / 20)
        if rng.random() < .3:
            n = int(rng.uniform(.08, .35) * SR); h = rng.normal(0, 1, n) * np.exp(-np.arange(n) / n * 6); h *= rng.uniform(.1, .5) / np.sqrt((h ** 2).sum()); h[0] = 1
            y = np.convolve(y, h)[:len(y)]
        y = y + w.room(len(y), dba, rng.uniform(-6, -2), rng)
        if rng.random() < .15: i = rng.integers(0, max(1, len(y) - 400)); y[i:i + 320] += (rng.uniform(.02, .3) * rng.normal(0, 1, 320) * np.exp(-np.arange(320) / 60))[:len(y) - i]
        if rng.random() < .3: c = rng.uniform(.6, .95); z = np.fft.rfft(y); f = np.fft.rfftfreq(len(y), 1 / SR); z *= 1 / np.sqrt(1 + (rng.uniform(80, 350) / np.maximum(f, 1)) ** 2) * (1 + c * f / 8000); y = np.fft.irfft(z, len(y))
        return w.as_phone(y)

    def piece(sec):
        x = bg[rng.integers(len(bg))]; n = int(sec * SR); i = rng.integers(0, max(1, len(x) - n)); return x[i:i + n]

    for i, f in enumerate(talk):
        if i % of != part: continue
        x = sf.read(f, dtype='float32')[0]; x = x / max(np.abs(x).max(), 1e-3) * .5; bg.append(x)
        for whispered in (False, True):
            y = room(w.whisper(x, i) if whispered else x, whispered); no.append(feats(y)); tag.append(whispered)
    for m in meta[part::of]:
        x = sf.read(f"{CLIPS}/{m['file']}", dtype='float32')[0]
        for whispered in (False, True, True) if m['kind'] == 'name' else (False, True):
            v = w.whisper(x, int(rng.integers(1 << 30))) if whispered else x; v = v / w.active_rms(v) * .1
            sil = lambda s: np.zeros(int(s * SR), np.float32)
            if m['kind'] == 'talk': no.append(feats(room(np.concatenate([sil(.3), v, sil(.3)]), whispered))); tag.append(whispered); continue
            q = lambda s: (lambda p: (w.whisper(p, 7) if whispered and len(p) > N * 4 else p) / max(w.active_rms(p), 1e-3) * .1 * rng.uniform(.5, 1.1))(piece(s)) if rng.random() < .45 else sil(s)
            gap = sil(rng.uniform(.0, .25)); a = np.concatenate([q(1.3), sil(rng.uniform(.05, .3))]); b = np.concatenate([gap, q(1.0)])
            y = room(np.concatenate([a, v, b]), whispered); f = feats(y); end = (len(a) + len(v)) / HOP - N / HOP
            yes.append((f, end, len(v) / HOP, whispered))
    pack = lambda fs: (np.concatenate(fs).astype(np.float16), np.cumsum([0] + [len(f) for f in fs]))
    a, ia = pack([y[0] for y in yes]); b, ib = pack(no)
    np.savez(f'{WORK}/feats{part}.npz', a=a, ia=ia, end=[y[1] for y in yes], long=[y[2] for y in yes], aw=[y[3] for y in yes], b=b, ib=ib, bw=tag)
    print(part, len(yes), 'names,', round(len(b) / 6000), 'min without')


# ---- the net: 1-D convolutions over time, the bands are channels. (kernel, step, channels out, spread) ----
BLOCKS = [(5, 2, 64, 1), (9, 1, 64, 1), (9, 2, 96, 1), (7, 1, 96, 1), (5, 1, 96, 2), (5, 1, 128, 1)]


def init(seed):
    r = np.random.default_rng(seed); p = []; c = MEL
    for i, (k, _, o, _) in enumerate(BLOCKS):
        p.append(dict(d=(r.normal(0, 1, (k, c)) / np.sqrt(k)).astype(np.float32), p=(r.normal(0, 1, (c, o)) * np.sqrt(2 / c)).astype(np.float32), g=np.ones(o, np.float32), b=np.zeros(o, np.float32))); c = o
    p.append(dict(w=(r.normal(0, .02, (c * 2,))).astype(np.float32), b=np.zeros((), np.float32))); return p


def save(p, stats, f):
    """The app's file: for each block kernel, step, spread, sizes and 8-bit weights with one scale per output, the norm folded in."""
    import struct
    with open(f, 'wb') as o:
        o.write(b'TUCN' + struct.pack('<4i', 1, MEL, T, len(BLOCKS)))
        def q(m, axis):
            s = np.abs(m).max(axis=axis, keepdims=True) / 127 + 1e-12; o.write(s.astype('<f4').ravel().tobytes()); o.write(np.round(m / s).astype(np.int8).tobytes())
        for (k, st, out, dil), b, (mu, sd) in zip(BLOCKS, p[:-1], stats):
            o.write(struct.pack('<5i', k, st, dil, b['p'].shape[0], out)); g = b['g'] / sd
            q(b['d'].T, 1); q((b['p'] * g).T, 1); o.write((b['b'] - mu * g).astype('<f4').tobytes())
        o.write(p[-1]['w'].astype('<f4').tobytes()); o.write(np.float32(p[-1]['b']).tobytes())


def net(p, x, stats=None):
    """x: batch, time, bands. With [stats] as on the phone, else by the batch's own averages, which are returned."""
    import jax, jax.numpy as jnp
    seen = []
    for i, (k, st, o, dil) in enumerate(BLOCKS):
        c = x.shape[-1]; b = p[i]
        y = jax.lax.conv_general_dilated(x, b['d'][:, None, :], (st,), 'VALID', rhs_dilation=(dil,), dimension_numbers=('NWC', 'WIO', 'NWC'), feature_group_count=c)
        y = y @ b['p']
        if stats is None: mu, sd = y.mean((0, 1)), jnp.sqrt(y.var((0, 1)) + 1e-4); seen.append((mu, sd))
        else: mu, sd = stats[i]
        x = jax.nn.relu((y - mu) / sd * b['g'] + b['b'])
    h = jnp.concatenate([x.mean(1), x.max(1)], -1)
    return h @ p[-1]['w'] + p[-1]['b'], seen


def train(steps):
    import jax, jax.numpy as jnp, optax, time
    D = [np.load(f) for f in sorted(glob.glob(WORK + '/feats*.npz'))]; rng = np.random.default_rng(1)
    A = [(d['a'], d['ia'], d['end'], d['long'], d['aw']) for d in D]; B = np.concatenate([d['b'] for d in D]); print(sum(len(a[2]) for a in A), 'names', len(B) // 6000, 'min without')
    B = B[np.isfinite(B).all(1)]; pos = [(i, j) for i, a in enumerate(A) for j in range(len(a[2])) if np.isfinite(a[0][a[1][j]:a[1][j + 1]]).all()]; hard = np.zeros(0, np.int64)

    def other(f, e):
        """The [T] lines up to [e] as another mouth would say them: longer or shorter (time), larger or smaller (bands)."""
        a, b = rng.uniform(.82, 1.22), rng.uniform(.88, 1.14); at = np.clip(e - 1 - (T - 1 - np.arange(T)) * a, 0, len(f) - 1); i = at.astype(int); u = (at - i)[:, None]
        x = f[i] * (1 - u) + f[np.minimum(i + 1, len(f) - 1)] * u; at = np.clip(np.arange(MEL) * b, 0, MEL - 1); i = at.astype(int); u = at - i
        return x[:, i] * (1 - u) + x[:, np.minimum(i + 1, MEL - 1)] * u

    def batch(n):
        x = np.empty((n, T, MEL), np.float32); y = np.zeros(n, np.float32); h = n * 3 // 8
        for q in range(n):
            if q < h:
                i, j = pos[rng.integers(len(pos))]; a, ia, end, long, _ = A[i]; f = a[ia[j]:ia[j + 1]]; e = int(end[j] + rng.integers(4, 26)); y[q] = 1
                if rng.random() < .12: e = int(end[j] - long[j] * rng.uniform(.45, .8)); y[q] = 0  # only the beginning of it
                e = min(max(e, T), len(f)); x[q] = other(f, e) if rng.random() < .6 else f[e - T:e]
            elif len(hard) and q < h + n // 4: s = min(max(0, hard[rng.integers(len(hard))] + rng.integers(-4, 5)), len(B) - T); x[q] = B[s:s + T]
            else: s = rng.integers(len(B) - 2 * T); x[q] = other(B[s:s + 2 * T], 2 * T) if rng.random() < .5 else B[s:s + T]
        # The voice's own speed and size, a band that a microphone weakens, moments covered by something else.
        x += rng.normal(0, .35, (n, 1, MEL)).astype(np.float32)
        for q in range(n):
            if rng.random() < .3: i = rng.integers(0, MEL - 5); x[q, :, i:i + rng.integers(1, 6)] = x[q].mean()
            if rng.random() < .3: i = rng.integers(0, T - 12); x[q, i:i + rng.integers(1, 12)] = x[q].min()
        return shape(x), y

    p = init(0); sched = optax.warmup_cosine_decay_schedule(0, 3e-3, 200, steps, 3e-5); opt = optax.adamw(sched, weight_decay=1e-3); st = opt.init(p)
    run = [(np.zeros(b[2], np.float32), np.ones(b[2], np.float32)) for b in BLOCKS]

    def loss(p, x, y):
        l, seen = net(p, x); t = y * .97 + .01; e = optax.sigmoid_binary_cross_entropy(l, t); pr = jax.nn.sigmoid(l)
        return (e * jnp.where(y > .5, 1, 1.5) * (.25 + jnp.abs(pr - y))).mean(), seen

    @jax.jit
    def step(p, st, run, x, y):
        (l, seen), g = jax.value_and_grad(loss, has_aux=True)(p, x, y); u, st = opt.update(g, st, p)
        return optax.apply_updates(p, u), st, jax.tree.map(lambda a, b: .98 * a + .02 * b, run, seen), l
    score = jax.jit(lambda p, run, x: net(p, x, run)[0])
    t0 = time.time(); m = 0
    for i in range(steps):
        x, y = batch(256); p, st, run, l = step(p, st, run, x, y); m = .98 * m + .02 * float(l)
        if i and i % (steps // 6) == 0:  # what it still takes for the name is shown to it more often
            at = np.arange(0, len(B) - T, 12); at = at[rng.permutation(len(at))[:60000]]
            s = np.concatenate([np.asarray(score(p, run, shape(np.stack([B[a:a + T] for a in at[k:k + 1000]]).astype(np.float32)))) for k in range(0, len(at) - 999, 1000)])
            hard = at[:len(s)][np.argsort(-s)[:3000]]; print(i, f'loss {m:.4f}', f'talk: top {np.sort(s)[-1]:.1f}, 1 in 1000 above {np.quantile(s, .999):.1f}', round(time.time() - t0), 's', flush=True)
    p = jax.tree.map(np.asarray, p); run = jax.tree.map(np.asarray, run)
    np.savez(f'{WORK}/net.npz', p=np.array(p, dtype=object), run=np.array(run, dtype=object), allow_pickle=True); save(p, run, f'{WORK}/jarvis.bin'); print('saved', os.path.getsize(f'{WORK}/jarvis.bin') // 1024, 'KB')


if __name__ == '__main__':
    if WHAT == 'feats': make(*map(int, sys.argv[5:7])) if len(sys.argv) > 6 else make(0, 1)
    else: train(int(sys.argv[5]) if len(sys.argv) > 5 else 6000)
