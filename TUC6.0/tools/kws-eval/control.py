"""Words that steer what TUC is doing ("stop", "tigil", "pataas"), heard on the phone without the name first.

  control.py MODEL VOICES OUT make     speaks the words, and talk without them, as clips
  control.py MODEL VOICES OUT spell    how the model writes each word down, spoken and whispered
  control.py MODEL VOICES OUT run      how often each keyword line hears its word, and hears it wrongly

The Tagalog words are given to the English voices as IPA, so they are said the Tagalog way.
"""
import collections, json, os, sys
from multiprocessing import Pool
import numpy as np, soundfile as sf
import whisper as w

MODEL, VOICES, OUT, WHAT = sys.argv[1:5]
SR, CH = 16000, 1600
HERE = os.path.dirname(os.path.abspath(__file__))
SAY = {
    'stop': ['Stop.', 'Stop it.', 'Stop!', '[[ɪstˈɑp]]', '[[stˈɑp nˈa]]'],
    'tigil': ['[[tˈiɡil]]', '[[tˈiɡil nˈa]]', '[[itˈiɡil mˈo]]'],
    'tamana': ['[[tˈama nˈa]]', '[[tˈama nˈa jˈan]]'],
    'hinto': ['[[hintˈo]]', '[[hintˈo nˈa]]'],
    'up': ['Scroll up.', '[[patɐˈas]]', '[[ɪskɹˈol patɐˈas]]', '[[ɪskɹˈol mˈo patɐˈas]]'],
    'down': ['Scroll down.', '[[pabɐbˈa]]', '[[ɪskɹˈol pabɐbˈa]]', '[[ɪskɹˈol mˈo pabɐbˈa]]'],
}
TALK = [
    'I went to the shop at the top of the hill to buy a new laptop.', 'The bus stopped for a while and then it went on.', 'It is hot today, so step inside the store.',
    'My mom and dad are from Manila and they like bananas.', 'The tiger is asleep under the big tree.', 'She put the papaya on the table with the pasta.', 'Welcome back to my channel, today we are cooking adobo.',
    'He got a job at the airport last summer.', 'Add a cup of sugar, two eggs and a little butter.', 'This phone has a very good camera and a big battery.', 'What a game, he takes the shot and scores.', 'Pop the hood and check the oil.',
    '[[maɡandˈaŋ uˈmaɡa sa iɲˈoŋ lahˈat]]', '[[ɐnˈo ˈaŋ ulˈam nˈatin mamajˈa]]', '[[pumˈunta kˈami sa palˈeŋke kahˈapon]]', '[[masarˈap ˈaŋ lˈuto ni nˈanaj]]', '[[tˈama ˈaŋ saɡˈot mo]]', '[[mataˈas ˈaŋ presjˈo nɡ bˈiɡas]]', '[[ˈaŋ bˈaba nɡ bˈahaj nˈila]]', '[[hindˈi ko ˈalam kuŋ saˈan sja naɡpˈunta]]',
]
ROOMS = [('voice', 62, 30, -5), ('voice', 55, 40, -3), ('whisper', 50, 30, -5)]


def make(voice):
    from piper import PiperVoice, SynthesisConfig
    d = f'{VOICES}/{voice}'; tts = PiperVoice.load(f"{d}/{[f for f in os.listdir(d) if f.endswith('.onnx')][0]}"); meta = []
    for tag, texts in [*SAY.items(), ('talk', TALK)]:
        for i, t in enumerate(texts):
            for sp in ((.85, 1.0, 1.2) if tag != 'talk' else (.95, 1.15)):
                cs = list(tts.synthesize(t, SynthesisConfig(length_scale=1 / sp))); x = np.concatenate([c.audio_int16_array for c in cs]) / 32768
                n = int(len(x) * SR / cs[0].sample_rate); x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
                loud = np.flatnonzero(np.abs(x) > .02 * np.abs(x).max()); x = x[max(0, loud[0] - 400):loud[-1] + 800]
                f = f"{tag}_{voice.split('-')[3]}_{i}_{sp}.wav"; sf.write(f'{OUT}/{f}', x, SR); meta.append(dict(file=f, tag=tag, text=t, seed=len(meta)))
    return meta


def lift(x, most):
    """The app's Agc."""
    env, gain, out = 0., 1., np.empty_like(x)
    for i in range(0, len(x), 160):
        b = x[i:i + 160]; peak = float(np.abs(b).max()); env = peak if peak > env else env * .99
        want = max(1., min(most, .35 / max(env, 1e-4))); gain = want if want < gain else gain + (want - gain) * .05
        out[i:i + 160] = np.clip(b * gain, -1, 1)
    return out


