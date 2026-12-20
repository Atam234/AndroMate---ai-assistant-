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
- **Camera mode** — point at the real world. Marks follow their object as the camera moves.
- **Live mode** — Gemini Live voice conversation (screen or camera) with a `point_at` tool, so the
  live model shows where while it talks.
- **Lessons** — "Teach me step by step": numbered steps with a *why*, each one completes by itself
  when you tap the target, the screen changes, or the expected words appear.
- **Any brain** — Claude, Gemini, OpenAI, OpenRouter, Groq, Ollama/LM Studio on your LAN, or vLLM.
  Optional second model as a **grounder** (UGround) for pixel-precise points.

TUC points; it never taps for you. Screenshots and screen text go only to the providers you set, only
when you ask. Password fields are never sent as text.

<p><img src="docs/hud-marks.png" width="300"> <img src="docs/hud-chat.png" width="300"></p>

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
2. **Quick point** (`core/snap/FastPointer.kt`): "where is X" / "saan ang X" that names a control on
   screen gets an arrow in milliseconds, before the model answers. Never for pay/send/delete controls.
3. **Brain** (`core/grounding/Prompts.kt`, `core/llm/Providers.kt`): the picture plus a numbered list of
   controls; the model answers in short sentences followed by mark tags: `[ARROW:"Wi-Fi"]`, `[CIRCLE:12]`,
   `[BOX:120,340,180,400:the gear icon]`, `[ARROW:"Total" -> "Tax"]`, `[FIND:the blue gear at the top]`.
4. **Parser** (`core/grounding/GroundingParser.kt`): reads those tags and also UGround `(x, y)`,
   Xiaomi-Lens `<bbox>[x1,y1,x2,y2]</bbox>`, Qwen2-VL `<|box_start|>`, and Gemini `box_2d` JSON, each in
   its own scale (0–1000, or pixels for Claude).
5. **Grounder** (`core/agent/TucBrain.kt`): marks that cannot be placed go, as one description each, to a
   grounding model with UGround's own prompt (planner + grounder, as in UGround's SeeAct-V).
6. **Snapper** (`core/snap/Snapper.kt`): a mark is moved onto something the system reports (node, OCR
   word, detected object). With nothing there it is drawn dashed as "about here". An underline is never
   drawn on a guess.
7. **Overlay** (`overlay/MarkView.kt`, `core/overlay/ArrowLayout.kt`): click-through window; the sign is
   placed where it fits, the shaft bows away from the edges; every mark removes itself after a few seconds.

## Where each part comes from

| Repository | What TUC6.0 takes |
|---|---|
| big-arrow-on-the-screen | Arrow geometry (sign placement over 8 directions × reaches, bowed quadratic shaft, head), click-through overlay that never steals focus, every mark ends by itself |
| nus-companion | Mark tags and their rules (a mark must land on what the OS reports, "about here" for guesses, never underline a guess, max marks/area), quick-point thresholds (0.85 / 0.35), irreversible and sensitive word lists, change hash (6 of 256 bits), normalized ↔ pixel mapping |
| tutorial_overlay | Lessons: steps with target, *why* and self-completing conditions (tap, change, text); numbered element list for the model (`inspect`); OCR fallback for apps with no labels |
| UGround | Grounding prompt (verbatim), `(x, y)` in 0–1000, temperature 0, planner + grounder split; vLLM preset |
| xiaomi-lens-0 | `<bbox>[x1,y1,x2,y2]</bbox>` 0–1000 parsing; boxes inside `<think>` ignored |
| talkthrough | Answers that explain *and* draw over the page in time with the voice (marks on the app you were using) |
| gemini-live (Gemini Live Cam) | Live API session: 16 kHz PCM up, 24 kHz PCM down, voice "Leda", one frame per second from camera or screen |
| live-multimodal-voice-agent (LiveLens) | Frame budget for live mode: 768 px JPEG, quality 0.6, 1 fps (parameters only, no code; see notices) |
| vision-demo (LiveKit) | Frame pacing: 1 fps while the user speaks, 0.3 fps otherwise, 1024 px max |
| DeepCamera | Detect locally, let the LLM name: on-device object detection as anchors, tracking marks across frames |
| AndroMate | Multi-provider OpenAI-compatible brain with presets (OpenAI, OpenRouter, Groq, Ollama, LM Studio, vLLM), on-device speech-to-text and text-to-speech |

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
app/    Android: accessibility service + bubble + overlay, camera mode (CameraX + ML Kit),
        Gemini Live (OkHttp WebSocket + AudioRecord/AudioTrack), voice, settings
```
