package com.tuc6.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.voice.EarFiles
import com.tuc6.app.voice.EarPack
import com.tuc6.app.voice.PhoneEar
import com.tuc6.app.voice.QuickEar
import com.tuc6.app.voice.QuickEarFiles
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.PowerSetup
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.RootShell
import com.tuc6.app.agent.ShizukuShell
import com.tuc6.app.wake.VoiceTeacher
import com.tuc6.app.wake.WakeService
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.LlmClient
import com.tuc6.app.brain.GoogleLink
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings, behind ⚙ in the chat: pick an AI and paste its key (and test it), give TUC full control
 * through Shizuku or root, turn on TUC over your apps, the wake word. Everything else hides under
 * "Advanced". Settings save themselves.
 */
class MainActivity : AppCompatActivity() {
    private val s get() = tuc.settings
    private lateinit var keyResult: TextView
    private lateinit var serviceState: TextView
    private lateinit var serviceButton: HudButton
    private lateinit var micState: TextView
    private lateinit var preset: Spinner
    private lateinit var key: EditText
    private lateinit var kind: Spinner
    private lateinit var base: EditText
    private lateinit var model: EditText
    private lateinit var useGrounder: CheckBox
    private lateinit var gBase: EditText
    private lateinit var gKey: EditText
    private lateinit var gModel: EditText
    private lateinit var liveKey: EditText
    private lateinit var liveModel: EditText
    private lateinit var language: EditText
    private lateinit var speak: CheckBox
    private lateinit var wakeSwitch: HudButton
    private lateinit var wakeName: EditText
    private lateinit var picoKey: EditText
    private lateinit var shizukuState: TextView
    private lateinit var wakeState: TextView
    private lateinit var teachButton: HudButton
    private lateinit var ownEarButton: HudButton
    private lateinit var ownEarStop: HudButton
    private lateinit var ownEarState: TextView
    private lateinit var forgetButton: HudButton
    private lateinit var teachState: TextView
    private lateinit var namesState: TextView
    private lateinit var namesForget: View
    private var teachNote = ""
    private val teacher by lazy { VoiceTeacher(this, ::lesson) }
    /** How the last order was heard, and how fast. */
    private lateinit var earsState: TextView
    private lateinit var sayReply: CheckBox
    private lateinit var contactsButton: HudButton
    private lateinit var voiceState: TextView
    private lateinit var voiceList: LinearLayout
    private lateinit var voiceGet: HudButton
    private val voiceButtons = mutableListOf<Pair<String, HudButton>>()
    private lateinit var voice: com.tuc6.app.voice.Voice
    private val languageButtons = mutableListOf<Pair<String, HudButton>>()
    private val earsButtons = mutableListOf<Pair<Boolean, HudButton>>()
    private val holdButtons = mutableListOf<Pair<Int, HudButton>>()
    private val stoppedWhy by lazy { com.tuc6.app.agent.WhyOff.last(this) }
    private val sensitivityButtons = mutableListOf<Pair<com.tuc6.core.wake.WakeSensitivity, HudButton>>()
    private lateinit var crashState: TextView
    private lateinit var batteryButton: HudButton
    private val ticker = object : Runnable { override fun run() { refreshStates(); window.decorView.postDelayed(this, 700) } }
    private lateinit var shizukuButton: HudButton
    private lateinit var headState: TextView
    private lateinit var memoryState: TextView
    private lateinit var loudBox: CheckBox
    private val paceButtons = mutableListOf<Pair<Float, HudButton>>()
    private lateinit var headButton: HudButton
    private lateinit var powerState: TextView
    private lateinit var powerResult: TextView
    private lateinit var rootButton: HudButton
    private val shizukuListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refreshStates() } }
    private val presetNames = ProviderConfig.PRESETS.keys.toList()
    private lateinit var googleState: TextView
    private lateinit var googleButton: HudButton
    private lateinit var googleMore: LinearLayout
    private lateinit var smartBox: CheckBox
    private val link = GoogleLink(this) { st -> onGoogle(st) }
    /** What the brain fields were filled from: save() writes them back only when the user changed them. */
    private var shownBrain: ProviderConfig? = null
    private var shownLive: Pair<String, String>? = null
    private var skipPreset = false
    private val kinds = ProviderKind.entries.map { it.name }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voice = com.tuc6.app.voice.Voice(this)
        window.statusBarColor = Hud.GLASS_DEEP
        window.navigationBarColor = Hud.GLASS_DEEP
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(page()) })
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) }
    }

    override fun onDestroy() { runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }; voice.release(); super.onDestroy() }

    override fun onResume() { super.onResume(); voice.refresh(); window.decorView.post(ticker) }
    override fun onPause() { super.onPause(); window.decorView.removeCallbacks(ticker); save() }
    override fun onStop() { link.onLeave(); if (teacher.running) { teacher.cancel(); teachNote = "" }; super.onStop() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) link.onFocus() }

    private fun onGoogle(st: GoogleLink.Status) {
        if (st.ok == true) fillBrain()
        refreshGoogle(st)
    }

    /** The brain card: who is signed in and which Gemini thinks, or how to sign in. */
    private fun refreshGoogle(st: GoogleLink.Status? = null) {
        val b = s.brain
        val signedIn = s.geminiReady
        googleButton.text = if (signedIn) "Sign in with another Google account" else "Sign in with Google"
        googleButton.glyph = Glyph.PERSON
        googleButton.setTextColor(if (signedIn) Hud.TEXT_DIM else Hud.CYAN)
        googleMore.visibility = if (signedIn) View.VISIBLE else View.GONE
        val now = when {
            signedIn -> "✓ GEMINI: ${GeminiModels.pretty(b.model).uppercase()}" + s.googleAccount.takeIf { it.isNotBlank() }?.let { "\n✓ GOOGLE: $it" }.orEmpty()
            b.apiKey.isNotBlank() -> "○ Now thinking with ${b.model} (another AI). Sign in with Google to use Gemini."
            else -> "✗ No brain yet. Sign in with Google: it is free to start, no card needed."
        }
        googleState.text = listOfNotNull(st?.text, now.takeUnless { st?.ok == true }).joinToString("\n")
        googleState.setTextColor(when {
            st?.ok == false -> Hud.AMBER
            st != null && st.ok == null -> Hud.TEXT_DIM
            signedIn -> Hud.CYAN
            else -> Hud.AMBER
        })
    }

    /** Puts the saved brain back into the advanced fields (after signing in, they would be stale). */
    private fun fillBrain() {
        if (!::model.isInitialized) return
        val b = s.brain
        val i = presetNames.indexOfFirst { ProviderConfig.PRESETS[it]?.baseUrl == b.baseUrl }.coerceAtLeast(0)
        if (preset.selectedItemPosition != i) { skipPreset = true; preset.setSelection(i) }
        kind.setSelection(kinds.indexOf(b.kind.name)); base.setText(b.baseUrl); key.setText(b.apiKey); model.setText(b.model)
        liveKey.setText(s.geminiLiveKey); liveModel.setText(s.geminiLiveModel)
        shownBrain = brainConfig(); shownLive = s.geminiLiveKey to s.geminiLiveModel
    }

    /** On in Accessibility settings, even before (or between) its connections. */
    private fun serviceEnabled(): Boolean {
        val list = SystemSettings.Secure.getString(contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return list.split(':').any { it.startsWith("$packageName/") }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); refreshStates()
    }

    private fun refreshStates() {
        showVoices()
        val connected = TucAccessibilityService.instance != null
        val on = connected || serviceEnabled()
        serviceState.text = when {
            connected -> "✓ ON: TUC can see the screen and point at it." + if (PowerSetup.canWriteSecure(this)) " It turns itself back on if Android turns it off." else ""
            on -> "⟳ ON in settings, still connecting… If it takes long, turn TUC6.0 off and on again in Accessibility."
            else -> "✗ OFF: open Accessibility, pick TUC6.0 and turn it on."
        }
        serviceState.setTextColor(if (on) Hud.CYAN else Hud.AMBER)
        serviceButton.text = if (on) "Open Accessibility settings" else "Turn on TUC ▸"
        serviceButton.glyph = if (on) Glyph.GEAR else Glyph.POWER
        val free = getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        batteryButton.text = if (free) "Battery saver will not stop TUC" else "Don't let battery saver stop TUC ▸"
        batteryButton.glyph = if (free) Glyph.CHECK else Glyph.BATTERY
        batteryButton.setTextColor(if (free) Hud.TEXT_DIM else Hud.AMBER)
        val head = tuc.head
        val known = tuc.memories.all.facts.size
        memoryState.text = if (!s.memoryOn) "○ Off" else if (known == 0) "● On. Nothing yet." else "● On. He remembers $known thing${if (known == 1) "" else "s"}."
        if (loudBox.isChecked != s.loudVoice) loudBox.isChecked = s.loudVoice
        for ((pace, b) in paceButtons) { val on = s.voicePace == pace; b.setTextColor(if (on) Hud.CYAN else Hud.TEXT_DIM); b.glyph = if (on) Glyph.DOT else Glyph.RING }
        headState.text = when {
            !head.on -> "○ OFF"
            head.lacks -> "⚠ ON, but Android does not let it float yet: allow \"Display over other apps\" for TUC6.0."
            else -> "✓ ON: go to any app and tap it."
        }
        headState.setTextColor(if (!head.on) Hud.TEXT_DIM else if (head.lacks) Hud.AMBER else Hud.CYAN)
        headButton.text = if (!head.on) "Turn the bubble on" else if (head.lacks) "Allow the bubble ▸" else "Turn the bubble off"
        headButton.glyph = if (!head.on || head.lacks) Glyph.BUBBLE else Glyph.STOP
        headButton.setTextColor(if (head.on) Hud.AMBER else Hud.CYAN)
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val ear = tuc.jarvis.ear
        val wake = s.wakeOn && mic
        wakeSwitch.text = if (wake) "Turn off \"${s.wakeName}\"" else "Turn on \"${s.wakeName}\""
        wakeSwitch.glyph = if (wake) Glyph.STOP else Glyph.MIC
        wakeSwitch.setTextColor(if (wake) Hud.AMBER else Hud.CYAN)
        val err = ear?.lastError.orEmpty()
        wakeState.text = when {
            !wake -> "○ Not listening. Tap Turn on, then say: \"${s.wakeName}\"."
            ear == null -> if (mic) "⟳ Starting to listen…" else "⚠ The microphone is not allowed yet: tap Turn off, then Turn on, and allow it."
            err.isNotBlank() -> "⚠ $err\nEar: ${ear.engine}" + levelLine(ear.level, ear.whisper) + heardLine(ear.lastHeard, ear.heardAt)
            else -> "✓ Listening with ${ear.engine}. Say: \"${s.wakeName}\"" + levelLine(ear.level, ear.whisper) + heardLine(ear.lastHeard, ear.heardAt)
        }
        val learned = s.learned
        teachButton.text = if (teacher.running) "Cancel" else if (learned == null) "Teach it how I say the name" else "Teach it again"
        teachButton.glyph = if (teacher.running) Glyph.CROSS else Glyph.PERSON
        forgetButton.visibility = if (learned == null || teacher.running) View.GONE else View.VISIBLE
        val names = s.namesLearned
        namesState.text = if (names.isEmpty()) "When it is not sure which app you said, it asks, and remembers your answer here. Nothing yet."
        else names.entries.toList().takeLast(12).joinToString("\n") { "\"${it.key}\" is ${it.value}" }
        namesForget.visibility = if (names.isEmpty()) View.GONE else View.VISIBLE
        teachState.text = teachNote.ifBlank {
            if (learned == null) "If it does not hear you well, do this once, about 30 seconds: say \"${s.wakeName}\" 3 times as you always do, then whisper it 3 times. TUC learns your accent on the phone itself; the recordings are not kept or sent."
            else "✓ It knows how you say \"${s.wakeName}\": ${learned.spoken.size} ways aloud, ${learned.whispered.size} whispered. If it now wakes up by mistake, tap Forget."
        }
        for ((level, b) in sensitivityButtons) {
            val chosen = level == s.wakeSensitivity
            b.setTextColor(if (chosen) Hud.CYAN else Hud.TEXT_DIM)
            b.text = level.label
            b.glyph = if (chosen) Glyph.DOT else Glyph.RING
        }
        for ((smart, b) in earsButtons) {
            val chosen = smart == s.smartEars
            b.setTextColor(if (chosen) Hud.CYAN else Hud.TEXT_DIM)
            b.glyph = if (chosen) Glyph.DOT else Glyph.RING
        }
        earsState.text = listOf(com.tuc6.app.voice.SmartEars.last, com.tuc6.app.voice.LiveWriter.trouble.let { if (it.isBlank()) "" else "Writing while you speak does not work now ($it); the recording is sent when you stop." })
            .filter { (s.smartEars || PhoneEar.usable(this)) && it.isNotBlank() }.joinToString("\n")
        earsState.visibility = if (earsState.text.isBlank()) View.GONE else View.VISIBLE
        showOwnEar()
        for ((hold, b) in holdButtons) {
            val chosen = hold == s.markHold
            b.setTextColor(if (chosen) Hud.CYAN else Hud.TEXT_DIM)
            b.glyph = if (chosen) Glyph.DOT else Glyph.RING
        }
        for ((code, b) in languageButtons) {
            val chosen = code == s.voiceLanguage
            b.setTextColor(if (chosen) Hud.CYAN else Hud.TEXT_DIM)
            b.glyph = if (chosen) Glyph.DOT else Glyph.RING
        }
        wakeState.setTextColor(if (wake && ear != null && err.isBlank()) Hud.CYAN else if (wake) Hud.AMBER else Hud.TEXT_DIM)
        val people = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        contactsButton.text = if (people) "\"Call…\" and \"Text…\" work now" else "Allow contacts and calls ▸"
        contactsButton.glyph = if (people) Glyph.CHECK else Glyph.PERSON
        contactsButton.setTextColor(if (people) Hud.TEXT_DIM else Hud.AMBER)
        val stopped = stoppedWhy.orEmpty()
        crashState.text = listOf(if (stopped.isBlank()) "" else "TUC last stopped at $stopped", if (s.lastCrash.isBlank()) "" else "TUC's last error: ${s.lastCrash}").filter { it.isNotBlank() }.joinToString("\n")
        crashState.visibility = if (crashState.text.isBlank()) View.GONE else View.VISIBLE
        shizukuState.text = when {
            ShizukuShell.ready() -> "✓ Shizuku: CONNECTED"
            ShizukuShell.running() -> "○ Shizuku: running. Tap below to allow TUC."
            s.useRoot -> "○ Shizuku: not used, root is."
            else -> "○ Shizuku: not found. Install it and start it (Wireless debugging), or use root."
        }
        shizukuState.setTextColor(if (ShizukuShell.ready()) Hud.CYAN else Hud.TEXT_DIM)
        shizukuButton.text = when {
            ShizukuShell.ready() -> "TUC is allowed in Shizuku"
            ShizukuShell.running() -> "Allow TUC in Shizuku ▸"
            else -> "How to install Shizuku ▸"
        }
        shizukuButton.glyph = if (ShizukuShell.ready()) Glyph.CHECK else Glyph.SHIELD
        rootButton.text = if (Privileged.via() == Privileged.Via.ROOT) "Root: in use" else if (s.useRoot) "Root: try again ▸" else "Use root (if the phone is rooted) ▸"
        rootButton.glyph = if (Privileged.via() == Privileged.Via.ROOT) Glyph.CHECK else Glyph.KEY
        fun mark(ok: Boolean, t: String) = (if (ok) "✓ " else "○ ") + t
        val via = Privileged.via()
        powerState.text = listOf(
            if (via != Privileged.Via.NONE) "⚡ POWER: ${via.label.uppercase()}, TUC controls the system" else "⚡ POWER: no Shizuku or root yet",
            mark(PowerSetup.canWriteSecure(this), "TUC turns itself back on in Accessibility"),
            mark(PowerSetup.notificationsAllowed(this), "Can read notifications"),
            mark(PowerSetup.batteryFree(this), "Battery saver does not stop it"),
            mark(people, "Contacts and calls"),
            mark(mic, "Microphone"),
            mark(android.provider.Settings.System.canWrite(this), "Screen brightness and rotation"),
        ).joinToString("\n")
        powerState.setTextColor(if (via != Privileged.Via.NONE) Hud.CYAN else Hud.AMBER)
        micState.text = if (mic) "✓ Microphone: allowed (for voice, optional)" else "○ Microphone: not allowed yet (optional, for voice)"
    }

    private fun page(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(48)) }
        col.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 30f, color = Hud.CYAN).apply { text = "⚙ SETTINGS" })
        col.addView(Hud.label(HudTextView(this), sizeSp = 15f, color = Hud.TEXT_DIM).apply {
            text = "The AI that does more than answer: it points at where things are on the screen or in the camera."
            setPadding(0, dp(4), 0, dp(12))
        })

        // Step 1: the brain, Gemini on the user's own Google account.
        col.addView(card("1 ▸ GEMINI BRAIN: YOUR GOOGLE ACCOUNT", Glyph.TARGET) { c ->
            c.addView(note("Jarvis thinks with Google Gemini, on your own Google account. Free to start; Google gives each account a daily free amount."))
            googleState = note("").also { c.addView(it) }
            googleButton = hudButton("Sign in with Google", Glyph.PERSON) { save(); link.start() }.also { c.addView(it) }
            c.addView(note("1  Pick your Google account.\n2  Google AI Studio opens as that account. With TUC on in Accessibility (step 2), TUC copies your key there by itself (or makes one) and comes back. Without it: tap the copy button next to a key, then come back.\n3  TUC picks the newest Gemini, tests it and clears the clipboard. Done."))
            c.addView(hudButton("Paste the key", Glyph.KEY, solid = false) { link.pasteFromClipboard() })
            smartBox = HudKit.check(CheckBox(this)).apply {
                text = "Smartest Gemini (Pro) for pointing and orders: better, but slower and with a smaller free amount. The chat stays on the quick Gemini."
                isChecked = s.geminiTier == GeminiModels.Tier.SMART; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on ->
                    s.geminiTier = if (on) GeminiModels.Tier.SMART else GeminiModels.Tier.FAST
                    if (s.geminiReady) link.connect(s.brain.apiKey)
                }
            }.also { c.addView(it) }
            googleMore = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { c.addView(it) }
            googleMore.addView(hudButton("Sign out", Glyph.CROSS, solid = false) { link.signOut(); fillBrain() })
        })

        // Full control: Shizuku or root.
        col.addView(card("FULL CONTROL: SHIZUKU / ROOT", Glyph.BOLT) { c ->
            c.addView(note("With Shizuku (or root), TUC itself turns Wi-Fi, Bluetooth, mobile data, airplane mode, dark mode, battery saver, NFC and location on and off; closes apps, frees RAM and clears caches, restarts the phone; taps and types even when Accessibility is off; and turns itself back on when Android turns it off."))
            powerState = note("").also { c.addView(it) }
            shizukuState = note("").also { c.addView(it) }
            shizukuButton = hudButton("Shizuku", Glyph.SHIELD) {
                if (ShizukuShell.running()) ShizukuShell.requestPermission()
                else startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/guide/setup/")))
            }.also { c.addView(it) }
            rootButton = hudButton("Root", Glyph.KEY, solid = false) { useRoot() }.also { c.addView(it) }
            c.addView(hudButton("Give TUC full control", Glyph.BOLT, accent = Hud.AMBER) { giveAll() })
            powerResult = note("").also { c.addView(it) }
            c.addView(HudKit.check(CheckBox(this)).apply {
                text = "Turn TUC back on when Android turns it off"
                isChecked = s.keepOn; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on -> s.keepOn = on }
            })
            c.addView(hudButton("Allow reading notifications ▸", Glyph.BELL, solid = false) {
                startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
        })

        // Step 2: the pointer over other apps.
        col.addView(card("2 ▸ TURN ON TUC OVER YOUR APPS", Glyph.POWER) { c ->
            c.addView(note("So TUC can see the screen, draw marks over other apps and, when you tell it to, tap for you."))
            serviceState = note("").also { c.addView(it) }
            serviceButton = hudButton("Turn on TUC ▸", Glyph.POWER) { startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }.also { c.addView(it) }
            batteryButton = hudButton("Don't let battery saver stop TUC ▸", Glyph.BATTERY, solid = false) {
                runCatching { startActivity(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    .onFailure { startActivity(Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }.also { c.addView(it) }
            micState = note("").also { c.addView(it) }
            c.addView(hudButton("Allow microphone and camera", Glyph.MIC, solid = false) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), 1)
            })
        })

        // The chat head.
        col.addView(card("CHAT HEAD: THE BUBBLE OVER YOUR APPS", Glyph.BUBBLE) { c ->
            c.addView(note("A small bubble over any app, only while you want it. Tap it: this same chat opens over the app, and Jarvis sees that app when you ask about it. Hold it: speak. Drag it anywhere; drag it onto the red cross to turn it off. It hides on the lock screen and while Jarvis works for you."))
            headState = note("").also { c.addView(it) }
            headButton = hudButton("Turn the bubble on", Glyph.BUBBLE) {
                val head = tuc.head
                toast(head.turn(!head.on || head.lacks))
                if (head.on && head.lacks) runCatching { startActivity(head.permission()) }
                refreshStates()
            }.also { c.addView(it) }
            if (android.os.Build.VERSION.SDK_INT >= 33) c.addView(hudButton("Add its switch to Quick Settings ▸", Glyph.POWER, solid = false) { com.tuc6.app.head.HeadTile.offer(this) })
            else c.addView(note("Its switch is also in Quick Settings: swipe down, tap the pencil and add \"TUC bubble\"."))
            c.addView(note("Or just say: \"bubble on\", \"alisin ang bubble\"."))
        })

        col.addView(card("MEMORY: WHAT HE KNOWS ABOUT YOU", Glyph.MEMORY) { c ->
            c.addView(note("Jarvis remembers what you tell him about yourself and uses it in every answer. Say: \"tandaan mo na si Ana ang kapatid ko\", \"ano ang naaalala mo tungkol sa akin?\", \"kalimutan mo si Ana\"."))
            memoryState = note("").also { c.addView(it) }
            c.addView(hudButton("See, add or forget", Glyph.MEMORY) { startActivity(com.tuc6.app.memory.MemoryActivity.intent(this)) })
        })

        col.addView(card("CHATS: EVERYTHING YOU TALKED ABOUT", Glyph.HISTORY) { c ->
            c.addView(note("Every chat is kept, and he follows a long one to its end. Say: \"bagong chat\", \"ano ang pinag-usapan natin kahapon?\", \"ituloy natin ang usapan natin tungkol sa solar panel\"."))
            c.addView(hudButton("See all chats", Glyph.HISTORY) { startActivity(com.tuc6.app.chat.HistoryActivity.intent(this)) })
        })

        // Step 3: use it.
        col.addView(card("3 ▸ TRY IT", Glyph.PLAY) { c ->
            c.addView(note("The chat is the app itself. From any other app: say \"Jarvis\", or swipe down Quick Settings and add the \"Jarvis\" tile to open the chat in one tap."))
            c.addView(hudButton("Back to the chat", Glyph.BACK) { save(); finish() })
            c.addView(hudButton("Camera mode: point at the real world", Glyph.CAMERA, solid = false) { save(); startActivity(Intent(this, CameraActivity::class.java)) })
        })

        col.addView(card("JARVIS'S VOICE", Glyph.SOUND) { c ->
            c.addView(note("A Filipino voice reads Tagalog and Taglish, an English voice reads English. Tap a Filipino voice to hear it; the lit one is used."))
            voiceState = note("").also { c.addView(it) }
            voiceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { c.addView(it) }
            voiceGet = hudButton("Get the Filipino voice ▸", Glyph.SOUND, accent = Hud.AMBER) { getVoice() }.also { c.addView(it) }
            loudBox = HudKit.check(CheckBox(this)).apply {
                text = "Always speak loudly (also when the volume is low)"; isChecked = s.loudVoice; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on -> s.loudVoice = on }
            }.also { c.addView(it) }
            c.addView(choices(paceButtons, listOf(0.8f to "Slower", 1f to "Normal", 1.25f to "Faster")) { s.voicePace = it; voice.say(VOICE_SAMPLE) })
            c.addView(hudButton("More voices, speed and pitch ▸", Glyph.GEAR, solid = false) {
                runCatching { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }.onFailure { toast("Open the phone's Settings and search for \"text-to-speech\".") }
            })
        })

        // Step 4: the agent that does things.
        col.addView(card("4 ▸ JARVIS AGENT: DOES IT FOR YOU", Glyph.MIC) { c ->
            c.addView(note("Say \"Jarvis\" or type an order in the chat: \"Jarvis, open YouTube and search lofi\", \"turn on Bluetooth\". Before it sends, pays, deletes or calls, it asks you first. It never types passwords or one-time codes. A STOP button stays at the top while it works."))
            wakeName = field(c, "Name that wakes it", s.wakeName)
            c.addView(note("TUC listens on the phone itself: no key, no internet, and it hears a quiet voice. Say it in one breath, \"Jarvis, open YouTube\", or say \"Jarvis\", wait for the chime, and then the order."))
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "HOW EASILY IT HEARS YOU"; setPadding(0, dp(10), 0, 0) })
            c.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                sensitivityButtons.clear()
                for (level in com.tuc6.core.wake.WakeSensitivity.entries.reversed()) {
                    val b = hudButton(level.label, Glyph.RING, solid = false) { s.wakeSensitivity = level; refreshStates() }
                    b.textSize = 11f; b.letterSpacing = 0f // "MEDIUM" on one line
                    b.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(6); marginEnd = dp(6) }
                    sensitivityButtons += level to b
                    addView(b)
                }
            })
            c.addView(note("High: hears you even when you are quiet or far away. If it wakes up when you did not call it, lower it to Medium or Low."))
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "WHISPERING"; setPadding(0, dp(10), 0, 0) })
            tick(c, "Hear me when I whisper", s.hearWhispers) { s.hearWhispers = it; refreshStates() }
            c.addView(note("Whisper \"${s.wakeName}\" and your order from about an arm's length or closer, in a quiet place. The mic level on this card moves and shows WHISPER while you do. With a fan or a TV on, hold the phone nearer to your mouth. When others whisper beside the phone it may wake by mistake; Low, or this switch off, stops that."))
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "TEACH IT YOUR VOICE"; setPadding(0, dp(10), 0, 0) })
            teachButton = hudButton("Teach it how I say the name", Glyph.PERSON) { teachVoice() }.also { c.addView(it) }
            forgetButton = hudButton("Forget what it learned", Glyph.CROSS, solid = false) { s.learned = null; teachNote = ""; refreshStates() }.also { c.addView(it) }
            teachState = note("").also { c.addView(it) }
            sayReply = HudKit.check(CheckBox(this)).apply {
                text = "Answer out loud (\"Yes?\") instead of the chime (slower)"
                isChecked = s.wakeSayReply; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on -> s.wakeSayReply = on }
            }.also { c.addView(it) }
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "WHO UNDERSTANDS YOUR ORDER"; setPadding(0, dp(10), 0, 0) })
            c.addView(choices(earsButtons, listOf(true to "Gemini (smartest)", false to "The phone")) { s.smartEars = it; com.tuc6.app.voice.SmartEars.forgive() })
            earsState = note("").also { c.addView(it) }
            c.addView(note("Gemini writes your words down while you say them, and knows Tagalog, Taglish and app names by their sound (\"pesbuk\" is Facebook). Only the name with what you say right after it, or after the microphone button, is recorded, and it goes to Google Gemini on your account; with a free key Google may use it to improve its products. While Live is on, everything the microphone hears and what your screen or camera shows goes there too. The phone's recognizer takes over when Gemini cannot listen."))
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "THE PHONE'S OWN EARS"; setPadding(0, dp(10), 0, 0) })
            c.addView(note("For a soft voice and a whisper. Two speech models listen on the phone itself, beside Gemini: one hears English and app names while you say them (FastConformer, by NVIDIA), one knows Tagalog and 1,600 other languages (Omnilingual, by Meta). When all of them catch only half of it, TUC finds the order that sounds like it. It acts on whoever understands you first. Without internet they hear by themselves. With \"The phone\" chosen above, the sound of your voice stays on the phone; only the words go to Gemini when it has to think."))
            ownEarState = note("").also { c.addView(it) }
            ownEarButton = hudButton("", Glyph.LOAD) { ownEar() }.also { c.addView(it) }
            ownEarStop = hudButton("Remove it", Glyph.CROSS, solid = false) { EarPack.all.forEach { it.remove(this) }; refreshStates() }.also { c.addView(it) }
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "NAMES IT LEARNED FROM YOU"; setPadding(0, dp(10), 0, 0) })
            namesState = note("").also { c.addView(it) }
            namesForget = hudButton("Forget these names", Glyph.CROSS, solid = false) { com.tuc6.app.voice.Names.forgetLearned(this); refreshStates() }.also { c.addView(it) }
            c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "THE LANGUAGE YOU SPEAK"; setPadding(0, dp(10), 0, 0) })
            c.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                languageButtons.clear()
                for ((code, name) in listOf("fil-PH" to "Tagalog / Taglish", "en-US" to "English")) {
                    val b = hudButton(name, Glyph.RING, solid = false) { s.voiceLanguage = code; refreshStates() }
                    b.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(6); marginEnd = dp(6) }
                    languageButtons += code to b
                    addView(b)
                }
            })
            c.addView(note("If it writes your words wrong, pick the language you use most with TUC."))
            wakeSwitch = hudButton("Turn on", Glyph.MIC) { toggleWake() }.also { c.addView(it) }
            wakeState = note("").also { c.addView(it) }
            picoKey = field(c, "Picovoice AccessKey (optional, no longer needed)", s.picovoiceKey, secret = true)
            c.addView(note("INSTANT, NO AI: flashlight, volume, music, brightness, alarm, timer, time, battery, screenshot, open or close an app, close all apps, clear cache, dark mode, battery saver, NFC, restart, read notifications, YouTube, Google, directions to a place, \"call Mom\", \"text Ben: on my way\". Anything longer, the agent does."))
            contactsButton = hudButton("Allow contacts and calls ▸", Glyph.PERSON, solid = false) {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE), 4)
            }.also { c.addView(it) }
            crashState = note("").also { it.setTextColor(Hud.AMBER); c.addView(it) }
        })

        col.addView(card("ARROWS", Glyph.TARGET) { c ->
            c.addView(note("How long an arrow stays. It follows its target when you scroll, hides while the target is out of sight, and comes back with it."))
            c.addView(choices(holdButtons, listOf(0 to "Until I tap it", 60 to "1 minute", 15 to "15 seconds")) { s.markHold = it })
            c.addView(note("To send it away: tap what it points at, tap CLEAR ARROW, or say \"clear the arrow\"."))
        })

        // Advanced: hidden until asked for.
        val advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val toggle = Hud.label(HudTextView(this), mono = true, sizeSp = 13f, color = Hud.CYAN).apply {
            text = "ADVANCED ▾"; setPadding(dp(4), dp(20), dp(4), dp(8))
        }
        toggle.setOnClickListener {
            val show = advanced.visibility != View.VISIBLE
            advanced.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "ADVANCED ▴" else "ADVANCED ▾"
        }
        col.addView(toggle)
        advanced.addView(card("ANOTHER AI INSTEAD OF GEMINI", Glyph.GEAR) { c ->
            c.addView(note("Only if you want another provider (Claude, OpenAI, a model on your own network), with its own API key. Signing in with Google sets all of this for you."))
            preset = spinner(presetNames).also { c.addView(it) }
            key = field(c, "API key", s.brain.apiKey, secret = true)
            c.addView(hudButton("Test the key", Glyph.KEY) { testKey() })
            keyResult = note("").also { c.addView(it) }
            kind = spinner(kinds).also { it.setSelection(kinds.indexOf(s.brain.kind.name)); c.addView(it) }
            base = field(c, "Base URL", s.brain.baseUrl)
            model = field(c, "Model", s.brain.model)
        })
        advanced.addView(card("GROUNDER (optional, e.g. UGround)", Glyph.TARGET) { c ->
            c.addView(note("A second model for more precise pointing."))
            val g = s.grounder ?: ProviderConfig.PRESETS.getValue("UGround on vLLM (grounder)")
            useGrounder = HudKit.check(CheckBox(this)).apply { text = "Use it"; isChecked = s.grounder != null; setTextColor(Hud.TEXT) }
            c.addView(useGrounder)
            gBase = field(c, "Base URL", g.baseUrl); gKey = field(c, "API key", g.apiKey, secret = true); gModel = field(c, "Model", g.model)
        })
        advanced.addView(card("LIVE VOICE (Gemini Live)", Glyph.LIVE) { c ->
            liveKey = field(c, "Gemini API key", s.geminiLiveKey, secret = true)
            liveModel = field(c, "Live model", s.geminiLiveModel)
        })
        advanced.addView(card("BEHAVIOUR", Glyph.GEAR) { c ->
            language = field(c, "Answer language (Auto = the one you speak)", s.language)
            speak = HudKit.check(CheckBox(this)).apply { text = "Also read answers to typed questions out loud"; isChecked = s.speak; setTextColor(Hud.TEXT) }
            c.addView(speak)
        })
        col.addView(advanced)
        col.addView(note("Privacy: the screenshot and the screen's labels go only to the AI you chose, and only when you ask. Password fields are never sent. Your contacts are compared with what you say on the phone itself and never sent.").apply { setPadding(dp(4), dp(20), dp(4), 0) })

        // Picking a preset fills the advanced fields; the current settings pick the initial preset.
        val current = presetNames.indexOfFirst { ProviderConfig.PRESETS[it]?.baseUrl == s.brain.baseUrl }.coerceAtLeast(0)
        preset.setSelection(current)
        shownBrain = brainConfig(); shownLive = s.geminiLiveKey to s.geminiLiveModel
        refreshGoogle(if (s.googleSignInAt != 0L) GoogleLink.Status(null, "⟳ Waiting for the key from Google AI Studio…") else null)
        var first = true
        preset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (first) { first = false; return }
                if (skipPreset) { skipPreset = false; return }
                val p = ProviderConfig.PRESETS.getValue(presetNames[pos])
                kind.setSelection(kinds.indexOf(p.kind.name)); base.setText(p.baseUrl); model.setText(p.model)
                keyResult.text = ""
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return col
    }

    private fun brainConfig() = ProviderConfig(ProviderKind.valueOf(kind.selectedItem as String), base.text.toString().trim(), key.text.toString().trim(), model.text.toString().trim())

    private fun save() {
        if (!::speak.isInitialized) return
        val typed = brainConfig()
        if (typed != shownBrain) { // the user changed the brain by hand (not a sign-in behind the fields' back)
            if (typed.kind == ProviderKind.GEMINI && typed.model != shownBrain?.model) s.geminiAuto = false
            s.brain = typed; shownBrain = typed
        }
        s.grounder = if (useGrounder.isChecked) ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, gBase.text.toString().trim(), gKey.text.toString().trim(), gModel.text.toString().trim()) else null
        val live = liveKey.text.toString().trim() to liveModel.text.toString().trim().ifBlank { Settings.DEFAULT_LIVE_MODEL }
        if (live != shownLive) { s.geminiLiveKey = live.first; s.geminiLiveModel = live.second; shownLive = live }
        s.language = language.text.toString().trim().ifBlank { s.language }
        s.speak = speak.isChecked
        s.wakeName = wakeName.text.toString().ifBlank { "Jarvis" }
        s.picovoiceKey = picoKey.text.toString()
    }

    /** Fetch the phone's own ears, pause that, or go on. */
    private fun ownEar() { EarPack.toggle(this); refreshStates() }

    private fun showOwnEar() {
        fun line(what: String, p: EarPack, trouble: String) = "$what: " + when (val st = p.state(this)) {
            is EarPack.State.Coming -> "${st.what.lowercase()}, ${(st.done * 100).toInt()}%"
            is EarPack.State.Failed -> st.why
            EarPack.State.Ready -> if (trouble.isEmpty()) "✓ on this phone and listening" else "does not work on this phone ($trouble)"
            EarPack.State.None -> if (p.fits(this)) "not here yet (${p.pack.bytes / 1_000_000} MB)" else p.hinders(this)
        }
        val missing = EarPack.missing(this)
        val coming = EarPack.coming(this)
        val metered = missing.isNotEmpty() && getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
        val wrong = EarPack.all.any { it.state(this) is EarPack.State.Failed } || (PhoneEar.trouble + QuickEar.trouble).isNotEmpty()
        ownEarState.setTextColor(if (wrong) Hud.AMBER else if (EarPack.all.any { it.ready(this) }) Hud.CYAN else Hud.TEXT_DIM)
        ownEarState.text = listOfNotNull(
            line("English and app names", QuickEarFiles, QuickEar.trouble), line("Tagalog", EarFiles, PhoneEar.trouble),
            if (metered && !coming) "You are on mobile data now: Wi-Fi is better for this." else if (coming) "You can go on using TUC." else null,
        ).joinToString("\n")
        ownEarButton.visibility = if (missing.isEmpty() && !coming) View.GONE else View.VISIBLE
        val begun = missing.any { it.begun(this) }
        ownEarButton.text = if (coming) "Pause" else if (begun) "Go on downloading" else "Download (${EarPack.size(this)})"
        ownEarButton.glyph = if (coming) Glyph.PAUSE else Glyph.LOAD
        ownEarStop.visibility = if (!coming && EarPack.all.any { it.ready(this) || it.begun(this) }) View.VISIBLE else View.GONE
    }

    /** Everything through Shizuku or root, in one go. */
    private fun giveAll() {
        if (!Privileged.ready()) { powerResult.text = "Connect Shizuku first (or use root), then tap again."; powerResult.setTextColor(Hud.AMBER); return }
        powerResult.text = "⟳ Granting…"; powerResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val steps = withContext(Dispatchers.IO) { runCatching { PowerSetup.giveAll(this@MainActivity) }.getOrElse { listOf(PowerSetup.Step("Could not do it: ${it.message}", false)) } }
            powerResult.text = steps.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.name }
            powerResult.setTextColor(if (steps.all { it.ok }) Hud.CYAN else Hud.AMBER)
            refreshStates()
        }
    }

    private fun useRoot() {
        powerResult.text = "⟳ Asking for root… (allow it in your root manager)"; powerResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { RootShell.check() }
            s.useRoot = ok
            powerResult.text = if (ok) "✓ Root works. Tap \"Give TUC full control\"." else "✗ No root on this phone (or it was not allowed)."
            powerResult.setTextColor(if (ok) Hud.CYAN else Hud.AMBER)
            refreshStates()
        }
    }

    private fun heardLine(h: String, at: Long): String {
        if (h.isBlank()) return ""
        val ago = if (at > 0) (android.os.SystemClock.elapsedRealtime() - at) / 1000 else -1
        return "\nLast heard: \"${h.take(80)}\"" + if (ago >= 0) " ($ago s ago)" else ""
    }

    /** Card "Jarvis's voice": which Filipino voices the phone has, and which one is used. */
    private fun showVoices() {
        val all = voice.filipinoVoices
        voiceState.text = when {
            !voice.ready -> "⟳ Asking the phone for its voices…"
            all.isEmpty() -> "✗ This phone has no Filipino voice yet, so an English voice reads Tagalog. That is the wrong accent: get the Filipino voice below, it is free."
            else -> "✓ Filipino voices on this phone: ${all.size}"
        }
        voiceState.setTextColor(if (voice.ready && all.isEmpty()) Hud.AMBER else Hud.TEXT_DIM)
        voiceGet.visibility = if (voice.ready && all.isEmpty()) View.VISIBLE else View.GONE
        if (voiceButtons.map { it.first } != all.map { it.name }) {
            voiceList.removeAllViews(); voiceButtons.clear()
            all.forEachIndexed { i, v ->
                val b = hudButton("Voice ${i + 1}" + if (v.isNetworkConnectionRequired) " (online)" else "", Glyph.RING, solid = false) {
                    s.filipinoVoice = v.name
                    voice.say(VOICE_SAMPLE)
                    showVoices()
                }
                voiceButtons += v.name to b
                voiceList.addView(b)
            }
        }
        val used = s.filipinoVoice.takeIf { n -> all.any { it.name == n } } ?: all.firstOrNull()?.name
        for ((name, b) in voiceButtons) {
            b.setTextColor(if (name == used) Hud.CYAN else Hud.TEXT_DIM)
            b.glyph = if (name == used) Glyph.DOT else Glyph.RING
        }
    }

    /** Google's speech engine has Filipino, free: its download page for voices, or the engine itself in the Play Store. */
    private fun getVoice() {
        val google = "com.google.android.tts"
        val download = "Pick Filipino (Philippines), download it, then come back."
        val install = "Install or update it, come back, and tap this button again."
        val tries = listOf(
            Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(google) to download,
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$google")) to install,
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$google")) to install,
        )
        val opened = tries.firstOrNull { (i, _) -> runCatching { startActivity(i) }.isSuccess }
        toast(opened?.second ?: "Search \"Speech Services by Google\" in the Play Store.")
    }

    /** A live meter of how loud the microphone hears you, so a too-quiet microphone shows. */
    private fun levelLine(level: Float, whisper: Boolean): String {
        if (level < 0f) return ""
        val bars = kotlin.math.round(level * 10).toInt().coerceIn(0, 10)
        return "\nMic level: " + "▮".repeat(bars) + "▯".repeat(10 - bars) + if (whisper) " WHISPER" else ""
    }

    /** "Teach Jarvis your voice": prompts on this card, one take after the other. */
    private fun teachVoice() {
        if (teacher.running) { teacher.cancel(); teachNote = ""; refreshStates(); return }
        s.wakeName = wakeName.text.toString().ifBlank { "Jarvis" }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4); return }
        teacher.start()
        refreshStates()
    }

    private fun lesson(step: VoiceTeacher.Step) {
        teachNote = when (step) {
            is VoiceTeacher.Step.Say -> (if (step.note.isBlank()) "" else step.note + "\n") + "${step.n} of ${step.of} ▸ After the chime, ${if (step.whisper) "WHISPER" else "say"}: \"${s.wakeName}\""
            VoiceTeacher.Step.Learning -> "⟳ Learning how you say it…"
            is VoiceTeacher.Step.Done -> if (step.spellings == 0) "✓ Done. It already knew how you say it, so nothing had to change." else ""
            is VoiceTeacher.Step.Failed -> "⚠ ${step.why}"
        }
        refreshStates()
    }

    private fun toggleWake() {
        save()
        if (s.wakeOn && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { s.wakeOn = false; WakeService.stop(this); refreshStates(); return }
        val need = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.RECORD_AUDIO in need) { requestPermissions(need.toTypedArray(), 2); toast("Allow the microphone, then tap again."); return }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 3)
        s.wakeOn = true // the accessibility service sees this and starts listening
        WakeService.start(this) // the notification; without Accessibility it is also what keeps the ear open
        if (TucAccessibilityService.instance == null) toast("Jarvis hears you now. To let him point and tap too, turn on TUC (step 2).")
        wakeSwitch.postDelayed(::refreshStates, 500)
    }

    private fun testKey() {
        save()
        val cfg = brainConfig()
        if (cfg.apiKey.isBlank()) { keyResult.text = "✗ Paste the API key first."; keyResult.setTextColor(Hud.AMBER); return }
        keyResult.text = "⟳ Testing…"; keyResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { TucBrain(LlmClient(cfg, UrlConnectionTransport())).ping() } }
            r.onSuccess { keyResult.text = "✓ It works! (${cfg.model})"; keyResult.setTextColor(Hud.CYAN) }
                .onFailure { keyResult.text = "✗ It did not work: ${com.tuc6.core.llm.LlmErrors.friendly(it, cfg.model)}"; keyResult.setTextColor(Hud.AMBER) }
        }
    }

    // ---- HUD widgets ------------------------------------------------------------------------------

    private fun card(title: String, glyph: Glyph, content: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Hud.PanelDrawable(this@MainActivity)
        setPadding(dp(18), dp(16), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        addView(Hud.label(HudTextView(this@MainActivity), mono = true, sizeSp = 13f, color = Hud.CYAN).apply {
            text = title; setPadding(0, 0, 0, dp(6))
            val size = dp(18)
            setCompoundDrawables(com.tuc6.app.overlay.GlyphDrawable(glyph, size) { Hud.CYAN }.apply { setBounds(0, 0, size, size) }, null, null, null)
            compoundDrawablePadding = dp(8)
        })
        content(this)
    }

    /** One of several: a row of buttons, the chosen one lit. */
    private fun <T> choices(into: MutableList<Pair<T, HudButton>>, options: List<Pair<T, String>>, onPick: (T) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        into.clear()
        for ((value, name) in options) {
            val b = hudButton(name, Glyph.RING, solid = false) { onPick(value); refreshStates() }
            if (options.size > 2) { b.textSize = 11f; b.letterSpacing = 0f; b.setPadding(dp(8), dp(12), dp(8), dp(12)) }
            b.layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { topMargin = dp(6); marginEnd = dp(6) }
            into += value to b
            addView(b)
        }
    }

    private fun tick(c: LinearLayout, t: String, on: Boolean, change: (Boolean) -> Unit) = c.addView(HudKit.check(CheckBox(this)).apply {
        text = t; isChecked = on; setTextColor(Hud.TEXT)
        setOnCheckedChangeListener { _, v -> change(v) }
    })

    private fun note(t: String) = Hud.label(HudTextView(this), sizeSp = 14f, color = Hud.TEXT_DIM).apply { text = t; setPadding(0, dp(4), 0, dp(4)) }

    private fun hudButton(t: String, glyph: Glyph, accent: Int = Hud.CYAN, solid: Boolean = true, onClick: () -> Unit) =
        HudKit.button(this, t, glyph, accent, solid, onClick = onClick).apply {
            if (!solid) setTextColor(Hud.TEXT_DIM)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup) =
                (super.getView(position, convertView, parent) as TextView).also { Hud.label(it, sizeSp = 16f) }
        }
        background = HudKit.field(this@MainActivity)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun field(c: LinearLayout, hint: String, value: String, secret: Boolean = false): EditText {
        c.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = hint.uppercase(); setPadding(0, dp(10), 0, dp(2)) })
        return EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            setText(value); isSingleLine = true; setHintTextColor(Hud.TEXT_DIM)
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = HudKit.field(this@MainActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            c.addView(this)
        }
    }

    private companion object {
        /** Said when a voice is tapped, long enough to judge the accent. */
        const val VOICE_SAMPLE = "Magandang araw po! Ako si Jarvis. Ano po ang maitutulong ko sa inyo ngayon?"
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
