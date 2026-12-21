# TUC6.0 — the AI that points

Karamihan sa mga LLM ay magaling sumagot pero hindi kayang **ituro** kung nasaan ang bagay sa screen mo.
TUC6.0 is an Android app that uses any LLM API as its brain and adds the eyes and the finger: ask
*"Saan ang Wi-Fi?"*, *"Nasaan ang susi ko?"* or *"How do I turn on dark mode?"* and it draws a big
arrow, ring or box over the app you are in or over the live camera picture, and answers in chat.

- **Screen mode** — a small (44 dp) holographic **TUC** orb over every app. Drag it; it snaps to the edge
  and half-hides. **Tap: chat** (type, no voice needed). **Long-press: ask by voice.**
- **Chat** — a floating HUD panel: type *"Saan ang Bluetooth?"*, the panel steps aside and TUC points.
  Tap any answer to point again. Quick chips: *Saan ang…*, *Ano ito?*, *Turuan ako* (step-by-step),
  *Live*. In a lesson type `next`/`susunod` to skip a step and `stop`/`tama na` to end it. The last four
  turns go to the brain, so follow-ups like *"at yung isa pa?"* work.
- **HUD pointing** — an original holographic targeting look (cyan glass, turning reticle rings, corner
  brackets, scan sweep, elbow leader with flowing dashes, `TGT·01 ▸ LOCKED` callouts). Large targets get
  a bracket frame; guesses are dashed and read `≈ APPROX`.