def scene(m, room, pre=.5, post=.9):
    kind, spl, dba, slope = room; c = sf.read(f"{OUT}/{m['file']}", dtype='float32')[0]
    if kind == 'whisper': c = w.whisper(c, m['seed'])
    return lift(w.scene(c, spl, dba, slope, np.random.default_rng(m['seed']), pre=pre, post=post)[0], 150)


def files():
    f = sorted(os.listdir(MODEL)); pick = lambda k: f"{MODEL}/{[x for x in f if x.startswith(k) and 'int8' in x and 'chunk-16-left-64' in x][0]}"
    return dict(tokens=f'{MODEL}/tokens.txt', encoder=pick('encoder'), decoder=pick('decoder'), joiner=pick('joiner'))


def spell(a):
    import sherpa_onnx
    global R
    if 'R' not in globals(): R = sherpa_onnx.OnlineRecognizer.from_transducer(**files(), num_threads=1, decoding_method='modified_beam_search', max_active_paths=4)
    m, room = a; s = R.create_stream(); s.accept_waveform(SR, scene(m, room)); s.input_finished()
    while R.is_ready(s): R.decode_stream(s)
    return m['tag'], room[0], ' '.join(R.tokens(s))


def listen(a):
    import sherpa_onnx
    global K
    m, room, lines, boost, thr = a; key = (lines, boost, thr)
    if 'K' not in globals(): K = {}
    if key not in K:
        f = f'{OUT}/kw{os.getpid()}.txt'; open(f, 'w').write(lines); K[key] = sherpa_onnx.KeywordSpotter(**files(), num_threads=1, max_active_paths=4, keywords_file=f, keywords_score=boost, keywords_threshold=thr, num_trailing_blanks=1, provider='cpu')
    k = K[key]; s = k.create_stream(); got = []; x = scene(m, room)
    for i in range(0, len(x) - CH + 1, CH):
        s.accept_waveform(SR, x[i:i + CH])
        while k.is_ready(s):
            k.decode_stream(s); r = k.get_result(s)
            if r: got.append(r); k.reset_stream(s)
    return m['tag'], m['text'], room, got, len(x) / SR / 60


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    if WHAT == 'make':
        with Pool(3) as p: meta = sum(p.map(make, sorted(d for d in os.listdir(VOICES) if d.startswith('vits-piper'))), [])
        for i, m in enumerate(meta): m['seed'] = i
        json.dump(meta, open(f'{OUT}/meta.json', 'w')); print(len(meta), 'clips')
        sys.exit()
    meta = json.load(open(f'{OUT}/meta.json'))
    with Pool(4) as p:
        if WHAT == 'spell':
            seen = collections.defaultdict(collections.Counter)
            for tag, kind, tok in p.imap_unordered(spell, [(m, r) for m in meta if m['tag'] != 'talk' for r in (ROOMS[0], ROOMS[2])], 8): seen[tag, kind][tok] += 1
            for k in sorted(seen): print(k, seen[k].most_common(14))
        else:
            lines = open(sys.argv[5]).read()
            known = {l.rsplit(' ', 1)[0] for l in open(f'{MODEL}/tokens.txt', encoding='utf8')}
            bad = [l for l in lines.strip().split('\n') if any(t not in known for t in l.split() if t[0] != '@')]
            if bad: sys.exit(f'not in the vocabulary, the spotter would end the process: {bad}')
            for boost, thr in json.loads(sys.argv[6]):
                hit = collections.defaultdict(lambda: [0, 0]); wrong = collections.Counter(); minutes = 0
                for tag, text, room, got, mins in p.imap_unordered(listen, [(m, r, lines, boost, thr) for m in meta for r in (ROOMS if m['tag'] != 'talk' else ROOMS[:1])], 8):
                    tags = {g.rstrip('0123456789').lower() for g in got}
                    if tag == 'talk': minutes += mins; wrong.update(got); continue
                    good = {'up': 'up', 'down': 'down'}.get(tag, 'stop'); h = hit[tag, f'{room[0]}{room[1]}']; h[0] += good in tags; h[1] += 1
                    for t in tags - {good}: wrong[f'{tag}->{t}'] += 1
                print(f'boost {boost} threshold {thr}:', {f'{a} {b}': f'{h}/{n}' for (a, b), (h, n) in sorted(hit.items())}, '| wrong:', dict(wrong), f'in {minutes:.0f} min of talk')
