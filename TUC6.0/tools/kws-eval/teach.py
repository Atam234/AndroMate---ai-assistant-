"""Does it help when TUC learns how one person says a word? Three takes are written down by the model itself, and
those spellings become keyword lines of that person. Then six other takes of the same voice, and talk without the word.

  teach.py MODEL VOICES OUT make | run
"""
import collections, json, os, re, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
sys.argv += ['run'] if len(sys.argv) < 5 else []
import control as c, whisper as w
OUT = c.OUT + '/teach'
# As people here say it: the r is tapped, v is b or v, the j is dy.
WORDS = {'jarvis': ['Jarvis.', '[[dʒˈaɾvis]]', '[[dʒˈaɾbis]]', '[[djˈaɾbis]]']}
HERE = os.path.dirname(os.path.abspath(__file__)); CORE = f'{HERE}/../../core/src/main/kotlin/com/tuc6/core/wake'
JARVIS = [l.split(' @')[0].strip() for l in open(f'{HERE}/../../app/src/main/assets/kws/keywords.txt', encoding='utf8') if l.strip()]
WHISPERED = re.findall(r'"([^"]+)"', open(f'{CORE}/WakeWords.kt', encoding='utf8').read().split('JARVIS_WHISPERED = listOf(')[1].split(')')[0])
ORDINARY = set(re.findall(r'"([A-Z_]+)"', open(f'{CORE}/VoiceLesson.kt', encoding='utf8').read().split('ORDINARY = setOf(')[1]))
TAKES, TESTS = (.9, 1.0, 1.15), (.85, .95, 1.05, 1.1, 1.2, 1.25)
KINDS = [('voice', 52, 40, -3), ('whisper', 47, 30, -5)]


def make(voice):
    from piper_tts import PiperVoice, SynthesisConfig
    d = f'{c.VOICES}/{voice}'; tts = PiperVoice.load(f"{d}/{[f for f in os.listdir(d) if f.endswith('.onnx')][0]}"); meta = []
    for word, says in WORDS.items():
        for i, t in enumerate(says):
            for part, speeds in (('take', TAKES), ('test', TESTS)):
                for sp in speeds:
                    cs = list(tts.synthesize(t, SynthesisConfig(length_scale=1 / sp))); x = np.concatenate([q.audio_int16_array for q in cs]) / 32768
                    n = int(len(x) * c.SR / cs[0].sample_rate); x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
                    loud = np.flatnonzero(np.abs(x) > .02 * np.abs(x).max()); x = x[max(0, loud[0] - 400):loud[-1] + 800]
                    f = f"{word}_{voice.split('-')[3]}_{i}_{part}_{sp}.wav"; sf.write(f'{OUT}/{f}', x, c.SR); meta.append(dict(file='teach/' + f, word=word, who=f'{voice}/{i}', part=part))
    return meta


FOLD = [(r'PH', 'F'), (r'CH|J|DY|Y', 'S'), (r'[BV]', 'P'), (r'F', 'P'), (r'D', 'T'), (r'[GCQ]', 'K'), (r'Z', 'S'), (r'[EY]', 'I'), (r'[OU]', 'U'), (r'(.)\1+', r'\1')]


def like(a, b):
    """Kotlin's Sound.likeness, nearly."""
    for r, t in FOLD: a, b = re.sub(r, t, a), re.sub(r, t, b)
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1): p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return 1 - d[-1] / max(len(a), len(b), 1)


def load():
    global R, K, KNOWN
    import sherpa_onnx
    KNOWN = {l.rsplit(' ', 1)[0] for l in open(f'{c.MODEL}/tokens.txt', encoding='utf8')}
    R = sherpa_onnx.OnlineRecognizer.from_transducer(**c.files(), num_threads=1, decoding_method='modified_beam_search', max_active_paths=4)
    f = f'{OUT}/never{os.getpid()}.txt'; open(f, 'w').write('▁QU IT E ▁QU IT E ▁QU IT E ▁QU IT E @NO') # keywords come with each stream
    K = sherpa_onnx.KeywordSpotter(**c.files(), num_threads=1, max_active_paths=4, keywords_file=f, keywords_score=2.0, keywords_threshold=.05, num_trailing_blanks=1, provider='cpu')


def write(x):
    s = R.create_stream(); s.accept_waveform(c.SR, x); s.input_finished()
    while R.is_ready(s): R.decode_stream(s)
    return [q.replace(' ', '▁', 1) if q.startswith(' ') else q for q in R.tokens(s)]