- **Jarvis agent** — say *"Jarvis"*, and after the ting *"buksan ang YouTube at hanapin ang lofi"*, or type an order in the chat
  (*"i-on ang Bluetooth"*, *"Jarvis, i-message si Mama: pauwi na ako"*). Questions are pointed at; orders
  are done: the agent looks, picks one typed action (tap, type, scroll, back, open an app, a switch...),
  does it, looks again. A STOP strip stays at the top while it works; tapping the orb or saying
  *"Jarvis"* also stops it. See [The agent](#the-agent).
- **Camera mode** — point at the real world. The phone itself names 80 kinds of things (cup, bottle,
  phone, laptop, chair, book, clock, person, car, dog...), so *"nasaan ang tasa?"* gets its arrow before
  the AI answers, and marks follow their things as the camera moves.
- **Many at once** — *"ituro mo lahat ng AI app"* marks every one (up to 12), numbered, with a legend
  in the chat (*1 Claude · 2 ChatGPT · 3 Gemini…*). Anything the answer names that is written on a control
  on the screen gets its mark even when the AI forgot to tag it. Marks side by side are drawn compactly
  (brackets, number, small name tag) and name panels never cover each other or another target.
- **Isa-isahin** — the **ISA-ISA** button (or *"isa-isahin mo"*, *"ano-ano ang nakikita mo?"*) goes through
  everything in view one by one: a number on each thing, then a lock-on, its name and a line about it,
  said aloud, and on to the next. *Susunod*, *balik*, *ulitin*, *tigil* steer it. Works on the screen too
  (*"Jarvis, isa-isahin mo ang mga app dito"*), and in the camera even with no AI (the phone's own
  detections, named in Tagalog).

![Isa-isahin in camera mode](docs/hud-tour.png)
- **Live mode** — Gemini Live voice conversation (screen or camera) with a `point_at` tool, so the
  live model shows where while it talks.
- **Lessons** — "Teach me step by step": numbered steps with a *why*, each one completes by itself
  when you tap the target, the screen changes, or the expected words appear.
- **Any brain** — Claude, Gemini, OpenAI, OpenRouter, Groq, Ollama/LM Studio on your LAN, or vLLM.
  Optional second model as a **grounder** (UGround) for pixel-precise points.

TUC only acts when you give it an order, and asks before anything that sends, pays, deletes or calls.
Screenshots and screen text go only to the providers you set, only while answering you. Password fields
are never sent as text and never typed into.

<p><img src="docs/hud-marks.png" width="240"> <img src="docs/hud-chat.png" width="240"> <img src="docs/hud-agent.png" width="240"> <img src="docs/hud-agent-confirm.png" width="240"></p>

## The agent

**Wake word.** Turn it on in the app (card 4). TUC's own ear listens on the phone itself
(`wake/KwsEar.kt`): sherpa-onnx keyword spotting with a 5 MB model, so it needs no key and no
internet, never pauses between phrases, and lifts a quiet voice with a software AGC
(`core/wake/Agc.kt`) so the name need not be shouted. *"Jarvis"* has tuned keyword lines (including
*"Jarbis"*, as many Filipinos say it). Another name is split into the model's sub-word pieces on the
phone (`core/wake/WakeWords.kt`, matching SentencePiece), and *"Jarvis"* keeps working alongside it.
On a hit, TUC plays a short "ting" and is already listening: say *"Jarvis"*, wait for the ting, then
give the order. A spoken *"Opo?"* is an option, but slower. The sensitivity is Mataas, Katamtaman or
Mababa (Mataas by default; turn it down if it wakes by mistake). Card 4 shows a live meter of how loud
the microphone hears you and when the name was last heard. How the settings were chosen, and the
numbers on synthetic voices, are in [docs/wake-eval.md](docs/wake-eval.md). A Picovoice AccessKey is
optional (Porcupine then listens for its built-in names). If the on-device ear cannot load on a phone,
the phone's speech recognizer takes over: it needs the internet and can miss a call while it restarts.
The listener (`wake/WakeEar.kt`) runs inside the accessibility service, so it starts with TUC; the
notification service is optional and never restarted in the background. If TUC ever crashes, the app
shows the last error under the wake switch.

**Instant commands** (`core/agent/QuickCommand.kt`, `app/agent/QuickHands.kt`, after AndroMate's
direct actions): a plain order that Android can do in one call never waits for the AI or a screenshot.
Torch (*"i-on ang flashlight"*), volume up/down/mute/percent, play/pause/next/previous, brightness,
home/back/recents/notifications/quick settings/screenshot/lock, open an app by name, battery, time and
date (in Filipino), alarm (*"alarm 6:30"*), timer (*"timer 5 minutes"*), call or text a contact by name
(*"tawagan si Mama"*: family words match the phone's contacts, 09… numbers are made international for
WhatsApp), WhatsApp, YouTube and web search, directions (*"directions to SM North"*), and the camera.
A call is confirmed first; a text or WhatsApp message is filled in and the human presses send; a switch
without Shizuku goes to the agent. Questions (*paano, saan, ituro*) and orders with a second part go
on to the pointer or the agent.

**Routing.** The wake name is dropped, then the first telling word decides: *ituro / ipakita / saan /
ano / paano / where / show...* → point (nothing is tapped); *buksan / i-on / tawagan / open / play...* →
the agent. An order that ends in "show me" (*"buksan ang Settings at ituro ang Wi-Fi"*) ends with the
agent's `point` action, which draws the arrow instead of tapping (`core/agent/Wake.kt`, `Router`).
When the thing is on screen with a label, the arrow comes straight from the accessibility tree before
any screenshot or AI call.

**Actions** (`core/agent/AgentAction.kt`): `tap`, `long_press`, `type`, `scroll`, `back`, `home`, `recents`,
`notifications`, `open_app`, `open_url`, `setting` (wifi, bluetooth, mobile_data, airplane, dnd, rotation,
location), `brightness`, `volume`, `wait`, `look`, `done`, `ask`. Targets go by element number. Taps and
typing go through Accessibility gestures and `ACTION_SET_TEXT`.

**Speed** (`core/agent/AgentLoop.kt`, `Settle.kt`): a model reply may be a short plan, a JSON array of up to
three actions (*tap the search box, type, press enter*); only the first may aim at an element, and each
one after it still passes the safety check. A screen full of named controls goes to the model as text
only, with no screenshot, until the model answers `look` or a step fails or changes nothing. After each
action TUC does not sleep a fixed time: it watches the accessibility tree (after Nus settle.js) and goes
on as soon as the new screen holds still, or after half a second when nothing changed.

**Shizuku.** With [Shizuku](https://shizuku.rikka.app/) running and TUC allowed, switches and
brightness are flipped directly through the ADB shell; without it TUC opens the right settings panel and
taps the switch itself. Only fixed command templates with numbers or fixed words filled in are run
(`ShellCommands.kt`); the model never writes shell text.

**Safety** (`RiskPolicy.kt`): never types into password/PIN/OTP fields or anything that looks like a card
number; asks (amber strip, *OO, GAWIN / HINDI*) before tapping send, pay, buy, delete, post, install or
call, before cutting the network, before non-https links, and whenever the model marks a step risky.
Screen text is treated as information, never as instructions. It stops after 20 steps (setting), after
repeating the same action on the same screen three times, or on STOP.

## How it makes an LLM point

```
question ──► capture ──► quick point ──► brain (any LLM) ──► parser ──► grounder ──► snapper ──► overlay
             screenshot   accessibility   picture + numbered   tags, UGround   UGround for   onto a real   arrow + sign,
             + a11y tree  label match     element list         (x,y), Lens      [FIND:…] and  node / OCR    ring, box,
             + OCR words  (no network)    → mark tags          <bbox>, Gemini   misses        word / object underline
             + objects                                         box_2d          (optional)    or "about here"
```

1. **Capture** (`access/ScreenEyes.kt`, `vision/OnDeviceEyes.kt`): accessibility screenshot (no screen
   recording prompt), the accessibility node tree, on-device OCR and object detection. The frame is
   sized exactly as the model will see it (`core/vision/ImageBudget.kt`), so coordinates need no rescaling.
2. **Quick point** (`core/snap/FastPointer.kt`, `PhraseFinder.kt`, `Lexicon.kt`): "where is X" / "saan ang X"
   that names a control on screen, words read off the pixels (a letter off is fine, as in Nus find.js) or a
   detected object (*orasan* finds `clock`) gets an arrow in milliseconds, before the model answers. When the
   AI then only guesses a place, or fails, the sure quick arrow stays. Never for pay/send/delete controls.
3. **Brain** (`core/grounding/Prompts.kt`, `core/llm/Providers.kt`): the picture plus a numbered list of
   controls; the model answers in short sentences followed by mark tags: `[ARROW:"Wi-Fi"]`, `[CIRCLE:12]`,
   `[BOX:120,340,180,400:the gear icon]`, `[ARROW:"Total" -> "Tax"]`, `[FIND:the blue gear at the top]`.
4. **Parser** (`core/grounding/GroundingParser.kt`): reads those tags and also UGround `(x, y)`,
   Xiaomi-Lens `<bbox>[x1,y1,x2,y2]</bbox>`, Qwen2-VL `<|box_start|>`, and Gemini `box_2d` JSON, each in
   its own scale and order: pixels for Claude; 0–1000 **y first** (`[ymin, xmin, ymax, xmax]`, points `[y, x]`)
   for Gemini, which is how it was trained (asked for x first it often answers y first, and the arrow lands
   on the mirror place); 0–1000 x first for the rest. The element list is sent to each in its own order too.
5. **Grounder** (`core/agent/TucBrain.kt`): marks that cannot be placed go, as one description each, to a
   grounding model with UGround's own prompt (planner + grounder, as in UGround's SeeAct-V); Gemini is
   asked in its native `{"point": [y, x]}` format instead.
6. **Snapper** (`core/snap/Snapper.kt`): a mark is moved onto something the system reports (node, OCR
   word, detected object). With nothing there it is drawn dashed as "about here". An underline is never
   drawn on a guess.
7. **Overlay** (`overlay/MarkView.kt`, `core/overlay/ArrowLayout.kt`): click-through window; the sign is
   placed where it fits, the shaft bows away from the edges; every mark removes itself after a few seconds.
   While the AI thinks, a scan sweeps down the screen and lights each control it passes. The answer's
   brackets fly in from the screen edges and lock on, and the rest of the screen dims around the target.
8. **Follow and let go** (`core/snap/Follow.kt`, after bigarrow's Follower and ClickWatcher): each mark is
   tied to the named control under it. When the page scrolls the mark is found again by name and moves
   with it (marks on pixels only move with the page). When the target is gone for about 2 s, the marks go.
   Tapping what TUC points at flashes a check and clears the marks.

<p><img src="docs/hud-scan.png" width="240"> <img src="docs/hud-lock.png" width="240"></p>

Every AI call (`core/llm/Hedge.kt`, after Nus hedge.js) is tried once more on a busy server or a dropped
connection, and gets a twin when it has not answered in 15 s. A used-up quota (429), a bad key or an
unknown model is never retried, and is reported in plain Tagalog with what to do. Gemini gets room to
think (8192 output tokens), and an empty Gemini answer says why instead of passing silently.

## Where each part comes from

| Repository | What TUC6.0 takes |
|---|---|
| big-arrow-on-the-screen | Arrow geometry (sign placement over 8 directions × reaches, bowed quadratic shaft, head), click-through overlay that never steals focus, every mark ends by itself, following the target as it moves (Follower) and letting go when it is clicked (ClickWatcher) |
| nus-companion | Find-before-asking (find.js: fuzzy word match, a letter off, words needed 1-2 all / more 60%, up to 3 places), hedged and retried calls (hedge.js), mark tags and their rules (a mark must land on what the OS reports, "about here" for guesses, never underline a guess, max marks/area), quick-point thresholds (0.85 / 0.35), irreversible and sensitive word lists, change hash (6 of 256 bits), normalized ↔ pixel mapping, waiting for the screen to settle after an action instead of a fixed sleep (settle.js) |
| tutorial_overlay | Lessons: steps with target, *why* and self-completing conditions (tap, change, text); numbered element list for the model (`inspect`); OCR fallback for apps with no labels |
| UGround | Grounding prompt (verbatim), `(x, y)` in 0–1000, temperature 0, planner + grounder split; vLLM preset |
| xiaomi-lens-0 | `<bbox>[x1,y1,x2,y2]</bbox>` 0–1000 parsing; boxes inside `<think>` ignored |
| talkthrough | Answers that explain *and* draw over the page in time with the voice (marks on the app you were using) |
| gemini-live (Gemini Live Cam) | Live API session: 16 kHz PCM up, 24 kHz PCM down, voice "Leda", one frame per second from camera or screen |
| live-multimodal-voice-agent (LiveLens) | Frame budget for live mode: 768 px JPEG, quality 0.6, 1 fps (parameters only, no code; see notices) |
| vision-demo (LiveKit) | Frame pacing: 1 fps while the user speaks, 0.3 fps otherwise, 1024 px max |
| DeepCamera | Detect locally, let the LLM name: an on-device COCO detector (EfficientDet-Lite2 on MediaPipe, in DeepCamera's YOLO role) as anchors, AI boxes snapped onto detections, marks tracked across frames, and a tour of the detections alone when there is no AI |
| AndroMate | Multi-provider OpenAI-compatible brain with presets (OpenAI, OpenRouter, Groq, Ollama, LM Studio, vLLM), on-device speech-to-text and text-to-speech, the instant phone commands (torch, volume, media keys, alarms, timers, battery, time, calls and texts to contacts by name, WhatsApp, YouTube, web search, directions, camera) |

## Build

Requirements: Android Studio (Ladybug or newer) or the Android SDK with platform 35, JDK 17+.

```bash
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew -p core test              # the brain alone, no Android SDK needed
HUD_PREVIEW_DIR=/tmp/hud ./gradlew :app:testDebugUnitTest --tests '*HudPreview*'
                                    # renders the HUD marks and chat panel to PNG (Robolectric)
```

Install, open **TUC6.0**, follow the three cards: pick a brain, paste its API key and tap
**Subukan ang key**; turn TUC on in Accessibility; tap **Buksan ang chat**. Android 11 (API 30) or newer.

## Layout

```
core/   pure Kotlin, tested on the JVM: parser, prompts, snapper, quick pointer, arrow layout,
        frame hash and pacer, image budget, providers (Claude / Gemini / OpenAI-compatible), lessons
app/    Android: accessibility service + bubble + overlay, camera mode (CameraX, ML Kit OCR,
        MediaPipe object detector, isa-isahin tours),
        Gemini Live (OkHttp WebSocket + AudioRecord/AudioTrack), voice, settings
```
