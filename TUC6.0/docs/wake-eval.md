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

7.3.0 with its added spellings on the same scenes: whispers 33, 32, 25, 31 and 21 of 33 (in the order of the table), voice 32 and
30; woken by mistake 2 times aloud and 8 times whispered, as before.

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

## A Filipino "Jarvis", and learning one voice

Measured for 7.3.0 with `tools/kws-eval/teach.py`. Everything above was said the English way. Here the same three voices
also say the name with a tapped *r* ("dʒaɾvis", "dʒaɾbis", "djaɾbis"), given to them as IPA. Each voice has a lesson of three
takes for each way of saying it; the test uses other speeds and other rooms (voice 52 dB beside a fan, whisper 47 dB in quiet).

| The name, heard | 7.2.0 | 7.3.0 | 7.3.0 after the lesson |
|---|---|---|---|
| voice, English *r* | 14 / 18 | 16 / 18 | 15 / 18 |
| voice, Filipino *r* | 1 / 54 | 24 / 54 | 25 / 54 |
| whisper, English *r* | 15 / 18 | 15 / 18 | 15 / 18 |
| whisper, Filipino *r* | 18 / 54 | 32 / 54 | 35 / 54 |

| Woken by mistake in 2.7 minutes of sound-alikes, per lesson | 7.2.0 | 7.3.0 | after the lesson |
|---|---|---|---|
| said aloud | 1.0 | 1.0 | 1.0 to 1.2 |
| whispered | 3.0 | 3.0 | 3.3 to 3.7 |

So up to 7.2.0 a name said the Filipino way was nearly always missed beside a fan. The gain comes from the eight spellings now
built in. They were chosen on these same voices, so expect less from a voice it has never heard; the lesson is for that voice, and
here it adds little because the built-in lines already hold what these voices teach. Each built-in line was tried alone first: "Javis"
(6), "Javas" (13) and "job is" (2) set it off on sentences without the name and stayed out. Fewer than half of the calls beside a
fan are heard even now.

## Control words without the name

`tools/kws-eval/control.py`, with boost 2.0 and threshold 0.05: "stop" was heard 36 to 37 of 45 times aloud and 36 of 45 whispered;
"tigil" 4 to 8 of 27, "tama na" 2 to 4 of 18, "hinto" 0 to 3 of 18; "pataas" and "scroll up" 16 to 22 of 36; and "pababa" was taken for
up 31 times. So only "stop" works without the name, and only while something runs. In 7 minutes of talk full of sound-alikes
("shop", "top", "stopped") it was heard wrongly 10 times.

## What reaches Gemini of a quiet order

Measured for 7.5.0 with `tools/kws-eval/lift.py`: 36 short English orders (three synthetic voices) at 45 and 50 dB SPL, said or whispered, plain
or with what happens around a real phone. "Old" lifted by the loudest moment, "new" is `core/hear/Lift.kt`. The figure is the
share of letters a small English recognizer got wrong; it is no Gemini, so only the difference between old and new counts.

| Letters wrong, % (voice 50 dB, voice 45 dB, voice 50 dB beside a fan, whisper 50 dB) | live line, old | live line, new | recording, old | recording, new |
|---|---|---|---|---|
| plain | 10, 12, 18, 26 | 10, 10, 17, 26 | 10, 9, 18, 25 | 10, 10, 17, 26 |
| a table or bus rumbles | 11, 15, 28, 27 | 8, 13, 15, 28 | 11, 13, 19, 26 | 8, 9, 16, 27 |
| a tap on the phone just before | 23, 41, 55, 43 | 7, 10, 18, 26 | 34, 50, 70, 49 | 7, 10, 18, 26 |
| the voice sinks at the end | 13, 28, 45, 31 | 14, 23, 39, 30 | 11, 24, 37, 29 | 14, 23, 38, 29 |
| all | 27 | 18 | 27 | 18 |

So the gain is after a tap (the phone put down, picked up, a cup) and in a rumble. In a clean recording nothing changed, and a
whisper is not understood better by lifting alone. How a real phone, a real quiet Filipino voice and Gemini itself do is not measured.

## Open recognizers on the phone itself

