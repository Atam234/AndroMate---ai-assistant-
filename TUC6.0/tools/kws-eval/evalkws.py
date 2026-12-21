"""Streams test scenes through the sherpa-onnx keyword spotter the way the phone will: 100 ms chunks, optional AGC."""
import sys, os, json, numpy as np, soundfile as sf, sherpa_onnx, itertools
from multiprocessing import Pool
M = sys.argv[1]; CLIPS = sys.argv[2]; EXTRA_NEG = sys.argv[3]
SR = 16000; CHUNK = 1600
meta = json.load(open(os.path.join(CLIPS, 'meta.json')))
rng = np.random.default_rng(7)

class Agc:
    """Same maths as the Kotlin Agc: peak envelope with instant attack and ~1 s release, gain up to max_gain."""
    def __init__(self, target=0.35, max_gain=12.0, release=0.99, floor=0.0015):
        self.target, self.max_gain, self.release, self.floor = target, max_gain, release, floor
        self.env = 0.0; self.gain = 1.0
    def process(self, x):
        out = np.empty_like(x)
        for i in range(0, len(x), 160):
            b = x[i:i+160]
            peak = float(np.max(np.abs(b))) if len(b) else 0.0
            self.env = peak if peak > self.env else self.env * self.release
            want = min(self.max_gain, self.target / max(self.env, self.floor))
            want = max(1.0, want)
            self.gain = want if want < self.gain else self.gain + (want - self.gain) * 0.05
            out[i:i+160] = np.clip(b * self.gain, -1.0, 1.0)
        return out

def spotter(kw_file, score, thr):
    return sherpa_onnx.KeywordSpotter(tokens=f'{M}/tokens.txt',
        encoder=f'{M}/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx',
        decoder=f'{M}/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx',
        joiner=f'{M}/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx',
        num_threads=1, max_active_paths=4, keywords_file=kw_file, keywords_score=score,
        keywords_threshold=thr, num_trailing_blanks=1, provider='cpu')

def run(kws, x, agc):
    s = kws.create_stream(); a = Agc() if agc else None; hits = []
    for i in range(0, len(x), CHUNK):
        c = x[i:i+CHUNK]
        if a: c = a.process(c)
        s.accept_waveform(SR, c)
        while kws.is_ready(s):
            kws.decode_stream(s)
            r = kws.get_result(s)
            if r:
                hits.append((i + len(c)) / SR); kws.reset_stream(s)
    return hits

def load(f): return sf.read(os.path.join(CLIPS, f), dtype='float32')[0]

def scene(clip, gain, noise):
    pre = np.zeros(int(1.2*SR), np.float32); post = np.zeros(int(1.8*SR), np.float32)
    x = np.concatenate([pre, clip / max(1e-6, np.max(np.abs(clip))) * 0.6 * gain, post])
    floor = rng.normal(0, 3e-4, len(x)).astype(np.float32)
    if noise == 'white':
        sig = np.sqrt(np.mean((clip*0.6*gain/np.max(np.abs(clip)))**2)); floor += rng.normal(0, sig/10**(12/20), len(x)).astype(np.float32)
    return x + floor, len(pre)/SR, (len(pre)+len(clip))/SR

def job(args):
    kw, score, thr, agc = args
    kws = spotter(kw, score, thr)
    res = {'det': {}, 'lat': [], 'fa_pos_extra': 0}
    for m in meta:
        if m['kind'] != 'pos': continue
        clip = load(m['file'])
        for gain, noise in itertools.product((1.0, 0.1, 0.03), ('none', 'white')):
            x, t0, t1 = scene(clip, gain, noise)
            hits = run(kws, x, agc)
            ok = [h for h in hits if t0 < h <= t1 + 1.2]
            key = f'{gain}/{noise}'
            d = res['det'].setdefault(key, [0, 0]); d[1] += 1
            if ok: d[0] += 1; res['lat'].append(ok[0] - t0)
    negs = [load(m['file']) for m in meta if m['kind'] == 'neg'] + [sf.read(os.path.join(EXTRA_NEG, f), dtype='float32')[0] for f in sorted(os.listdir(EXTRA_NEG)) if f.endswith('.wav')]
    stream = np.concatenate([np.concatenate([n / max(1e-6, np.max(np.abs(n))) * 0.6 * g, np.zeros(SR//2, np.float32)]) for n in negs for g in (1.0, 0.1)])
    stream = stream + rng.normal(0, 3e-4, len(stream)).astype(np.float32)
    res['fa'] = len(run(kws, stream, agc)); res['neg_minutes'] = len(stream)/SR/60
    return args, res

if __name__ == '__main__':
    grid = json.loads(sys.argv[4])
    with Pool(min(len(grid), os.cpu_count())) as p:
        for args, r in p.imap_unordered(job, [tuple(g) for g in grid]):
            det = {k: f"{v[0]}/{v[1]}" for k, v in sorted(r['det'].items())}
            tot = sum(v[0] for v in r['det'].values()); n = sum(v[1] for v in r['det'].values())
            lat = np.median(r['lat']) if r['lat'] else -1
            print(f"{os.path.basename(args[0])} score={args[1]} thr={args[2]} agc={args[3]} | det {tot}/{n} | {det} | lat_med {lat:.2f}s | FA {r['fa']} in {r['neg_minutes']:.1f} min", flush=True)
