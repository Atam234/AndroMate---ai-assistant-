import sys, os, json, numpy as np, soundfile as sf
from piper_tts import PiperVoice, SynthesisConfig
TTS = sys.argv[1]; OUT = sys.argv[2]
os.makedirs(OUT, exist_ok=True)
voices = sorted(d for d in os.listdir(TTS) if d.startswith('vits-piper'))
pos = ["Jarvis.", "Jarvis!", "Jarvis?", "Hey Jarvis.", "Jarvis, open YouTube.", "Jarvis, ituro ang Play Store.",
       "Jarvis, buksan mo ang camera.", "Okay Jarvis.", "Jarbis.", "Jarbis, ituro mo.", "Jarvis, Jarvis."]
neg = ["Open YouTube and play some music.", "The service was great at the harvest festival.",
       "Java is a programming language.", "Travis went to the market.", "Marvin is my friend.",
       "Put the jars on the shelf.", "Buksan mo ang camera at kunan ng litrato.", "Saan ang Play Store?",
       "I'm going to the office at nine.", "Charles will arrive this evening.", "Her voice was very soft.",
       "Paki-ayos naman ng settings ko.", "Garbage is collected on Thursday.", "Davis and Harris are brothers.",
       "Turn on the Wi-Fi please.", "Ano ang oras ngayon?", "The car is parked outside.", "Service charge included."]
meta = []
def resample(x, sr):
    if sr == 16000: return x
    n = int(len(x) * 16000 / sr)
    return np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
for v in voices:
    d = os.path.join(TTS, v); onnx = [f for f in os.listdir(d) if f.endswith('.onnx')][0]
    tts = PiperVoice.load(os.path.join(d, onnx))
    for kind, texts in (('pos', pos), ('neg', neg)):
        for i, t in enumerate(texts):
            for sp in (0.85, 1.0, 1.2):
                cs = list(tts.synthesize(t, SynthesisConfig(length_scale=1.0/sp)))
                raw = b''.join(c.audio_int16_bytes for c in cs)
                x = resample(np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0, cs[0].sample_rate)
                name = f"{kind}_{v.split('-')[3]}_{i}_{sp}.wav"
                sf.write(os.path.join(OUT, name), x, 16000)
                meta.append({'file': name, 'kind': kind, 'text': t, 'voice': v, 'speed': sp})
json.dump(meta, open(os.path.join(OUT, 'meta.json'), 'w'), indent=0)
print(len(meta), 'clips')
