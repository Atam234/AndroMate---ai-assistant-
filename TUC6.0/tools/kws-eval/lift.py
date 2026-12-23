"""What a speech model gets of a quiet order: lifted the way the app does it, before and after 7.5.0.

  lift.py MODEL VOICES OUT make | run

Orders in English and (as IPA) in Tagalog, said quietly or whispered, with what happens around a real phone: a rumble (a table,
a bus), a tap on the case just before, a voice that sinks at the end. Measured: how loud the last word arrives, and how many
letters a small English recognizer gets wrong (it is no Gemini; only the difference between two ways of lifting counts).
"""
import json, os, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
from scipy.signal import butter, lfilter
import whisper as w
MODEL, VOICES, OUT, WHAT = sys.argv[1:5]
SR = 16000
SAY = ['Open live.', 'Open the camera.', 'Turn on the light.', 'Scroll up.', 'Call my mother.', 'Play some music.', 'What time is it?', 'Open YouTube.', 'Turn off the alarm.', 'Read this page.', 'Close the browser.', 'Send a message.']
CASES = ['plain', 'rumble', 'tap', 'sinks']
KINDS = [('voice', 50, 30, -5), ('voice', 45, 30, -5), ('voice', 50, 40, -3), ('whisper', 50, 30, -5)]
WAYS = [('live old', lambda x, db: agc(x, most_old(db))), ('live new', lambda x, db: lift(x, most_new(db))), ('whole old', lambda x, db: peak(x)), ('whole new', lambda x, db: peak(lift(x, most_new(db))))]


def make(voice):
    from piper import PiperVoice, SynthesisConfig
    d = f'{VOICES}/{voice}'; tts = PiperVoice.load(f"{d}/{[f for f in os.listdir(d) if f.endswith('.onnx')][0]}"); meta = []
    for i, t in enumerate(SAY):
        cs = list(tts.synthesize(t, SynthesisConfig(length_scale=1.0))); x = np.concatenate([c.audio_int16_array for c in cs]) / 32768
        n = int(len(x) * SR / cs[0].sample_rate); x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
        loud = np.flatnonzero(np.abs(x) > .02 * np.abs(x).max()); x = x[max(0, loud[0] - 400):loud[-1] + 800]
        f = f"{voice.split('-')[3]}_{i}.wav"; sf.write(f'{OUT}/{f}', x, SR); meta.append(dict(file=f, text=t.strip('.?').upper(), seed=len(meta)))
    return meta


def room_db(x):
    b, a = butter(2, 500 / 8000, 'high'); y = lfilter(b, a, x)[:SR // 2]; return 20 * np.log10(np.sqrt((y ** 2).mean()) + 1e-9)


def most_old(db): return min(150, max(12, 10 ** ((-50 - db) / 20)))
def most_new(db): return min(150, max(12, 10 ** ((-42 - db) / 20)))


def agc(x, most):
    """Up to 7.4.0, words written while you speak: by the peak, falling back slowly."""
    env, g, out = 0., 1., np.empty_like(x)
    for i in range(0, len(x), 160):
        b = x[i:i + 160]; p = float(np.abs(b).max()); env = p if p > env else env * .99
        want = min(most, max(1., .35 / max(env, 3e-4))); g = want if want < g else g + (want - g) * .05
        out[i:i + 160] = np.clip(b * g, -1, 1)
    return out


def peak(x):
    """The whole recording: one gain, by its loudest moment."""
    return np.clip(x * min(150, max(1., .6 / max(np.abs(x).max(), 1e-6))), -1, 1)


def lift(x, most, target=.18, release=.97, rise=.12, hz=100):
    """7.5.0 (core/hear/Lift.kt): without the rumble, by how loud the voice is and not by a knock, and soon up again when it sinks."""
    b, a = butter(2, hz / 8000, 'high'); x = lfilter(b, a, x).astype(np.float32)
    env, g, last, out = 0., None, [0., 0.], np.empty_like(x)
    for i in range(0, len(x), 160):
        q = x[i:i + 160]; r = float(np.sqrt((q ** 2).mean())); steady = min(r, *last); last = [last[1], r]
        env = steady if steady > env else env * release + steady * (1 - release)
        want = min(most, max(1., target / max(env, 1e-5))); g = want if g is None or want < g else g + (want - g) * rise
        y = q * g; m = np.abs(y); out[i:i + 160] = np.where(m > .7, np.sign(y) * (.7 + .3 * np.tanh((m - .7) / .3)), y)
    return out


def scene(m, kind, case):
    how, spl, dba, slope = kind; rng = np.random.default_rng(m['seed']); c = sf.read(f"{OUT}/{m['file']}", dtype='float32')[0]
    if how == 'whisper': c = w.whisper(c, m['seed'])
    if case == 'sinks': c = c * np.interp(np.arange(len(c)), [0, len(c) * .4, len(c)], [2.5, 1, .25]).astype(np.float32)
    x, a, b = w.scene(c, spl, dba, slope, rng, pre=.8, post=.9); x = x.copy()
    if case == 'rumble': t = np.arange(len(x)) / SR; x += (.012 * np.sin(2 * np.pi * 55 * t) + .006 * np.sin(2 * np.pi * 38 * t + 1)).astype(np.float32)
    if case == 'tap': i = int((a - .12) * SR); n = 320; x[i:i + n] += (.35 * rng.normal(0, 1, n) * np.exp(-np.arange(n) / 60)).astype(np.float32)
    return w.as_phone(x), a, b


def letters(a, b):
    a, b = a.replace(' ', ''), b.replace(' ', ''); d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1): p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return min(1., d[-1] / len(a))


