"""Whole orders, said softly or whispered, written down by both on-phone ears. Then OrdersHeardTest (core) tells what TUC would DO with the words.

  orders.py VOICES ASR OUT.json     then: ORDERS_HEARD=OUT.json ./gradlew -p core test --tests '*OrdersHeardTest' -i

English orders by British speakers of VCTK, Tagalog ones read out by Spanish, Mexican and Indonesian voices from IPA: made voices, made whispers (whisper.py), made rooms.
ASR: the folder with both unpacked models of sherpa-onnx.
"""
import json, os, sys
from multiprocessing import Pool
import numpy as np
VOICES, ASR, OUT = sys.argv[1:4]
sys.argv = ['x', VOICES, '.']; import net_make as g
sys.argv = ['x'] * 5; import lift as l, whisper as w
EN = ['open youtube', 'open facebook', 'scroll down', 'scroll up', 'stop', 'go back', 'go home', 'turn on the flashlight', 'turn off the wifi', 'turn on bluetooth', 'volume up', 'volume down', 'take a screenshot',
      'open the camera', 'open play store', 'what time is it', 'pause', 'next', 'open settings', 'lock the screen', 'show me the google', 'read this', 'open messenger', 'mute']
TL = [('buksan ang YouTube', 'buksan ang yutub'), ('buksan ang Facebook', 'buksan ang peysbuk'), ('mag-scroll ka pababa', 'magiskrol ka pababa'), ('i-scroll mo pataas', 'iskrol mo pataas'), ('tumigil ka', 'tumigil ka'), ('bumalik ka', 'bumalik ka'),
      ('i-on ang flashlight', 'i on ang plaslayt'), ('patayin ang wifi', 'patayin ang waypay'), ('i-on ang bluetooth', 'i on ang blutut'), ('lakasan ang volume', 'lakasan ang bolyum'), ('hinaan ang volume', 'hinaan ang bolyum'), ('mag-screenshot ka', 'magiskrinsyat ka'),
      ('buksan ang camera', 'buksan ang kamera'), ('buksan ang Play Store', 'buksan ang pley istor'), ('anong oras na', 'anong oras na'), ('buksan ang settings', 'buksan ang setings'), ('ituro ang Google', 'ituro ang gugel'), ('basahin mo ito', 'basahin mo ito'),
      ('buksan ang Messenger', 'buksan ang mesendyer'), ('tawagan si nanay', 'tawagan si nanay'), ('buksan ang live', 'buksan ang layb'), ('isara ang Facebook', 'isara ang peysbuk'), ('pumunta sa home', 'pumunta sa hom'), ('nasaan ang basurahan', 'nasaan ang basurahan')]
KINDS = [('voice', 50, 30, -5), ('voice', 42, 30, -5), ('whisper', 48, 30, -5)]


def load():
    global O, F
    import sherpa_onnx as s
    d = f'{ASR}/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12'; d = d + '.dl/' + d.split('/')[-1] if os.path.isdir(d + '.dl') else d
    O = s.OfflineRecognizer.from_omnilingual_asr_ctc(model=f'{d}/model.int8.onnx', tokens=f'{d}/tokens.txt', num_threads=1)
    d = f'{ASR}/sherpa-onnx-nemo-streaming-fast-conformer-transducer-en-480ms-int8'; d = d + '.dl/' + d.split('/')[-1] if os.path.isdir(d + '.dl') else d
    F = s.OnlineRecognizer.from_transducer(tokens=f'{d}/tokens.txt', encoder=f'{d}/encoder.int8.onnx', decoder=f'{d}/decoder.int8.onnx', joiner=f'{d}/joiner.int8.onnx', num_threads=1)


def one(j):
    c, k, seed, lang, text = j
    if k[0] == 'whisper': c = w.whisper(c, seed)
    x, a, b = w.scene(c, *k[1:], np.random.default_rng(seed), pre=.9, post=.4); y = l.lift(x[int(max(0, a - .5) * 16000):], l.most_new(l.room_db(x))).astype(np.float32); z = np.zeros(16000, np.float32)
    s = O.create_stream(); s.accept_waveform(16000, np.concatenate([z, y, z])); O.decode_stream(s); omni = s.result.text
    s = F.create_stream(); s.accept_waveform(16000, np.concatenate([y, z])); s.input_finished()
    while F.is_ready(s): F.decode_stream(s)
    return dict(lang=lang, kind=' '.join(map(str, k[:3])), said=text, omni=omni, fast=F.get_result(s))


if __name__ == '__main__':
    from piper_tts import PiperVoice
    def tts(v): d = f'{VOICES}/{v}'; return PiperVoice.load(f"{d}/{[f for f in os.listdir(d) if f.endswith('.onnx')][0]}")
    J = []; v = tts('vits-piper-en_GB-vctk-medium')
    for i, t in enumerate(EN): J += [(g.say(v, t + '.', sid, 1.0), k, 100 * i + sid, 'en', t) for sid in (3, 40, 77) for k in KINDS]
    for n, name in enumerate(('vits-piper-es_MX-claude-high', 'vits-piper-id_ID-news_tts-medium', 'vits-piper-es_ES-davefx-medium')):
        v = tts(name)
        for i, (t, p) in enumerate(TL): c = g.say(v, g.ipa(p), None, 1.0); J += [(c, k, 100 * i + n, 'tl', t) for k in KINDS]
    with Pool(4, load) as p: json.dump(p.map(one, J, 4), open(OUT, 'w'), ensure_ascii=False, indent=0)
    print(len(J), 'orders')
