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