Measured for 7.6.0 with `tools/kws-eval/ears.py`: real Filipino speech (FLEURS, Google, CC BY 4.0), played into a made-up room at the
loudness given and lifted the way the app does it. The figure is the share of letters written wrong. The whispers are made from the voices
(`whisper.py`), since there is no free collection of Filipino whispers.

| Letters wrong, % | Whisper tiny | Whisper base | Whisper small | Omnilingual 300M |
|---|---|---|---|---|
| voice 60 dB, quiet room | 40 | 30 | 21 | **7** |
| voice 45 dB, quiet room | 39 | 35 | 23 | **10** |
| voice 45 dB beside a fan | 68 | 53 | 29 | **26** |
| made whisper 50 dB | 85 | 67 | **34** | 39 |
| made whisper 42 dB | 88 | 82 | **47** | 61 |
| made whisper beside a fan | 91 | 79 | **66** | 78 |

Real whispers exist only in English (EARS, eight speakers; used for measuring only, its licence does not allow more): Omnilingual got
14 % wrong at 50 dB and 38 % at 42 dB, Whisper small 7 % and 20 %. Omnilingual was chosen: it is three times better at a quiet
Tagalog voice. Both need about the same time (a piece of 1.6 s: 0.8 s for Whisper small, 0.7 s for Omnilingual with the silence added below, on a busy
computer); Qwen3-ASR was too slow to finish the measurement. For whispers Gemini, which gets the sound itself, should stay the better ear, but that is not measured.

An order is short, and there it is weaker. The same speech cut into pieces of about 1.6 s:

| Letters wrong, % | as it is | with 1.5 s of silence before and after |
|---|---|---|
| Filipino voice, 50 dB | 43 | 21 |
| made Filipino whisper, 50 dB | 95 | 84 |
| real English whisper, 50 dB | 97 | 55 |

So the app adds silence, 1 s on each side: with that much it was as good (21 % and 83 %) and a fifth faster. Saying the piece twice helped less (24 % for the voice), and cleaning a real whisper before it did not help: letters wrong 31 % as
it is, 29 % after a Wiener filter, 49 % after GTCRN, 47 to 50 % when tilted towards the sound of a voice. Because of the short pieces its words are acted on by themselves only when they are an order the phone
knows; otherwise Gemini hears the sound. These are few recordings each (four or five), so read the differences, not the last digit.
How fast it is on a phone, and how it does on real whispered Tagalog, is not measured.

## A detector of its own for "Jarvis"

Added in 7.6.0: `core/wake/NameNet.kt`, trained by `tools/kws-eval/net_train.py`, measured by `net_test.py`. It sees the last 1.4 s of sound
and says how sure it is that the name was in it. The test voices are the three of the sections above, saying the name with a tapped *r*
(54 clips), and 62 clips of speakers of the large collections who were kept out of the training. "Before" is 7.3.0 to 7.5.0 on the same 54 clips; "now" is the spotter and
the detector together at the default sensitivity (High, 0.9).

| The name, heard | before | now | speakers kept out |
|---|---|---|---|
| voice 60 dB, quiet room | | 53 / 54 | 62 / 62 |
| voice 46 dB, quiet room | | 54 / 54 | 62 / 62 |
| voice 52 dB beside a fan | 24 / 54 | 53 / 54 | 61 / 62 |
| whisper 47 dB, quiet room | 32 / 54 | 50 / 54 | 62 / 62 |
| whisper 42 dB, quiet room | | 49 / 54 | 62 / 62 |
| whisper 50 dB beside a fan | | 49 / 54 | 62 / 62 |

| Taken for the name by the detector | High (0.9) | Medium (0.95) | Low (0.97) |
|---|---|---|---|
| 131 minutes of real Filipino speech, aloud | 0 | 0 | 0 |
| the same, made into whispers | 3 | 1 | 1 |
| 12 minutes of real English whispers near the phone | 2 | 2 | 0 |
| 231 sentences, many full of sound-alikes ("Travis", "harbis", "Davis"), aloud | 1 | 1 | 1 |
| the same beside a fan | 6 | 5 | 2 |
| the same, made into whispers | 6 | 3 | 2 |

