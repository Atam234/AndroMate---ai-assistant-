# On-device wake word: how it was tested

TUC's own ear (`app/.../wake/KwsEar.kt`) is sherpa-onnx keyword spotting with the 3.3 M-parameter
GigaSpeech zipformer (int8, about 5 MB). It needs no key and no internet. It listens without gaps,
and a software AGC (`core/wake/Agc.kt`) lifts a quiet voice first.

## What was measured

There was no phone to test on, so the settings were chosen on a computer instead. The same
sherpa-onnx core streamed synthetic speech in 100 ms chunks, as the app does
(`tools/kws-eval/`). The speech came from three English TTS voices (two American, one British) at
three speeds.

- **Positive clips (99):** "Jarvis", "Jarvis!", "Hey Jarvis", "Okay Jarvis", "Jarvis, ituro ang Play
  Store", "Jarvis, buksan mo ang camera", "Jarbis", and others. Each was played at three loudness
  levels, clean and with white noise at 12 dB SNR.
- **Negative speech (14 minutes):** sentences full of sound-alikes ("Java is…", "Travis", "Marvin",
  "harvest", "service", "jars", "Davis and Harris"), plus Tagalog sentences. Half of it was played
  10x quieter.

## Results with the shipped setting

The shipped setting is **Mataas**: boost 2.0, threshold 0.05, the four "Jarvis" lines in
`assets/kws/keywords.txt`, AGC on.

| Voice level | clean | white noise, 12 dB SNR |
|---|---|---|
| normal | 89 / 99 | 80 / 99 |
| 10x quieter (-20 dB) | 89 / 99 | 79 / 99 |
| 30x quieter (-30 dB) | 88 / 99 | 81 / 99 |

- **False wakes:** 6 in 14 minutes of deliberately confusable speech, mostly "Java is…" in the
  British voice. The same 6 appeared at every threshold tried, from 0.05 to 0.25.
- **Without the AGC**, a voice 30x quieter was heard 79 / 99 times instead of 88 / 99.
- **Detection time:** median 0.9 s from the start of the clip. That includes the word itself, so
  about 0.3 s after "Jarvis" ends.
- **Variations that did not help:**
  - Adding "Javis" as a keyword brought false wakes up to 20.
  - Raising the boost to 2.5 or 3.0 heard fewer calls, not more.
  - Mababa (boost 1.5, threshold 0.20) heard 471 / 594 calls, against 506 / 594 for Mataas.

## Limits

- Synthetic English voices are not real Filipino voices, so the numbers on a real phone will differ.
- The speech recognizer TUC used before needs Google's service, so it could not be measured the same
  way.
- A phone's microphone, case and room all matter too.

Card 4 in the app shows a live meter of how loud the microphone hears you. It also shows when the
name was last heard, so a missed call can be checked on the phone itself.

## How late the name is reported

With the settings of High, the same 99 clips of the name, each alone and followed at once by other words
(1188 scenes, 1080 heard): the spotter reports the name 0.24 s after its end in the middle case, 0.49 s in
one of ten, 0.62 s at the latest. So the recording of the order (`core/hear/Tape.kt`) starts with the last
0.8 s before the report; with 0.5 s, 79 of the 1080 could have lost the first syllable of an order said in
the same breath.
