"""Which open recognizer hears a quiet or whispered Filipino best, on the phone itself?

  ears.py MODELS FLEURS NAME [N]     NAME: tiny, base, small, omni, qwen

Real people reading Filipino (Google FLEURS, fil_ph, CC BY 4.0, not kept here), made quiet or turned into a whisper by whisper.py, lifted the way
the app does it (lift.py). Printed: letters and words wrong in %, and seconds of work for one second of sound on one core here.
"""
import os, re, sys, time, unicodedata
from multiprocessing import Pool
import numpy as np, soundfile as sf
import whisper as w
MODELS, FLEURS, NAME = sys.argv[1:4]; N = int(sys.argv[4]) if len(sys.argv) > 4 else 16
SR = 16000
ROOMS = [('voice', 60, 30, -5), ('voice', 45, 30, -5), ('voice', 45, 40, -3), ('whisper', 50, 30, -5), ('whisper', 42, 30, -5), ('whisper', 50, 40, -3)]


def rows():
    """The shortest recordings: an order is short too. One of each sentence."""
    out = {}
    for l in open(f'{FLEURS}/dev.tsv', encoding='utf8'):
        p = l.rstrip('\n').split('\t'); f = f'{FLEURS}/audio/dev/{p[1]}'
        if os.path.exists(f) and not re.search(r'\d', p[3]): out.setdefault(p[0], (int(p[5]), f, p[3]))
    return [(f, t, i) for i, (_, f, t) in enumerate(sorted(out.values())[:N])]


def plain(t):
    t = unicodedata.normalize('NFD', t.lower()); return re.sub(r'\s+', ' ', re.sub(r"[^a-z ]", '', ''.join(c for c in t if unicodedata.category(c) != 'Mn').replace('-', ' '))).strip()


def wrong(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1): p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return min(1., d[-1] / len(a))


def load(threads=1):
    global R
    import sherpa_onnx as s
    d = [p for p, _, fs in os.walk(MODELS) if NAME in p and any(f.endswith('.onnx') for f in fs)][0]
    if NAME in ('tiny', 'base', 'small'): R = s.OfflineRecognizer.from_whisper(encoder=f'{d}/{NAME}-encoder.int8.onnx', decoder=f'{d}/{NAME}-decoder.int8.onnx', tokens=f'{d}/{NAME}-tokens.txt', language='tl', task='transcribe', num_threads=threads, tail_paddings=100)
    elif NAME == 'omni': R = s.OfflineRecognizer.from_omnilingual_asr_ctc(model=f'{d}/model.int8.onnx', tokens=f'{d}/tokens.txt', num_threads=threads)
    else: R = s.OfflineRecognizer.from_qwen3_asr(conv_frontend=f'{d}/conv_frontend.onnx', encoder=f'{d}/encoder.int8.onnx', decoder=f'{d}/decoder.int8.onnx', tokenizer=f'{d}/tokenizer', num_threads=threads)


def hear(x):
    s = R.create_stream(); s.accept_waveform(SR, x); R.decode_stream(s); return s.result.text


def one(job):
    import lift as l
    (f, text, seed), room = job; c, sr = sf.read(f, dtype='float32'); assert sr == SR
    loud = np.flatnonzero(np.abs(c) > .05 * np.abs(c).max()); c = c[max(0, loud[0] - 800):loud[-1] + 1600]
    if room[0] == 'whisper': c = w.whisper(c, seed)
    x, a, b = w.scene(c, *room[1:], np.random.default_rng(seed), pre=.8, post=.5); db = l.room_db(x); x = l.peak(l.lift(x[int((a - .3) * SR):], l.most_new(db)))
    t = time.time(); got = hear(x.astype(np.float32)); t = time.time() - t; a, b = plain(text), plain(got)
    return room, wrong(a, b), wrong(a.split(), b.split()), t / (len(x) / SR), text, got


if __name__ == '__main__':
    jobs = [(r, k) for k in ROOMS for r in rows()]; sys.argv[1:] = ['x', 'x', 'x', 'x']
    load()  # a missing model ends it here, not in every worker
    with Pool(int(os.environ.get('JOBS', 4)), load) as p: res = p.map(one, jobs, 1)
    print(f"{NAME:28}{'letters':>9}{'words':>8}{'work':>8}")
    for k in ROOMS:
        q = [r for r in res if r[0] == k]; print(f"{k[0]} {k[1]} dB, room {k[2]}".ljust(28) + f"{100 * np.mean([r[1] for r in q]):9.0f}{100 * np.mean([r[2] for r in q]):8.0f}{np.mean([r[3] for r in q]):8.2f}")
    for r in res[N * 3:N * 3 + 3]: print('  said ', r[4][:110], '\n  heard', r[5][:110])