All voices that say the name are made by a computer, and so are all whispers but the English ones. A real person saying "Jarvis" to a real
phone has not been measured; expect fewer hits than here.

## A soft voice: noticed, written down, understood

Measured for 7.12.0, after reading [nemotron-asr.cpp](https://github.com/m1el/nemotron-asr.cpp).

**Which recognizer.** Letters wrong, %. English whispers are real ones (EARS, five pieces, used for measuring only); Filipino is FLEURS.

| | size | Filipino voice | five real English whispers |
|---|---|---|---|
| Nemotron 3.5, many languages (the project's own model) | 464 MB | 74 to 100 | 2, 16, 25, 14, 28 |
| Nemotron, English | | | 0, 11, 31, 7, 22 |
| streaming FastConformer, English, 480 ms (**the quick ear**) | 105 MB | no Tagalog | 0, 11, 27, 5, 19 |
| Omnilingual 300M (the ear since 7.6.0) | 292 MB | 9 | 5, 18, 43, 12, 40 |

The quick ear needs 0.1 to 0.15 s for a second of sound on a computer (two threads). On a phone it is not measured.

**Is it noticed?** (`tools/kws-eval/quiet.py`, `QuietScenesTest`: twelve pieces of real Filipino speech each, the app's own code.) "Perhaps" is what
used to be thrown away after six seconds and is now given to the ears.

| Loudness of the voice | before | now | and perhaps |
|---|---|---|---|
| voice 50 dB, quiet room | 12 (after 0.82 s) | 12 (after 0.22 s) | |
| voice 42 dB, quiet room | 6 | 12 | |
| voice 36 dB, quiet room | 4 | 6 | 3 |
| voice 45 dB beside a fan | 3 | 9 | 2 |
| made whisper 42 dB, quiet room | 11 | 12 | |
| made whisper 38 dB, quiet room | 7 | 10 | 2 |
| made whisper 46 dB, room 38 dB | 6 | 11 | 1 |
| voice 55 dB in real rain, wind, engine, vacuum cleaner, washing machine | 10, 11, 8, 9, 7 | 12, 11, 12, 12, 12 | 0, 1, 0, 0, 0 |

The price: in changing noise it takes the noise for a voice more often (in a minute of rain 9 times instead of 4, engine 9 for 2, train 23 for 15,
washing machine 5 for 1). In steady rooms of 25 to 45 dB never, in eight minutes. It matters only in the seconds after the name; and an order whose
words have not changed for 2.5 s is over, however loud the train is.

**Is it understood?** (`orders.py`, `OrdersHeardTest`: 48 orders, three voices each, by the phone's own ears alone, as without internet.)

| Right, of 72 | before (Omnilingual alone) | now (both ears, and the nearest known order) |
|---|---|---|
| English, voice 50 dB | 10 | 54 |
| English, voice 42 dB | 6 | 44 |
| English, made whisper 48 dB | 3 | 37 |
| Tagalog, voice 50 dB | 7 | 49 |
| Tagalog, voice 42 dB | 3 | 39 |
| Tagalog, made whisper 48 dB | 0 | 20 |
| all 432 | 29 | 243 |

In 13 of the 432 (9 before) something was passed on that is spelled wrong, nearly always the name of an app (*"buksan an plelistor"*); the app then matches that name
or asks which one is meant. In 120 pieces of ordinary talk one whisper became an order (*"open Shopee"*).

Read these with care. The voices are made by a computer; the Tagalog ones speak with a Spanish or Indonesian mouth, and the English ones were built from
recordings (VCTK) that the makers of the quick ear also trained on. The orders were written by the author, most of them
are on the list TUC knows, and how alike is alike enough was settled on this same collection, so a person in a real room will get less than this.
With internet Gemini hears too, which is not measured here. A question or an order that is not on the list gains only from being noticed.

**The name itself** hardly gained from the new way of noticing (`scenes.py`: 32 to 33, 25 to 26 and 21 to 22 of 33 whispers, 30 to 29 beside a fan aloud; false
wakes as before). For a very soft *"Jarvis"* the microphone button remains the sure way.