def fires(lines, x):
    s = K.create_stream('/'.join(lines)); n = 0
    for i in range(0, len(x) - c.CH + 1, c.CH):
        s.accept_waveform(c.SR, x[i:i + c.CH])
        while K.is_ready(s):
            K.decode_stream(s)
            if K.get_result(s): n += 1; K.reset_stream(s)
    return n


def lesson(takes, whisper, built):
    """VoiceLesson.versions and VoiceLesson.pick."""
    seen = collections.Counter()
    for j, m in enumerate(takes):
        x = sf.read(f"{c.OUT}/{m['file']}", dtype='float32')[0]; x = w.whisper(x, m['seed']) if whisper else x
        for v in range(10):
            r = np.random.default_rng(100 * j + v); rec = w.scene(x, 47 if whisper else 60, 30, -5, np.random.default_rng(j), pre=.5, post=.5)[0]
            if v:
                n = int(len(rec) / (1, .94, 1.06)[v % 3]); rec = np.interp(np.linspace(0, len(rec) - 1, n), np.arange(len(rec)), rec)
                rec = np.concatenate([np.zeros(int(r.integers(0, 5) * 640)), rec]); rec = rec + w.room(len(rec), (32, 36, 40)[v % 3], -4, r)
            seen[' '.join(write(c.lift(rec.astype(np.float32), 150)))] += 1
    word = lambda l: l.replace(' ', '').replace("'", '').lstrip('▁').replace('▁', '_')
    ok = [l for l, n in seen.most_common() if n >= 2 and 2 <= len(l.split()) <= 9 and all(q in KNOWN for q in l.split()) and (whisper or word(l) not in ORDINARY) and like(word(l).replace('_', ''), 'JARVIS') >= .5 and l not in built]
    return ok[:12 if whisper else 6]


def person(a):
    """One voice and one way to say the name: heard as it is, and after the lesson."""
    meta, who, kind = a; mine = [m for m in meta if m['who'] == who]; whisper = kind[0] == 'whisper'; built = JARVIS + (WHISPERED if whisper else [])
    sets = {'7.2.0': JARVIS[:4] + built[len(JARVIS):], '7.3.0': built, 'after the lesson': built + lesson([m for m in mine if m['part'] == 'take'], whisper, built)}
    test = [c.scene(m, kind) for m in mine if m['part'] == 'test']
    return who, kind, {k: (sum(fires(l, x) > 0 for x in test), len(test), sum(fires(l, x) for x in TALK[whisper])) for k, l in sets.items()}


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    if c.WHAT == 'make':
        with Pool(3) as p: meta = sum(p.map(make, sorted(d for d in os.listdir(c.VOICES) if d.startswith('vits-piper'))), [])
        for i, m in enumerate(meta): m['seed'] = 5000 + i
        json.dump(meta, open(f'{OUT}/meta.json', 'w')); print(len(meta), 'clips'); sys.exit()
    meta = [m for m in json.load(open(f'{OUT}/meta.json')) if m['word'] == 'jarvis']; talk = [m for m in json.load(open(f'{c.OUT}/meta.json')) if m['tag'] == 'talk'][::6]
    TALK = [[c.scene(m, r) for m in talk] for r in (c.ROOMS[0], c.ROOMS[2])]
    if len(sys.argv) > 5: # clips of make_clips.py: sentences full of sound-alikes
        for i, m in enumerate([m for m in json.load(open(f'{sys.argv[5]}/meta.json')) if m['kind'] == 'neg' and m['speed'] == 1.0][::2]):
            x = sf.read(f"{sys.argv[5]}/{m['file']}", dtype='float32')[0]
            for k in (0, 1): TALK[k].append(c.lift(w.scene(w.whisper(x, i) if k else x, (60, 50)[k], 30, -5, np.random.default_rng(i), pre=.5, post=.6)[0], 150))
    mins = sum(map(len, TALK[0])) / c.SR / 60; n = {}
    with Pool(4, load) as p:
        for who, k, o in p.imap_unordered(person, [(meta, who, k) for who in sorted({m['who'] for m in meta}) for k in KINDS]):
            for s, (hit, of, wrong) in o.items():
                for g in (('English j-r-v' if who.endswith('/0') else 'Filipino r'), ): a = n.setdefault((k[0], g, s), [0, 0, 0, 0]); a[0] += hit; a[1] += of; a[2] += wrong; a[3] += 1
    for k, a in sorted(n.items()): print(f'{k[0]:8} {k[1]:14} {k[2]:17} {a[0]}/{a[1]} | wrongly {a[2] / a[3]:.1f} times in {mins:.1f} min')
