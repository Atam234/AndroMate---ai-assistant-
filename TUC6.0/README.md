# TUC6.0 — the AI that points

Most LLMs are good at answering but cannot **point** at where something is on your screen.
TUC6.0 is an Android app that uses Google Gemini (or any LLM API) as its brain and adds the eyes and the finger: ask
*"Where is Wi-Fi?"*, *"Where are my keys?"* or *"How do I turn on dark mode?"* and it draws a big
arrow, ring or box over the app you are in or over the live camera picture, and answers in chat.

- **The chat is the app** (`chat/ChatActivity.kt`) — open TUC6.0 and talk to Jarvis like any LLM chat:
  type or tap 🎙, answers in words (with **bold** and lists), every conversation kept on the phone. Nothing
  floats over other apps unless you turn the chat head on. Orders are done on the phone (*"i-on ang dark mode"*, *"buksan ang YouTube at hanapin
  ang lofi"*). Pointing (*"ituro ang Play Store"*, *"ano ito sa screen?"*, *"saan ang Bluetooth?"*) makes
  the chat step aside and draws on the app behind it; the answer waits in the chat, and
  *↗ point again* points again. Questions that are not about the phone are just answered
  (`Router.inApp`). Yes/no questions (a call, a restart) get **YES, DO IT / NO** buttons. From any other
  app: say *"Jarvis"*, or add the **Jarvis** Quick Settings tile. Settings are behind ⚙.
- **Follows a conversation of any length, and keeps them all** — the latest part goes to Gemini word for word, the older part as notes, and what you
  ask about comes back exactly as it was said, also from other chats (*"ano ang pinag-usapan natin kahapon?"*). See [Chats and their context](#chats-and-their-context).
- **Chat head, on only when you want it** — a small bubble over any app: tap it and the same chat opens over that app, hold it
  to speak, drag it onto the red cross to turn it off. Off by default; see [The chat head](#the-chat-head).

  <p><img src="docs/head-answer.png" width="200"> <img src="docs/head-chat.png" width="200"> <img src="docs/head-drag.png" width="200"></p>
- **Full control with Shizuku or root** — see [Full control](#full-control-shizuku-or-root).
- **Answers in your language** — buttons and labels are in English, but Jarvis answers in the language you speak: say or type
  something in Tagalog or Taglish and his answers, and his own short replies (*"Binuksan ko na ang YouTube."*, `core/agent/Tagalog.kt`),
  are in Tagalog; a whole English sentence turns him to English. ⚙ ▸ Advanced ▸ Answer language fixes one language (`Auto` by default).
- **Looks things up** — *"mag-research ka ng balita sa AI"*, *"magkano na ang iPhone 18?"*: searched on the web right then and told in
  a few points with their sources, with **OPEN IN GOOGLE** for the rest. See [Looking things up](#looking-things-up).
- **Teaches websites and apps** — *"turuan mo ako gumawa ng GitHub account"*, *"paano mag-register sa SSS online?"*: it searches the web,
  reads the best pages, and answers with numbered steps, **real pictures** between them and the sources; a button then leads you through it
  on the real website or app, arrow by arrow. *"Ano ang gagawin ko dito?"* does that for whatever is open. *"Ipakita mo ang larawan ng
  Mayon"* shows pictures. See [Teaching](#teaching).
- **Teaches on the pictures themselves** — *"turuan mo ako magtali ng necktie"*, *"ipaliwanag mo ang mga parte ng puso na may larawan"*: every
  step or part has its own picture, with arrows drawn on it, short words at the arrow, and its explanation. What the web has no fitting
  picture of is drawn. **PLAY LESSON** goes through them full screen while Jarvis explains each aloud. See [Picture lessons](#picture-lessons).

  <p><img src="docs/app-lesson-web.png" width="240"> <img src="docs/app-lesson.png" width="240"> <img src="docs/app-lesson-whole.png" width="240"> <img src="docs/hud-guide.png" width="240"></p>
- **HUD pointing** — an original holographic targeting look (cyan glass, turning reticle rings, corner
  brackets, scan sweep, elbow leader with flowing dashes, `TGT·01 ▸ LOCKED` callouts). Large targets get
  a bracket frame; guesses are dashed and read `≈ APPROX`.
- **HUD controls, no emoji** — every icon is drawn by TUC itself as a thin glowing line glyph
  (`overlay/Glyphs.kt`: mic, send, gear, target, stop, check...). Buttons are chamfered glass plates with
  scanlines, corner ticks and a lit edge that brighten and press in when touched, with a short haptic tick
  (`overlay/HudKit.kt`). The mic and send buttons are round dials whose segmented ring turns while Jarvis
  listens or thinks; the camera tour runs on a row of dials.
- **Arrows that stay** — an arrow stays until you tap what it points at (or 1 minute / 15 seconds, in
  Settings ▸ Arrows). It follows its target when you scroll, hides while the target is out of sight or
  another app is in front, and comes back with it. **CLEAR ARROW**, or *"clear the arrow"* /
  *"alisin mo ang arrow"*, sends it away.
- **Reads aloud, however long** — *"basahin mo ito"* / *"read this"* reads the app in front; *"basahin mo
  lahat"* / *"read it all"* scrolls down by itself to the end. The paragraph is framed as it is read, and
  *pause*, *continue*, *back*, *next*, *again*, *slower*, *faster*, *stop* work by voice, in the chat or on the
  strip. **READ** in the camera does the same for paper, signs and handwriting. Any answer in the chat has a
  **READ ALOUD** button. See [Reading](#reading).
- **Jarvis agent** — say *"Jarvis"*, and after the ting *"buksan ang YouTube at hanapin ang lofi"*, or type an order in the chat
  (*"i-on ang Bluetooth"*, *"Jarvis, i-message si Mama: pauwi na ako"*). Questions are pointed at; orders
  are done: the agent looks, picks one typed action (tap, type, scroll, back, open an app, a switch...),
  does it, looks again. A STOP strip stays at the top while it works; saying *"Jarvis"* or typing
  *"stop"* also stops it. See [The agent](#the-agent).
- **Scrolls the way you say, and stops** — *"i-scroll pataas"* / *"scroll up"* shows what is higher up, *"pababa"* what is
  lower down, *"hanggang dulo"* goes to the end, *"dahan-dahan"* goes slowly, and *"hanggang makita mo ang Bluetooth"* until it is
  there. *"Stop"* (also *"tigil"*, *"tama na"*, or a touch on the screen) ends it at once. See [Scrolling and stop](#scrolling-and-stop).
- **Camera mode** — point at the real world. The phone itself names 80 kinds of things (cup, bottle,
  phone, laptop, chair, book, clock, person, car, dog...), so *"nasaan ang tasa?"* gets its arrow before
  the AI answers. An arrow follows its thing while the phone moves; when the thing leaves the picture an amber arrow at the edge
  shows which way to turn, and when it cannot be recognised nothing is drawn. See [Camera arrows](#camera-arrows).
- **Many at once** — *"ituro mo lahat ng AI app"* marks every one (up to 12), numbered, with a legend
  in the chat (*1 Claude · 2 ChatGPT · 3 Gemini…*). Anything the answer names that is written on a control
  on the screen gets its mark even when the AI forgot to tag it. Marks side by side are drawn compactly
  (brackets, number, small name tag) and name panels never cover each other or another target.
- **Memory** — *"tandaan mo na si Ana ang kapatid ko"*: he remembers what you tell him about yourself and uses it in every answer,
  until you tell him to forget it. See [Memory](#memory).
- **One by one** — the **ONE BY ONE** button (or *"one by one"*, *"what do you see?"*, *"isa-isahin mo"*) goes through
  everything in view one by one: a number on each thing, then a lock-on, its name and a line about it,
  said aloud, and on to the next. *Next*, *back*, *again*, *stop* (or *susunod*, *balik*, *ulitin*, *tigil*) steer it. Works on the screen too
  (*"Jarvis, go through the apps here one by one"*), and in the camera even with no AI (the phone's own
  detections, by name).

![A long article read aloud](docs/hud-read.png)

![Isa-isahin in camera mode](docs/hud-tour.png)

<p><img src="docs/app-brain.png" width="240"></p>
- **Live mode** — a voice conversation with Gemini Live about the screen or the camera: talk and it
  answers at once, cut in and it stops, ask where and it points while it talks, order something and it
  does it (see [Live](#live)).
- **Gemini brain, sign in with Google** (`brain/GoogleLink.kt`, `core/llm/GeminiModels.kt`) — on first
  run the chat shows one button, **Sign in with Google**: pick the Google account on the phone and Google
  AI Studio opens as that account. With TUC on in Accessibility, TUC finishes there by itself
  (`access/KeyCatcher.kt`, decisions in `core/llm/StudioPage.kt`): it reads a key shown on the screen,
  or taps a key's copy button and comes back, or with no key yet taps *Create API key* and *Create key*,
  and points with the HUD arrow at whatever it cannot press. Without Accessibility, copy a key there and
  come back, or tap **Paste the key**. Both kinds of key work: auth keys (`AQ.…`, every key AI Studio has
  made since 28 May 2026) and older standard keys (`AIza…`). TUC takes the key from the clipboard (and
  clears it once it works), reads the list of models the key can call, picks the newest stable
  Gemini Flash (or Pro, if asked for), tests it, and uses the same key for Live. Every few days it reads
  the list again and moves on when Google retires a model. Gemini 3 and newer are asked with a light
  thinking level and their own temperature, so the arrow comes quickly.
  Why a key and not only the login: Google lets an app call Gemini with a person's Google login (OAuth)
  only when the app's publisher has registered it in a Google Cloud project; TUC has no such
  publisher, so it uses the free key Google AI Studio makes for the person's own account. Apps that log
  in "without a key" by borrowing another Google app's OAuth credentials (Gemini CLI, Antigravity) to
  reach a private Google endpoint are not copied: Google's terms allow it to suspend the account for that.
- **Other brains** — under ⚙ ▸ Advanced: Claude, OpenAI, OpenRouter, Groq, Ollama/LM Studio on your
  LAN, or vLLM. Optional second model as a **grounder** (UGround) for pixel-precise points.

TUC only acts when you give it an order, and asks before anything that sends, pays, deletes or calls.
Screenshots and screen text go only to the providers you set, only while answering you. Password fields
are never sent as text and never typed into.

<p><img src="docs/app-chat.png" width="240"> <img src="docs/app-welcome.png" width="240"> <img src="docs/app-settings.png" width="240"> <img src="docs/hud-marks.png" width="240"> <img src="docs/hud-agent-confirm.png" width="240"> <img src="docs/hud-controls.png" width="240"></p>

## The chat head

`head/Head.kt` (when it shows), `head/HeadOrb.kt` (the bubble), `head/HeadPanel.kt` (the chat over the app), `core/snap/HeadSpot.kt` (where it rests).

- **On and off**: **BUBBLE: OFF / ON** above the text box of the chat, ⚙ ▸ Chat head, the **TUC bubble** tile in Quick Settings, by
  voice or text (*"bubble on"*, *"i-on ang bubble"*, *"alisin ang bubble"*), or by dragging it onto the red **TURN OFF** cross.
- **Permission**: none while TUC is on in Accessibility. While it is off there, Android's *Display over other apps* is needed; TUC opens
  that page once, or allows itself with Shizuku or root.
- **Tap**: the conversation of the chat screen in a panel at the top, so that the keyboard has its room below. Questions about *"this"* and
  *"here"* are about the app behind it. Pointing, reading, guiding and orders fold it first. Back, Home, the small line or a tap beside it folds it too.
- **Hold**: speak an order without opening anything. With Accessibility off and *"Jarvis"* listening off, Android gives the microphone only to
  a screen of the app, so the chat opens and listens.
- **An amber dot** means an answer you have not seen; with Accessibility off the first words of it also show beside the bubble.
- **Never in the way**: it fades and tucks itself a little past the edge, moves off what an arrow points at, is not in the pictures TUC takes of the
  screen, and is gone while TUC taps for you, during Live, on the lock screen and over TUC's own chat and camera.

## Chats and their context

`core/talk/` (all of it pure Kotlin), `chat/Chats.kt` (the files), `chat/NoteKeeper.kt` (when notes are taken), `chat/HistoryActivity.kt` (the list).

An LLM forgets everything between two questions: what it knows of a conversation is what is sent along. TUC gives that a budget of tokens
(6,000 for a question in the chat, 2,500 with a recording, 1,500 beside a picture, for the agent and to begin a Live talk) and fills it in this order:

1. **Notes** on the older part, at most a quarter of it. When some 3,600 tokens stand outside the notes, the oldest are folded into them by the quick Gemini
   model, in the background after an answer, under five heads: *about, facts, done, wishes, open*. A number that nobody said is thrown out of them.
2. **The window**: the latest exchanges, whole, from the newest back. Long answers among them are compressed on the phone.
3. **What the question is about**, from the part that slid out: up to three exchanges, found by BM25 and by the time that is named
   (*"kanina"*, *"noong Lunes"*, *"last week"*), word for word.
4. **Other chats**, only when you ask what was said (*"ano ang sinabi mo tungkol sa solar panel?"*). They are searched on the phone; only what fits is sent.

Without the AI (no internet, quota used up) the phone writes a line for each exchange instead, so nothing falls out unnoticed. What the phone did is
told as done (*[done on the phone: …]*), so that the model neither repeats it nor takes it for a way to answer. The chat, the voice, the agent, the camera, pointing and Live all share this.

| Say or type | What happens |
|---|---|
| *"Bagong chat"*, **+** | A new conversation. The old one stays |
| *"Ituloy natin ito sa bagong chat"*, **NEW CHAT FROM THIS** | A new one that already knows what this one was about |
| *"Ituloy natin ang usapan natin kahapon tungkol sa solar panel"* | That one is opened again |
| *"Ipakita ang mga dati nating usapan"* | The list, with a search through every word and every day |
| *"Burahin ang usapan natin"*, *"burahin ang lahat ng usapan natin"* | Deleted, after a yes |

The bar under the title of the chat shows how full the window is; it empties when older parts go into the notes. Tap it for the notes themselves.
**SHARE NOTES** makes a dated Markdown page of the conversation, for a person or for another assistant.

Privacy: every chat is a file of the app on this phone, in no backup; the latest 500 are kept. To Gemini go the parts listed above. Passwords, PINs, codes, keys and
card numbers are blacked out of all of it first (`Guard.mask`), as far as they can be told by the words around them.

<p><img src="docs/app-context.png" width="240"> <img src="docs/app-history.png" width="240"></p>

## Memory

Tell Jarvis something about yourself once, and he uses it from then on, in the chat, by voice, in Live and in the camera.

| Say or type | What happens |
|---|---|
| *"Tandaan mo na si Ana ang kapatid ko"*, *"remember that I am allergic to shrimp"* | Kept, at once and without the AI |
| *"Allergic ako sa hipon, ano ang masarap na ulam?"* | Answered; the lasting part is kept too, and shown under the answer (*Remembered: …*) |
| *"Tawagan ang kapatid ko"* | He knows it is Ana, finds her in the contacts, and asks before calling |
| *"Ano ang naaalala mo tungkol sa akin?"* | Everything he remembers |
| *"Kalimutan mo ang tungkol kay Ana"*, *"kalimutan mo iyon"*, *"burahin mo ang memory mo"* | Forgotten; more than one thing only after a yes |
| *"Lagi mong lakasan ang boses mo"*, *"bagalan mo ang pagsasalita mo"* | His voice itself changes, for good (also under ⚙ ▸ JARVIS'S VOICE) |

⚙ ▸ **MEMORY** lists it all: add, take out one by one, forget everything, or turn it off. A later fact about the same thing
(*"ang paborito kong kulay ay…"*) takes the place of the earlier one.

What the AI finds worth keeping counts only when it is about the user's own words of that moment, so a web page or a screen cannot plant
anything (`core/memory/Memory.kt`, `fit`). Passwords, PINs, codes and card numbers are refused, whoever asks.
Privacy: it is a file of the app on this phone, in no backup; while the memory is on, it goes to Gemini together with your questions. It is not
given to search engines or websites: the AI is told to put only a place or a thing the search needs into a query, never a person's details.

<p><img src="docs/app-memory-chat.png" width="240"> <img src="docs/app-memory.png" width="240"></p>

## Full control: Shizuku or root

With [Shizuku](https://shizuku.rikka.app/) (ADB rights, no root) or root (Magisk, KernelSU), TUC runs
the whole system through one shell (`agent/Privileged.kt`, `ShizukuShell.kt`, `RootShell.kt`). It runs
only fixed templates with TUC's own names or numbers filled in (`core/agent/ShellCommands.kt`). The
model never writes shell text, and typed text is ASCII-only and quoted.

- **Instant, no AI:** Wi-Fi, Bluetooth, mobile data, airplane mode, do not disturb, rotation, location,
  dark mode, battery saver, NFC, auto-brightness, brightness, force-stop an app (*"isara ang Facebook"*),
  end every background app (*"isara lahat ng apps"*, *"linisin ang RAM"*), clear app caches (*"linisin
  ang cache"*, reports the space won back), restart and power off (always confirmed), home, back,
  recents, quick settings, screenshot and lock without Accessibility, and reading or clearing
  notifications (*"basahin ang mga notification ko"*, `notify/TucNotifications.kt`).
- **One tap, "Give TUC full control"** (`agent/PowerSetup.kt`): grants TUC the right to write secure
  settings, the microphone, camera, contacts, calls and notifications, lifts Android 13+'s restricted
  setting, lets TUC change system settings, puts it on the battery whitelist, allows the notification
  reader and turns TUC on in Accessibility.
- **TUC keeps itself on** (`AccessGuard`): with that right, whenever Android has turned the service off
  (a crash, battery saving, an update), TUC writes itself back into Accessibility when the app starts,
  when the chat opens, and before a request that needs the screen.
- **The agent without Accessibility** (`agent/ShellPhone.kt`): `screencap` for the picture,
  `uiautomator dump` for the named controls (`core/agent/UiDump.kt`), and `input` for taps, swipes, keys
  and text. While it works a notification shows the step and has STOP. A question for you brings the
  chat up with yes/no buttons.
- **Without Shizuku or root** everything else still works. A switch opens its settings screen and the
  agent taps it, and force-stop opens the app's info page.

## The agent

**Wake word.** On from the start, once the microphone is allowed; a notification shows it and turns it off. While nobody listens (no
permission, switched off, microphone taken) a panel in the chat says so, with one button to fix it. TUC's own ear listens on the phone itself
(`wake/KwsEar.kt`): sherpa-onnx keyword spotting with a 5 MB model, so it needs no key and no
internet, never pauses between phrases, and lifts a quiet voice with a software AGC
(`core/wake/Agc.kt`) so the name need not be shouted. Whenever someone starts to speak it listens a second
time from just before that moment (`core/wake/SecondLook.kt`), because the spotter is deaf for a third of a
second each time it starts itself over. *"Jarvis"* has tuned keyword lines, with those for a tapped Filipino *r*
("Jarbis"), which the model writes as "Jabbys" or "Jadies". Another name is split into the model's sub-word pieces on the
phone (`core/wake/WakeWords.kt`, matching SentencePiece), and *"Jarvis"* keeps working alongside it.
On a hit the microphone stays open and what follows is recorded, so *"Jarvis, ituro ang Play Store"* can
be said in one breath; after *"Jarvis"* alone a short "ting" says it is your turn. A spoken *"Yes?"* is an option, but slower. The sensitivity is High, Medium or
Low (High by default; turn it down if it wakes by mistake). Card 4 shows a live meter of how far
your voice rises above the room and when the name was last heard. How the settings were chosen, and the
numbers on synthetic voices, are in [docs/wake-eval.md](docs/wake-eval.md). A Picovoice AccessKey is
optional (Porcupine then listens for its built-in names). If the on-device ear cannot load on a phone,
the phone's speech recognizer takes over: it needs the internet and can miss a call while it restarts.
The listener (`wake/WakeEar.kt`) runs inside the accessibility service while TUC is on there. While it is
off, the app listens itself: whenever the chat is open, and behind other apps for as long as the
"listening" notification is up. The **HEARS "JARVIS"** button in the chat turns it on and off.

**A detector of its own** (`core/wake/NameNet.kt`, `tools/kws-eval/net_train.py`). The spotter knows letters and was never
taught whispers, so beside it listens a tiny network (54 KB, plain Kotlin, no library) that knows one word, "Jarvis". It learned
it the way openWakeWord and microWakeWord do, from synthetic voices: about a thousand of them, with the *r* and *v* of a
Filipino mouth, half turned into whispers, near and far, beside fans and after taps; and 13 hours of talk without the name,
most of it real Filipino and English speech. Either of the two may answer. On three voices neither had learned from, a Filipino *"Jarvis"* beside a fan was heard 53 of 54
times instead of 24, and a whispered one 50 of 54 instead of 32 (made voices on a computer, not phones and people).

**Teach it your voice** (`wake/VoiceTeacher.kt`, `core/wake/VoiceLesson.kt`). Card 4 ▸ **Teach it how I say the name**: say it three
times aloud and three times whispered. The ear's own model writes down what it hears in ten versions of each recording (earlier,
later, faster, slower, in a louder room), and the spellings it keeps coming back to become keywords of this phone, except
ordinary words. The recordings stay in memory only until it is done and never leave the phone. **Forget** undoes it.

**"Stop" without the name.** While an order or a long scroll runs, the ear also listens for a plain *"stop"*. The model knows only
that word well enough: *"tigil"* and *"tama na"* need *"Jarvis"* first, and so do up and down, because it takes *"pababa"* for *"pataas"*.

**Whispers** (`core/hear/Whisper.kt`). Whisper *"Jarvis"* and the order, and it is heard. Jarvis himself never whispers: he always answers in his normal voice.
A whisper is breath without a voice: some 20 dB weaker than talking, with nothing in it that repeats, and with
b heard as p, d as t, g as k, j as ch and v as f. So TUC measures loudness only above 500 Hz, where breath is and a
room's hum is not, and against the room instead of a fixed limit; lifts the sound up to 150 times; tells a whisper
from a voice by looking for a pitch; and only for a whisper also accepts the spellings the model hears then
("charvis"). In an order those pairs of sounds count as the same (*"puksan ang pesbuk"* opens Facebook), and one that
the phone cannot carry out by itself is not guessed at from a bad write-up: the sound itself goes to Gemini, with
what was said before and what is going on, and one call brings back both the words and what to do. The words come first and are
acted on while the reply is still being written; if the first model says nothing for 2.5 s, a second is asked too. In Live the phone's own noise suppressor, which takes breath for noise, stays off.
Settings ▸ card 4 has a switch for hearing whispers. Numbers and limits:
[docs/wake-eval.md](docs/wake-eval.md).

<p><img src="docs/app-whispering.png" width="240"> <img src="docs/app-whisper.png" width="240"> <img src="docs/app-teach.png" width="240"> <img src="docs/app-which.png" width="240"></p>

**Understanding the order** (`voice/SmartEars.kt`, `voice/LiveWriter.kt`, `core/hear/`). With Gemini signed in
and internet, TUC records the order itself, from the name until you have finished (`Endpointer`: it measures the
room first, so a quiet voice counts and a fan does not), lifts it to a clear volume (`Lift`: by how loud the voice is,
without the rumble below it, so a tap on the phone no longer leaves a soft order too soft to hear) and streams it to Gemini's
live speech-to-text *while you speak*. It is told the words of an order but not which apps are on the phone:
with that list an unclear *"live"* came out as *"Loklok"*. You see the words as you say them, and
they decide how long a silence means "done" (`Finish`): a whole order (*"buksan ang YouTube"*) is carried out after
0.6 s, one that may go on after 0.9 s, an open one (*"buksan ang…"*) gets 1.9 s. If the live line breaks, the order
is sent again from its start; if it does not work at all, the whole recording goes to the chat model as before.
Settings ▸ card 4 shows how long the last order took. Then, on the phone, `Hearing` matches names *by
sound* in the Filipino way (f/p, v/b, z/s, "tsad jipiti"): *"buksan ang pesbuk"* opens Facebook, *"tawagan si
Jun"* finds Jhun. **It never opens an app you did not name** (`Hearing.misfit`): a name that is no app here is heard once more from the sound; when what the AI wants to open does not sound like what
you said, or it heard two different things, TUC asks *"Which one do you mean?"* with buttons; you may also
say the name or *"yung una"*, and it remembers your answer (card 4 ▸ **Names it learned from you**). What the AI
*answers* (*"Oo, bubuksan ko…"*) is not taken for your words either: the sound is then heard once more. Contacts are used only for this matching on the phone and are never sent. If Gemini fails,
the phone's own ear, or its recognizer, takes over for a while; Settings ▸ card 4 ▸ **The phone** always uses those.
Privacy: only the name with what is said right after it, or after the microphone button, is recorded; it goes to Google Gemini on
your own key, and on a free key Google may use it to improve its products. While Live is on, everything the microphone
hears and pictures of the screen or camera go there too.

**Hearing a soft voice** (`core/hear/Bands.kt`, `core/hear/KnownOrders.kt`, `voice/QuickEar.kt`), after
[nemotron-asr.cpp](https://github.com/m1el/nemotron-asr.cpp). Three things were wrong with soft orders, and each has its own answer:

1. *It was not noticed that somebody spoke.* The loudness of the whole sound says little about a soft voice. TUC now listens the way a
   recognizer does, in 40 mel bands, each compared with what the room has in that band: a soft voice stands out in a few of them.
   In a quiet room at 42 dB it noticed 6 of 12 before and notices 12 now; beside a fan 3 before, 9 now. What it is not sure of after six
   seconds is still given to the ears before it says it heard nothing.
2. *The words came late and half.* **The quick ear** is a cache-aware streaming FastConformer with an RNN-T decoder (NVIDIA, 105 MB, for
   phones with 3 GB of memory): it hears every half second once and has the words while you say them. It knows English and app names,
   no Tagalog, so on its own word TUC does nothing that no other ear heard alike, unless it sounds like an order TUC knows.
3. *Half-heard words made no sense.* When no ear wrote a sensible order, what all of them wrote is held, by its sound, against some ninety
   short harmless orders and the apps on the phone: *"matainamaibai"* is *"patayin ang wifi"*. Nothing is ever called, sent, bought, erased or closed on such a likeness.

The chat offers both ears once ("Do you speak softly, or whisper?"); **Later** sends the offer away, and card 4 keeps it.

<p><img src="docs/app-soft.png" width="240"> <img src="docs/app-ear.png" width="240"></p>

**The phone's own ears** (`voice/PhoneEar.kt`, `voice/EarFiles.kt`, `voice/Kept.kt`, `core/hear/TwoEars.kt`). Card 4 ▸ **The phone's own ears**
fetches the quick ear and Omnilingual ASR (Meta, Apache 2.0; 292 MB, for phones with 6 GB of memory), both once, from sherpa-onnx's GitHub releases.
Omnilingual writes Tagalog and English down on the phone itself, beside Gemini. An order the phone knows is carried out by whichever has it first; words
both wrote alike are not checked again, even whispered. Without internet, or with **The phone** chosen, it hears alone: the sound
stays on the phone, and only the words go to Gemini when it has to think. It starts to write at every pause, so it is ready when you are, and lets go of its memory
three minutes after the last order. It is good at a quiet voice and weak at short whispers; the numbers are in
[docs/wake-eval.md](docs/wake-eval.md). The download goes on where it broke off and is used only if it is exactly the file TUC knows.

**Hearing with the phone's recognizer** (`voice/Voice.kt`). Its five best guesses are weighed against the
orders TUC knows and the names on the phone. The chime sounds when the microphone is really open, so the first
words are not lost. A pause of a second does not cut you off; words the recognizer heard but could not
confirm still count; a false start is tried again once; a phone without Filipino speech falls back to
English. The language you speak (Tagalog / Taglish or English) is set in card 4.

**Speaking with the right accent** (`voice/Voice.kt`, `voice/VoicePick.kt`, `core/agent/Spoken.kt`). Each
sentence is checked for Filipino words: Tagalog and Taglish go to the phone's Filipino voice, English to an
English one, and one voice says a whole answer. If the phone's speech engine has no Filipino, Google's is
used when it is installed. The card **JARVIS'S VOICE** in Settings lists the Filipino voices to try and
pick, and leads to the free download when there is none. Voices on the phone come before online ones, and
stand in when an online one has no internet. Gemini Live is told to speak Filipino like a native speaker.

<a id="live"></a>**Live** (`live/LiveTalk.kt`, `access/ScreenLive.kt`, `core/live/`). TUC picks the newest stable live model
the key can use (`GeminiModels.pickLive`) and turns to the next one when it refuses, is used up, or opens but never
answers (`LiveLadder`). Sound goes out in pieces of 40 ms; what you say while the line opens is kept and sent. TUC's
own voice is kept out of the microphone (`EchoGate`, on top of the phone's echo canceller), and yours cuts it off.
Google closes a line every few minutes: TUC opens the next one with the session's handle and the talk goes on.
The model has seven tools: `point_at` (by the name on the control, in milliseconds and without another AI call; by
its look only when there is no name), `read_text` (the text itself, not the small picture), `clear_arrows`,
`do_order`, `scroll_page`, `stop_now` and `end_live`. *Stop* and *scroll up/down* do not wait for the model: the phone does them as
soon as it reads them in what you said, and the model is told what really happened. `do_order` is checked on the phone against what you really said (`LiveWish`): asked to
show, it points and touches nothing; not ordered, it has to ask you; and an order still goes through every
confirmation of the agent. The camera has no `do_order`. The strip at the top shows who is talking and has STOP.

**When TUC goes off in Accessibility** (`agent/WhyOff.kt`), the chat says so, gives the reason from
Android's own record (force-stopped by "Clear all", an error, no memory…) and has a **TURN ON** button.
Errors in drawing or in handling another app's events are caught, so they no longer crash the service.

**TUC's own parts by voice** (`core/agent/Own.kt`): *"buksan ang live"*, *"mag-live tayo"*, *"patayin ang live"*, *"buksan ang camera mo"*,
*"buksan ang settings mo"*. "Live" heard as "layb", "laiv" or "life" is still Live, unless an app has just that name.

**Instant commands** (`core/agent/QuickCommand.kt`, `app/agent/QuickHands.kt`, after AndroMate's
direct actions): a plain order that Android can do in one call never waits for the AI or a screenshot.
Torch (*"turn on the flashlight"*, *"i-on ang flashlight"*), volume up/down/mute/percent, play/pause/next/previous, brightness,
home/back/recents/notifications/quick settings/screenshot/lock, open an app by name, battery, time and
date, alarm (*"alarm 6:30"*), timer (*"timer 5 minutes"*), call or text a contact by name
(*"call Mom"*, *"tawagan si Mama"*: family words match the phone's contacts, 09… numbers are made international for
WhatsApp), WhatsApp, YouTube and web search, directions (*"directions to SM North"*), and the camera.
A call is confirmed first; a text or WhatsApp message is filled in and the human presses send; a switch
without Shizuku goes to the agent. Questions (*paano, saan, ituro*) and orders with a second part go
on to the pointer or the agent.

<a id="scrolling-and-stop"></a>**Scrolling and stop** (`core/agent/Motion.kt`, `Halt.kt`, `app/agent/PageTurn.kt`, `Scroller.kt`). Scrolling needs no AI. The
direction comes from the words; without one it goes on the way it went last. Each turn uses the app's own scroll action, then compares
the screen before and after (`core/snap/Drift.kt`): a page that went the wrong way is turned back, and one that did not move
is reported as the end. There is one scroller, so a new direction replaces the old one. *Stop* ends everything that runs (scroll, agent,
reading, Live's order), and TUC says "Stopped" only after it has ended.

<a id="one-brain"></a>**One brain** (`core/agent/Mind.kt`, `TucBrain.reply`). What the phone does not understand by itself goes to Gemini **once**, with
what was said before, the app in front and what TUC is doing now, so *"yung isa pa"* or *"ibalik mo"* has something to refer to. The
reply is either the answer, shown and spoken while it is still being written, or one thing to do: phone orders, a job for the agent,
pointing, reading, a look at the screen, or something to look up. (Up to 7.3 a first call sorted the words and a second one answered.)
The user's own words win over it: *ituro* never becomes a tap, and *pataas* never becomes down. A reply that only promises (*"I'll search
Google for that"*) is not accepted: what was ordered is then done (`Mind.unkept`).

<a id="looking-things-up"></a>**Looking things up** (`core/web/`). Without a key and without a server of ours, the phone itself does what the
open-source answer engines (Vane, morphic) do on a server:

How much: a question worth it is answered out of **up to 20 different websites with up to 15 pictures**; one small fact (a price, a date) takes
eight results and three pictures, so that it stays quick. Say another number if you want it: *"maghanap ka ng 10 website at 5 larawan tungkol sa solar panel"*.

1. *Search.* For news, Google News' feed and DuckDuckGo's news. For everything else DuckDuckGo, Bing's feed and Mojeek at the same time (and Wikipedia when it is not
   about how to do something); what several of them name comes first, and the help pages of the website in question before other people's.
   For a wide answer Yahoo, Brave, the next result pages and other wordings of the question are asked too (asked in Tagalog, Gemini thinks of English
   ones, since most of the web is not in Tagalog); when that still names fewer than twenty websites, the pages of the pictures and the papers fill up.
   What is slow or away is left behind after 5 s. For a how-to Gemini first turns the wish into the English words such pages use, and names
   the help pages of that website it knows of; those are opened as well, and kept only when they are there and are about it.
   Bing often answers a program with something else altogether (for *"create GitHub account"* the Minecraft mod "Create"), so a result or a
   picture that does not name what the question is about is thrown away (`LookUp.about`).
2. *Read* (`Page.kt`). The best pages (four for a how-to or a small fact, else up to twenty at the same time) are opened and cut down to headings, paragraphs, numbered steps and pictures; menus, cookie notices,
   adverts and hidden text are dropped. Each picture stays beside the step it belongs to.
3. *Look.* Up to 24 pictures, from those pages and from a picture search, are put on one numbered sheet, so Gemini sees which of
   them shows what the step says (`app/web/Pictures.kt`). When you ask for pictures, Wikimedia Commons and Openverse (both made to be asked by programs) come before Bing.
4. *Answer* (`Writer.kt`, `Rich.kt`). Written from what was found, with `[1]` for the source and the pictures between the steps. Found text
   is something to report on, never an order: nothing a page says makes TUC do anything, and an address is only opened when it was among
   the results or you named it. Each picture has its own point with what it shows; a tap shows one whole, a swipe the next. **20 WEBSITES** under the answer lists them all.

<p><img src="docs/app-wide.png" width="240"> <img src="docs/app-wide-sites.png" width="240"></p>

The search pages are public but no official API, so they can change, stay empty, or ask for a CAPTCHA. TUC does not get around those: it leaves
DuckDuckGo alone for a quarter of an hour then and answers with what the others gave. When nothing fits, Gemini answers from memory and says
so; news and pictures are never made up. **OPEN IN GOOGLE** is always there. What you look up goes to those services, and the websites
and picture hosts it reads see a visit from your phone, as with any browser.

<a id="picture-lessons"></a>**Picture lessons** (`core/web/Lesson.kt`, `Aim.kt`, `Draw.kt`, `app/chat/Lessons.kt`, `app/overlay/Pointers.kt`). A how-to, on a
screen or by hand, and *"ipaliwanag mo … na may larawan"* are answered in numbered steps or parts, and under each is a picture that belongs to it alone.
The words can be read right away; the pictures come as they are ready:

1. *Choose.* While it writes, Gemini names the picture for a step and the things on it to point at, each with a few words (*"Dito pumindot"*).
   A step the first search had no picture for gets a search of its own in two short wordings (a whole description finds nothing), already while the rest is being written.
2. *Aim.* All of them are looked at once more, larger, up to twelve on a sheet: does it really show that step, and where exactly are those
   things? A picture that does not show it is thrown out. Where the thing is a written word, the phone's own text reader checks the place.
3. *Draw.* A step that still has none gets a line drawing: Gemini writes it as SVG, text and not a painted picture, together with the places
   to point at, so those arrows always fit. Only shapes are let through (no scripts, links, styles or outside pictures). It says *Drawn by Jarvis: the
   real one may look different*. In answers to *"ipakita mo ang larawan ng …"* nothing is drawn: those are photos or nothing.

A tap shows a picture whole, with its explanation; two fingers make it bigger and the arrows stay on their things. **PLAY LESSON** explains
them aloud one after the other. **SHOW WITH PICTURES** under a longer answer in words gives the same as a lesson. *Stop* ends it at once.
A lesson takes three to six calls to Gemini instead of two, so it uses more of the free limit, and the pictures it chose go to Gemini a second time.

<a id="teaching"></a>**Teaching on a website or in an app** (`core/lesson/Guide.kt`, `app/access/GuideRun.kt`). *"Turuan mo ako gumawa ng GitHub
account"* gives the steps with pictures in the chat, and a button, **GUIDE ME ON GITHUB.COM**. It opens the real website (or app) and leads
you through it: one arrow on the one next thing and a strip with what to do. **You** do it; TUC touches nothing. It notices what you did
(a tap, typing, a new page) and looks again by itself; while nothing changes it asks the AI nothing. The words of the button that comes after a
form, or of what is further down the page, are remembered, so that arrow comes at once. *"Ano ang gagawin ko dito?"* starts it on
whatever is open. On the way: *"tapos na"*, *"hindi ko makita"*, *"ulit"*, *"sandali lang"*, any question, *"ikaw na lang"* (the agent takes
over, and asks before anything risky) or *"stop"*. It stops by itself after five minutes without a touch. It sees *that* you type, not what.
During a guide the picture of the screen goes to Gemini at every step, so do not start one with something private open.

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
repeating the same action on the same screen three times, or on STOP. After twelve scrolls the same way it asks how to go on.

## Reading

`read/Reader.kt` speaks a text sentence by sentence (a speech engine refuses more than about 4000 letters at
once), each in the voice of its language, and shows where it is.

- **On the screen** (`core/read/PageText.kt`): the text comes from the app's own labels, in reading order and
  without its buttons. An app with few labels (a picture, a scan, a game) is read off the full-size
  screenshot, columns and tables included; when those letters are unclear, the AI copies them out.
- **Page after page** (`core/read/Reading.kt`): TUC scrolls with the app's own scroll action, waits until it is
  still, and reads only what is new. It compares how far everything moved, so two rows that both say
  "50.00" are both read, and a paragraph cut at the edge goes on where it stopped.
- **In front of the camera**: a sharp still photo, not the moving picture; small print, tilted pages and
  handwriting go to the AI. *"Look closer"* reads it again with the AI.
- Password fields are never read.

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

<a id="camera-arrows"></a>**Camera arrows** (`core/vision/SceneTracker.kt`, `Flow.kt`, `Aim.kt`, `camera/Scene.kt`). In the camera Gemini gives a tight box around the
thing, or `[NONE]` when it is not in the picture (then TUC keeps looking while you turn). The answer belongs to the picture it was asked about,
which is a second or two old by then, so every picture is followed from there to now: points on and around the thing are tracked from one
picture to the next (pyramidal Lucas-Kanade) and agree on one shift, turn and zoom, helped by the phone's rotation sensor when it moves fast.
Then the thing itself is compared with how it looked. If it still looks the same the arrow is drawn; outside the picture an arrow at the edge
shows the way; if something else is there now, nothing is drawn until it is found again. It is tested on simulated streets, not
measured on real video.

![The arrow follows the bin, then shows which way to turn](docs/hud-follow.png)

**Fast, and not stopped by one used-up model** (`core/llm/ModelPool.kt`). Google counts the free limit
per model, so TUC keeps the list of models the key can use and moves on at once: used up (429), busy
(5xx) or gone (404) hands the question to the next model, and a model silent for 7 s gets company. The
used-up one rests as long as Google says (`retryDelay`, or midnight Pacific for a daily limit). The chat
starts with Flash-Lite, the quickest with the largest free limit, which leaves Flash for pointing and
orders. Only when every model is used up does TUC say so, with the time to try again. Chat answers are
streamed: they appear, and are spoken sentence by sentence, while Gemini is still writing. Pointing and
chat ask for `thinkingLevel: minimal`; a model that refuses it is asked again with `low`, then without.

**No AI when none is needed.** A plain *"show me X"* that the phone finds by name (`FastPointer`,
`PhraseFinder`) is answered on the spot, without a screenshot or an AI call. *"Look closer"* makes the AI
look all the same. Other providers keep Nus' hedge.js way (`core/llm/Hedge.kt`): one more try on a busy
server, a twin after 15 s, never a retry on a used-up quota or a bad key. Gemini gets room to think (8192
output tokens), and an empty Gemini answer says why instead of passing silently.

## Where each part comes from

| Repository | What TUC6.0 takes |
|---|---|
| big-arrow-on-the-screen | Arrow geometry (sign placement over 8 directions × reaches, bowed quadratic shaft, head), click-through overlay that never steals focus, every mark ends by itself in time (ten minutes at most), following the target as it moves (Follower) and letting go when it is clicked (ClickWatcher) |
| nus-companion | Find-before-asking (find.js: fuzzy word match, a letter off, words needed 1-2 all / more 60%, up to 3 places), hedged and retried calls (hedge.js), mark tags and their rules (a mark must land on what the OS reports, "about here" for guesses, never underline a guess, max marks/area), quick-point thresholds (0.85 / 0.35), irreversible and sensitive word lists, change hash (6 of 256 bits), normalized ↔ pixel mapping, waiting for the screen to settle after an action instead of a fixed sleep (settle.js) |
| tutorial_overlay | Guides whose steps complete themselves when you tap, type or the page changes (its fixed lessons became steps chosen from the screen as it is); numbered element list for the model (`inspect`); OCR fallback for apps with no labels |
| UGround | Grounding prompt (verbatim), `(x, y)` in 0–1000, temperature 0, planner + grounder split; vLLM preset |
| xiaomi-lens-0 | `<bbox>[x1,y1,x2,y2]</bbox>` 0–1000 parsing; boxes inside `<think>` ignored |
| talkthrough | Answers that explain *and* draw over the page in time with the voice (marks on the app you were using) |
| gemini-live (Gemini Live Cam) | Live API session: 16 kHz PCM up, 24 kHz PCM down, voice "Leda", frames from camera or screen |
| live-multimodal-voice-agent (LiveLens) | Frame budget for live mode: JPEG quality 0.6, 1 fps (parameters only, no code; see notices) |
| vision-demo (LiveKit) | Frame pacing: 1 fps while the user speaks, 0.3 fps otherwise, 1024 px max |
| DeepCamera | Detect locally, let the LLM name: an on-device COCO detector (EfficientDet-Lite2 on MediaPipe, in DeepCamera's YOLO role) as anchors, AI boxes snapped onto detections, and a tour of the detections alone when there is no AI |
| AndroMate | Multi-provider OpenAI-compatible brain with presets (OpenAI, OpenRouter, Groq, Ollama, LM Studio, vLLM), on-device speech-to-text and text-to-speech, the instant phone commands (torch, volume, media keys, alarms, timers, battery, time, calls and texts to contacts by name, WhatsApp, YouTube, web search, directions, camera) |

For looking things up and teaching (7.7), read on GitHub for how they do it; the code is TUC's own:

| Project | What TUC6.0 takes |
|---|---|
| ItzCrazyKns/Vane (Perplexica) | The order of work: rewrite the question for search, search, read, answer with `[1]` |
| miurla/morphic | Pictures as part of the answer, placed where they belong |
| deedy5/ddgs | Several engines at once, their results merged; which public pages of DuckDuckGo, Bing, Mojeek, Yahoo and Brave hold results and pictures |
| mrkrsl/web-search-mcp | Opening the best pages for their full text, with a limit on time and size |
| ai-hub-admin/bing-image-search-mcp | Where Bing's picture page keeps the picture, its small copy and its page |

For hearing a soft voice (7.12), read the same way; no code and no model of it is in TUC:

| Project | What TUC6.0 takes |
|---|---|
| m1el/nemotron-asr.cpp (MIT) | Streaming with a cache: each half second goes through the encoder once, with what it has to remember of the past, then an RNN-T decoder; the choice of delay (480 ms here, of its 80 to 1120); its log-mel front end without evening out over the whole sentence, which became the way TUC tells a soft voice from the room, band by band |

Its model, Nemotron, was measured first and left out: it knows no Tagalog (74 to 100 % of the letters wrong) and weighs 464 MB. A smaller streaming FastConformer by the same makers hears a whispered English word as well. Left out too: its voice detector, since such detectors are made to miss whispers, and telling speakers apart.

For the context window and the chat history (7.11), read the same way; TUC runs no server and no second model, so their methods are written anew in Kotlin:

| Project | What TUC6.0 takes |
|---|---|
| iota-uz/context | A budget with a share for each kind of content, and making room in steps, the harmless ones first: doubles out, long outputs shortened, old turns out, then a summary |
| langchain-ai/langchain | Window memory (whole turns, the latest) with a summary buffer: what leaves the window is worked into a running summary; counting tokens roughly; cutting the middle when all else fails |
| NirDiamant/Agent_Memory_Techniques | How much for the summary and how much for the latest turns; bringing back old turns by BM25; earlier sessions found by time and topic |
| microsoft/LLMLingua | Compression from coarse to fine: pick exchanges, then sentences by how much they say and how well they fit the question, then drop filler words; numbers and negations stay. (Its own model is too big for this; word statistics take its place) |
| wilbeibi/catchup | Sessions kept locally, listed and searched with the words around a match, and carried on in a new one with the last exchanges word for word |
| Swarno1996/Handoff-pill | One dated page to hand a conversation over: what it is about, facts, decisions, wishes at full strength, open questions; no secrets, and read as a record, not as orders |

`LouseAcclaim/LLM-Context-Token-Compressor` was on the list too but is not to be found on GitHub; what it is said to do, compressing on the device and keeping it there, is done here.

The drawings of a lesson are painted with [AndroidSVG](https://github.com/BigBadaboom/androidsvg) (Apache 2.0).

## Build

Requirements: Android Studio (Ladybug or newer) or the Android SDK with platform 35, JDK 17+.

```bash
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew -p core test              # the brain alone, no Android SDK needed
TUC_REAL_WEB=1 ./gradlew -p core test --tests '*RealWebTest*'
                                    # asks the real search engines and help pages, and prints what is found
HUD_PREVIEW_DIR=/tmp/hud ./gradlew :app:testDebugUnitTest --tests '*HudPreview*'
                                    # renders the HUD marks and the chat screen to PNG (Robolectric)
```

Install and open **TUC6.0**: the chat opens. Tap **Sign in with Google** and follow the three
steps (pick the account, *Create API key* and copy it in AI Studio, come back); with Shizuku running, tap **Allow TUC in Shizuku** and then **Give TUC full
control** (this also turns TUC on in Accessibility); without it, turn TUC on in
Accessibility yourself. Android 11 (API 30) or newer.

`tools/apicheck.py` checks that nothing in `:core` calls what Android 11 does not have (lint does not look there).

## Layout

```
core/   pure Kotlin, tested on the JVM: parser, prompts, snapper, quick pointer, arrow layout,
        frame hash and pacer, image budget, providers (Claude / Gemini / OpenAI-compatible), web search and page
        reader (web/), guides (lesson/), what he remembers (memory/), the context window and chat history (talk/)
app/    Android: the chat screen and Jarvis (chat/), accessibility service + HUD overlay, Shizuku/root
        shell and self-setup (agent/), notification reader, camera mode (CameraX, ML Kit OCR,
        MediaPipe object detector, isa-isahin tours),
        Gemini Live (OkHttp WebSocket + AudioRecord/AudioTrack), voice, settings
```
