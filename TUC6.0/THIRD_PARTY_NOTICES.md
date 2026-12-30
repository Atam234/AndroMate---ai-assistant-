# Third-party notices

TUC6.0 ports ideas, algorithms and constants from the projects below into new Kotlin code. Where
text is reproduced, it is named here.

- **big-arrow-on-the-screen** — MIT, Copyright (c) 2026 Franz Enzenhofer. Arrow placement and shaft
  geometry ported from `Placement.swift` and `ArrowGeometry.swift` (`core/overlay/ArrowLayout.kt`).
- **Nūs Companion** — Apache License 2.0. Mark tag format and placement rules, quick-point thresholds,
  irreversible/sensitive word lists and the change-hash threshold, adapted in `core/grounding`,
  `core/snap`, `core/safety` and `core/vision/FrameHash.kt`. Changes: rewritten in Kotlin for Android
  accessibility nodes, Tagalog words added.
- **TutorialOverlay** — MIT, Copyright (c) 2026 Nick. The idea of steps that complete themselves, `core/lesson`; its lesson format was
  used up to 7.6.
- **UGround** — MIT, Copyright (c) 2025 OSU Natural Language Processing. The grounding prompt is
  reproduced verbatim in `core/grounding/Prompts.kt` (`Prompts.uground`).
- **Xiaomi-Lens-0** — Apache License 2.0. Output format `<bbox>[x1, y1, x2, y2]</bbox>` (0–1000) parsed in
  `GroundingParser.kt`; no code copied.
- **Talkthrough** — MIT, Copyright (c) 2026 Talkthrough contributors. Concept of drawing over the page
  while the answer is spoken; no code copied.
- **LiveKit Vision Demo** — Apache License 2.0. Frame-rate and size values (1 fps speaking, 0.3 fps idle,
  1024 px) in `FramePacer.kt`; no code copied.
- **DeepCamera** — MIT, Copyright (c) 2019 SharpAI Dev Team. Local detection as anchors; no code copied.
- **AndroMate** — MIT, Copyright (c) 2026 Alienkrishn. Provider presets idea; no code copied.
- **Gemini Live Cam** — no license file. Only facts of Google's public Live API (sample rates, voice
  name, one frame per second) are used; no code copied.
- **LiveLens (live-multimodal-voice-agent)** — PolyForm Noncommercial 1.0.0, Copyright Puneet Bajaj.
  Only three numbers are used (768 px, JPEG quality 0.6, 1 fps), which are not code. No code from this
  project is included; do not copy any into TUC6.0 if it is ever sold or used commercially.
- **ddgs** (deedy5), **web-search-mcp** (mrkrsl), **Vane** (ItzCrazyKns), **bing-image-search-mcp** (ai-hub-admin) — MIT;
  **morphic** (Yoshiki Miura) — Apache License 2.0. Read for how answer engines work and where public search pages keep
  their results (`core/web`); no code copied.
- **nemotron-asr.cpp** (m1el) — MIT. Read for how a streaming recognizer keeps its cache and hears in mel bands (`core/hear/Bands.kt`,
  `voice/QuickEar.kt`); no code copied, and its Nemotron model is not used.

Libraries: AndroidX, CameraX and ML Kit (Google, Apache 2.0 / ML Kit terms), OkHttp (Apache 2.0),
kotlinx.serialization and kotlinx.coroutines (Apache 2.0), Shizuku API and provider (RikkaApps, MIT),
jsoup (Jonathan Hedley, MIT),
Porcupine for Android (Picovoice, Apache 2.0; using it needs a Picovoice AccessKey under Picovoice's terms).
sherpa-onnx (Xiaomi Corporation and the k2-fsa authors, Apache 2.0; `app/libs/sherpa-onnx-2.0.4-slim.aar`
holds its release files unchanged, see `app/libs/README.md`), which bundles ONNX Runtime (Microsoft, MIT).
The keyword spotting model `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (k2-fsa, Apache 2.0;
trained on GigaSpeech) in `app/src/main/assets/kws/`.
Omnilingual ASR 300M CTC (Meta, Apache 2.0; converted by k2-fsa for sherpa-onnx) is not part of the app: the phone fetches it from
sherpa-onnx's GitHub releases when the user asks for it. So is the streaming FastConformer transducer, English, 480 ms (NVIDIA NeMo, whose streaming FastConformers are CC BY 4.0;
converted and made smaller, int8, by k2-fsa for sherpa-onnx). Apache Commons Compress, IO, Codec and Lang (Apache 2.0) unpack it.
`app/src/main/assets/kws/jarvis.bin` was trained for TUC (`tools/kws-eval/net_train.py`) on speech made with Piper voices (LibriTTS-R and
VCTK, CC BY 4.0; davefx, CC0; sharvard, CC BY 3.0; claude, Apache 2.0) and on FLEURS (Google, CC BY 4.0). None of
that sound is in the app; five short made-up clips are in `core/src/test/resources/name`.
MediaPipe Tasks Vision (Google, Apache 2.0) and the EfficientDet-Lite2 object detection model
(`app/src/main/assets/efficientdet_lite2.tflite`, from MediaPipe's model hub, Apache 2.0; trained on the
COCO dataset, whose annotations are CC BY 4.0).
