"""Clips to train the name detector on (net_train.py): "Jarvis", and talk without it, in some 1,000 synthetic voices.

  net_make.py VOICES OUT [PART OF]     VOICES: piper voices (libritts_r and vctk have many speakers in one)

The voices of the measurements (alan, amy, ryan) are not among them. Tagalog is given to the voices as IPA.
"""
import json, os, random, re, sys
import numpy as np, soundfile as sf
VOICES, OUT = sys.argv[1:3]; PART, OF = (int(sys.argv[3]), int(sys.argv[4])) if len(sys.argv) > 4 else (0, 1)
SR = 16000
NAME = ['Jarvis.', 'Jarvis!', 'Jarvis?', '[[dʒˈaɾvis]]', '[[dʒˈaɾbis]]', '[[djˈaɾbis]]', '[[dʒˈarvis]]', '[[dʒˈɐɾvɪs]]', '[[dʒˈaːɾvis]]', '[[tʃˈaɾvis]]']
ALIKE = ['The service was very nice today.', 'Travis went to the harvest festival.', 'Java is a programming language.', 'Davis is nervous about the job.', 'The jar is full of jam.', 'Charlie visits his aunt.', 'Her voice is soft.', 'Just this once, please.',
         'Jars of olives are on the shelf.', 'Marvin is here.', 'The jaguar is fast.', 'Charge it to my card.', 'John has a new car.', 'The surface is wet.', 'Jealous? Of course not.', 'We are driving to the beach.', 'Garlic is good for this.', 'Sergeant Harris arrived.',
         'Jarred is late again.', 'He carves wood.', 'Purpose matters.', 'Give the dog his dish.', 'Chavez was a singer.', 'Javier is my cousin.', 'Jarring noises woke us.', 'Yard sales are fun.', 'George is a chef.', 'Chart this for me.', 'It hardly ever is.', 'Marbles and jewels.']
TALK = ['What time do you want to eat?', 'I left my phone at the office.', 'Can you send me the file later?', 'The traffic is terrible today.', 'She bought three tickets for the show.', 'Turn left at the next corner.', 'It will rain in the afternoon.', 'My brother plays basketball every day.',
        'Please open the window.', 'I will call you back in five minutes.', 'The price went up again.', 'Where did you put the keys?', 'That movie was too long.', 'Let me think about it first.', 'We need more rice and eggs.', 'Good morning everyone, welcome back.']
TAGALOG = ['jan ka muna sa labas', 'diyaryo ba ang hawak mo', 'serbisyo publiko iyan', 'nasaan ang susi ng bahay', 'kumain ka na ba', 'ang init naman dito', 'sarili mong desisyon iyan', 'diyan lang sa tabi', 'dyip ang sinakyan namin', 'garbisa ang tawag doon', 'magkano ang isda ngayon', 'anong oras na ba',
           'huwag mong kalimutan ang payong', 'bukas na lang tayo mag usap', 'sabi niya darating siya', 'ang ganda ng boses niya', 'dalawang piraso lang', 'may bagyo raw sa linggo', 'binili ko ito sa palengke', 'hindi ko alam kung saan', 'tara kain tayo', 'marbis ang pangalan niya', 'dyablis ang bilis', 'kargahan mo ang cellphone', 'barbis na manika', 'harbis ngayong tag araw']


def ipa(t):
    """Tagalog is written nearly as it is said; the stress goes to the second last vowel."""
    out = []
    for w in t.split():
        for a, b in (('ng', 'ŋ'), ('dy', 'dʒ'), ('diy', 'dʒ'), ('ts', 'tʃ'), ('sy', 'ʃ'), ('siy', 'ʃ'), ('g', 'ɡ'), ('r', 'ɾ'), ('y', 'j'), ('c', 'k')): w = 'naŋ' if w == 'ng' else w.replace(a, b)
        v = [i for i, c in enumerate(w) if c in 'aeiou']
        if v: i = v[-2] if len(v) > 1 else v[0]; w = w[:i] + 'ˈ' + w[i:]
        out.append(w)
    return '[[' + ' '.join(out) + ']]'


def say(tts, t, sid, sp):
    from piper_tts import SynthesisConfig
    cs = list(tts.synthesize(t, SynthesisConfig(length_scale=1 / sp, speaker_id=sid))); x = np.concatenate([c.audio_int16_array for c in cs]) / 32768
    n = int(len(x) * SR / cs[0].sample_rate); x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
    loud = np.flatnonzero(np.abs(x) > .02 * np.abs(x).max())
    return x[max(0, loud[0] - 320):loud[-1] + 480]


if __name__ == '__main__':
    from piper_tts import PiperVoice
    meta = []
    for v in sorted(os.listdir(VOICES)):
        d = f'{VOICES}/{v}'; onnx = f"{d}/{[f for f in os.listdir(d) if f.endswith('.onnx')][0]}"; n = json.load(open(onnx + '.json')).get('num_speakers', 1); tts = PiperVoice.load(onnx)
        english = '-en_' in v; many = 1 if n > 1 else 12
        for sid in range(n):
            if sid % OF != PART and n > 1 or n == 1 and PART != len(v) % OF: continue
            r = random.Random(f'{v}{sid}'); who = f'{v}/{sid}'
            for k in range(many):
                names = [r.choice(NAME[:3]) if english else r.choice(NAME[3:])] + r.sample(NAME[3:], 3)
                jobs = [('name', t) for t in names] + [('talk', r.choice(ALIKE)), ('talk', r.choice(TALK)), ('talk', ipa(r.choice(TAGALOG)))]
                for i, (kind, t) in enumerate(jobs):
                    try: x = say(tts, t, sid if n > 1 else None, r.uniform(.8, 1.35))
                    except Exception as e: print(who, t, e); continue
                    f = f'{v.split("-")[3]}_{sid}_{k}_{i}.wav'; sf.write(f'{OUT}/{f}', x, SR); meta.append(dict(file=f, kind=kind, text=t, who=who))
    json.dump(meta, open(f'{OUT}/meta{PART}.json', 'w')); print(PART, len(meta))