def load():
    global R
    import sherpa_onnx
    f = lambda k: f"{MODEL}/{[n for n in sorted(os.listdir(MODEL)) if n.startswith(k) and n.endswith('.onnx') and 'int8' not in n][0]}"
    R = sherpa_onnx.OnlineRecognizer.from_transducer(tokens=f'{MODEL}/tokens.txt', encoder=f('encoder'), decoder=f('decoder'), joiner=f('joiner'), num_threads=1, decoding_method='modified_beam_search', max_active_paths=4)


def hear(x):
    s = R.create_stream(); s.accept_waveform(SR, np.concatenate([x, np.zeros(SR // 2, np.float32)])); s.input_finished()
    while R.is_ready(s): R.decode_stream(s)
    return R.get_result(s).upper()


def one(job):
    m, kind, case = job; x, a, b = scene(m, kind, case); db = room_db(x); from_ = int((a - .5) * SR); x = x[from_:]
    end = slice(int((b - a + .5 - .35) * SR), int((b - a + .5) * SR)); hp = butter(2, 300 / 8000, 'high'); r = {}
    for k, f in WAYS:
        y = f(x, db); z = lfilter(*hp, y)[end]; r[k] = (20 * np.log10(np.sqrt((z ** 2).mean()) + 1e-9), letters(m['text'], hear(y)))
    return kind, case, r


if __name__ == '__main__':
    if WHAT == 'make':
        with Pool(3) as p: json.dump([m for v in p.map(make, sorted(os.listdir(VOICES))) for m in v], open(f'{OUT}/lift.json', 'w'))
    else:
        meta = json.load(open(f'{OUT}/lift.json')); jobs = [(m, k, c) for k in KINDS for c in CASES for m in meta]
        with Pool(4, load) as p: res = p.map(one, jobs, 4)
        names = [k for k, _ in WAYS]
        print(f"{'':30}{'last word, dB':>40}{'letters wrong, %':>40}\n{'':30}" + ''.join(f'{k:>10}' for k in names) * 2)
        def row(name, q): print(name.ljust(30) + ''.join(f"{np.mean([r[n][0] for r in q]):10.0f}" for n in names) + ''.join(f"{100 * np.mean([r[n][1] for r in q]):10.0f}" for n in names))
        for k in KINDS:
            for c in CASES: row(f"{k[0]} {k[1]} dB, room {k[2]}, {c}", [r for a, b, r in res if a == k and b == c])
        row('all', [r for _, _, r in res])
