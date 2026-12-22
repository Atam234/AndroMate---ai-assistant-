# On-device wake word: how it was tested

TUC's own ear (`app/.../wake/KwsEar.kt`) is sherpa-onnx keyword spotting with the 3.3 M-parameter
GigaSpeech zipformer (int8, about 5 MB). It needs no key and no internet. It listens without gaps,
and a software AGC (`core/wake/Agc.kt`) lifts a quiet voice first.

**Read this first.** The first table below was measured up to 6.3.0 with the name always at the same moment, 1.2 s
into the sound. That hid a fault: in quiet, the spotter starts itself over every 1.6 s, and a name that begins in the
0.3 s around that is lost, however loud. A name said at a random moment was therefore heard less often than the table
says (27 of 33, not 9 of 10). The section [Whispers, and a name at any moment](#whispers-and-a-name-at-any-moment)
has the honest numbers, and what 7.2.0 does about it.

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

## Results with the name always at the same moment (up to 6.3.0)

The setting was **High**: boost 2.0, threshold 0.05, the four "Jarvis" lines in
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
  - Low (boost 1.5, threshold 0.20) heard 471 / 594 calls, against 506 / 594 for High.

## Limits

- Synthetic English voices are not real Filipino voices, so the numbers on a real phone will differ.
- The speech recognizer TUC used before needs Google's service, so it could not be measured the same
  way.
- A phone's microphone, case and room all matter too.

Card 4 in the app shows a live meter of how far your voice rises above the room. It also shows when the
name was last heard, so a missed call can be checked on the phone itself.

## How late the name is reported

With the settings of High, the same 99 clips of the name, each alone and followed at once by other words
(1188 scenes, 1080 heard): the spotter reports the name 0.24 s after its end in the middle case, 0.49 s in
one of ten, 0.62 s at the latest. So the recording of the order (`core/hear/Tape.kt`) starts with the last
0.8 s before the report; with 0.5 s, 79 of the 1080 could have lost the first syllable of an order said in
the same breath.

## Whispers, and a name at any moment

Measured for 7.2.0 with `tools/kws-eval/scenes.py`: the app's own Kotlin code (`SecondLook`, `Whisper`, `Agc`,
`Endpointer`) on the scenes, and the real spotter on what that code hands it. There are no recordings of real
whispers here. `whisper.py` makes them from the same synthetic English voices: the voice is replaced by breath,
with the weaker low tones and slightly higher resonances of a whisper. Loudness is as Android asks of phones
(90 dB SPL is an RMS of 2500). A whisper is about 55 dB close to the mouth, 47 dB at hand's reach and 40 dB at arm's length
or when very soft. "Quiet" is a room of 30 dB(A), "fan" one of 40 dB(A). The name begins at a random moment, in half of the scenes
a little after other talk.

| The name, heard of 33 | up to 7.1.0 | 7.2.0 |
|---|---|---|
| whisper 55 dB, quiet | 26 | 32 |
| whisper 47 dB, quiet | 25 | 31 |
| whisper 40 dB, quiet | 15 | 23 |
| whisper 55 dB, fan | 21 | 30 |
| whisper 47 dB, fan | 13 | 19 |
| voice 60 dB, quiet | 27 | 32 |
| voice 48 dB, fan | 21 | 26 |

| Woken by mistake, in 6 minutes of sentences full of sound-alikes | up to 7.1.0 | 7.2.0 |
|---|---|---|
| said aloud | 2 | 2 |
| whispered | 2 | 8 |

| An order recorded whole, of 69 | up to 7.1.0 | 7.2.0 |
|---|---|---|
| whisper 55 dB, quiet | 23 | 69 |
| whisper 47 dB, quiet | 0 | 68 |
| whisper 40 dB, quiet | 0 | 64 |
| whisper 55 dB, fan | 23 | 66 |
| whisper 47 dB, fan | 0 | 37 |
| voice 60 dB, quiet | 69 | 69 |
| voice 55 dB, fan | 65 | 68 |

Up to 7.1.0 nothing below -58 dB full scale counted as speech, and a whisper at hand's reach is about -65 dB: the name was
often heard and the order after it never was. In 60 pieces of 8 s with nobody speaking (still air, a fan that swings,
clicks) no order was started and Live noticed nobody. All whispers were taken for whispers, and none of the voices.

What helped, and what did not:

- Listening a second time from 0.6 s before each new voice found most of what the spotter's restarts had lost. Two streams side by
  side, half a period apart, fall into step after speech; restarting the spotter on purpose made it worse.
- Lifting up to 150 times instead of 12 helped only the softest whispers. A high-pass filter or noise reduction before the
  spotter helped nothing.
- The spellings of a whispered name ("charvis", "javas") woke it far too often when they also counted for a voice.
  They count only while the share of the sound with a pitch is below 8 %: it was 0 in whispers, and above 12 % in nine
  of ten voices.

What this cannot tell: how well Gemini understands real Filipino whispers, what a certain phone's microphone and its
own noise reduction leave of a whisper, and how much battery the second listening takes. A very soft whisper next to a fan is still
often missed; people whispering near the phone can wake it. Low sensitivity, or the switch in card 4, turns the
whispered spellings off.
