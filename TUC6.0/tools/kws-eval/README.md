# Wake word evaluation

How the on-device "Jarvis" settings (keyword lines, boost, threshold, AGC) were chosen. The same
sherpa-onnx C++ core runs here (Python wheel) and in the app (Android AAR), fed the way the app
feeds it: 100 ms chunks, AGC first. Results are in `../../docs/wake-eval.md`.

```bash
python3 -m venv env && env/bin/pip install sherpa-onnx==2.0.4 piper-tts numpy soundfile
# voices: vits-piper-en_US-amy-low, en_US-ryan-low, en_GB-alan-low from the sherpa-onnx tts-models release
env/bin/python -I make_clips.py <dir with the voices> clips
# model: sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01 from the kws-models release
env/bin/python -I evalkws.py <model dir> clips <model dir>/test_wavs \
  '[["../../app/src/main/assets/kws/keywords.txt", 2.0, 0.05, true]]'
```

Each grid entry is `[keywords file, boost, threshold, agc]`. Every positive clip is played at three
levels (normal, 10x and 30x quieter), clean and with white noise at 12 dB SNR; the negatives
(sentences with sound-alikes: "Java is", "Travis", "Marvin", "harvest", "service"...) are streamed
back to back at two levels to count false wakes.

## A name at any moment, whispers, and whole orders

`scenes.py` measures the app's own Kotlin code, together with the real spotter (`whisper.py` turns the clips into whispers):

```bash
env/bin/python scenes.py <model dir> clips <new dir> make
(cd ../.. && WHISPER_SCENES=<new dir> gradle --no-configuration-cache :core:test --rerun --tests '*WhisperScenes')
env/bin/python scenes.py <model dir> clips <new dir> run      # about two minutes on four cores
```

## Control words, and learning one voice

`control.py` measures "stop", "tigil", "pataas"... said without the name. `teach.py` measures the name said the Filipino way, and what
"Teach it how I say the name" adds; it repeats the rules of `VoiceLesson.kt` in Python and reads the keyword lines from the app.

```bash
env/bin/python control.py <model dir> <dir with the voices> <new dir> make
env/bin/python control.py <model dir> <dir with the voices> <new dir> run <file with keyword lines> '[[2.0, 0.05]]'
env/bin/python teach.py <model dir> <dir with the voices> <new dir> make
env/bin/python teach.py <model dir> <dir with the voices> <new dir> run clips      # about five minutes on four cores
```

A keyword line with a piece that is not in the model's vocabulary ends the whole process inside the native code. Both scripts, and
the app, check the pieces first.

## The recognizer on the phone, and the detector of its own

`ears.py` compares open recognizers on quiet and whispered Filipino. `net_make.py`, `net_train.py` and `net_test.py` make, train and test the
small detector of the name in `core/wake/NameNet.kt`. Voices: vits-piper-en_US-libritts_r-medium, en_GB-vctk-medium, es_ES-davefx-medium,
es_ES-sharvard-medium and es_MX-claude-high from the tts-models release; talk without the name: FLEURS (`fil_ph`, `en_us`). Every
13th speaker is kept out of the training, and so are the three voices of the other measurements.

```bash
env/bin/python ears.py <dir with the recognizers> <fleurs>/fil_ph omni 8
env/bin/python net_make.py <dir with the voices> clips 0 4      # and 1 4, 2 4, 3 4 beside it
env/bin/python net_train.py clips <fleurs> work feats 0 4       # the same four parts
env/bin/python net_train.py clips <fleurs> work train 6000      # needs jax and optax; writes work/jarvis.bin
env/bin/python net_test.py <model dir> clips <new dir of teach.py> <fleurs>/fil_ph work [<real whispers>]
```

`RealEarTest` in the app runs the phone's code with the real recognizer on a computer: set `EAR_DIR`, `EAR_WAVS` and the path of sherpa-onnx's desktop JNI
library. `EAR_REAL=1` makes `EarFilesTest` fetch the 292 MB from GitHub the way the phone does.

## A soft voice

`quiet.py` makes soft voices and whispers in rooms, among real noises if ESC-50 is there (CC BY-NC: for measuring only); `QuietScenesTest` tells whether the app notices them.
`orders.py` has both on-phone ears write down whole orders; `OrdersHeardTest` tells what TUC would do with those words.

```bash
env/bin/python quiet.py <fleurs>/fil_ph <new dir> [<ESC-50>]
(cd ../.. && QUIET_SCENES=<new dir> gradle --no-configuration-cache -i :core:test --rerun --tests '*QuietScenesTest')
env/bin/python orders.py <dir with the voices> <dir with the recognizers> orders.json      # about three minutes on four cores
(cd ../.. && ORDERS_HEARD=orders.json gradle --no-configuration-cache -i :core:test --rerun --tests '*OrdersHeardTest')
```

`RealEarTest` runs the quick ear too: `QUICK_DIR` is its unpacked folder, and `_JAVA_OPTIONS=-Djava.library.path=<the desktop JNI library's folder>` finds the library.
