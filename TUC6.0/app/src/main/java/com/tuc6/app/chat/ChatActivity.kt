package com.tuc6.app.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.tuc6.app.MainActivity
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.AccessGuard
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.WhyOff
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.overlay.ContextGauge
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.brain.GoogleLink
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.app.voice.EarPack
import com.tuc6.app.wake.WakeService

/**
 * The chat with Jarvis, inside the app, like any LLM chat: type or speak, answers in words,
 * orders done on the phone. To point at something, TUC steps aside and draws on the app behind;
 * the answer waits here. Settings are behind ⚙.
 */
class ChatActivity : AppCompatActivity(), ChatLog.Listener, ChatLog.Place {
    private val log get() = tuc.chat
    private val page by lazy { ChatPage(this) { googleNote = null; welcome() } }
    private val composer by lazy { Composer(this) { mic() } }
    private lateinit var stateLine: TextView
    private lateinit var powerLine: TextView
    private lateinit var contextLine: View
    private lateinit var chatTitle: TextView
    private lateinit var gauge: ContextGauge
    private lateinit var gaugeText: TextView
    private lateinit var stopChip: TextView
    private lateinit var earChip: HudButton
    private lateinit var headChip: HudButton
    private lateinit var offPanel: View
    private lateinit var earPanel: View
    private lateinit var earText: TextView
    private lateinit var softPanel: View
    private lateinit var softText: TextView
    private lateinit var softChip: TextView
    private lateinit var softLater: View
    private lateinit var offText: TextView
    private val ticker = object : Runnable { override fun run() { refreshPower(); window.decorView.postDelayed(this, 1500) } }
    private val link = GoogleLink(this) { st -> onGoogle(st) }
    private var googleNote: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(screen())
    }

    override fun onResume() {
        super.onResume()
        log.attach(this); log.listen(this)
        page.render(); refreshState()
        log.draft?.let { composer.prefill(it); log.draft = null }
        window.decorView.post(ticker)
        // TUC was turned off (crash, battery saver, update): put it back on if Shizuku/root allowed it once.
        Thread { AccessGuard.heal(this, 0) }.start()
        Thread { GeminiSetup.refreshIfStale(tuc.settings) }.start() // Google retires models: move to the newest
        GeminiSetup.warm(tuc.settings)
        tuc.jarvis.refreshVoice()
        if (tuc.settings.wakeOn && micAllowed()) WakeService.start(this) // the name is heard behind other apps too
        tuc.jarvis.applyWake()
        offText.text = whyOff()
        if (log.talkFirst) { log.talkFirst = false; window.decorView.post { mic() } }
    }

    override val floating get() = false
    override fun stepAside() { moveTaskToBack(true) }

    override fun onStop() { link.onLeave(); super.onStop() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) link.onFocus() }

    private fun onGoogle(st: GoogleLink.Status) {
        if (st.ok == true) { toast(st.text.removePrefix("✓ ")); page.again(); refreshPower(); return }
        val note = googleNote?.takeIf { it.isAttachedToWindow } ?: return toast(st.text)
        note.text = st.text
        note.setTextColor(if (st.ok == false) Hud.AMBER else Hud.TEXT_DIM)
    }

    /** First run: one button gives Jarvis a brain (Gemini on the user's Google account). */
    private fun signInPanel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Hud.PanelDrawable(context)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) }
        addView(Hud.label(HudTextView(context), mono = true, sizeSp = 12f, color = Hud.CYAN).apply { text = "◎ GIVE JARVIS A BRAIN" })
        addView(Hud.label(HudTextView(context), sizeSp = 14f, color = Hud.TEXT).apply {
            text = "Sign in with your Google account. Jarvis thinks with Google Gemini: free to start, no card needed."
            setPadding(0, dp(6), 0, dp(4))
        })
        addView(HudKit.button(context, "Sign in with Google", Glyph.PERSON) { link.start() }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        })
        googleNote = Hud.label(HudTextView(context), sizeSp = 12.5f, color = Hud.TEXT_DIM).apply {
            text = "Pick your account. Google AI Studio opens and TUC gets your key there by itself, then comes back. (Without TUC on in Accessibility: tap the copy button next to a key, then come back.)"
            setPadding(0, dp(8), 0, dp(4))
        }.also { addView(it) }
        addView(HudKit.chip(context, "Paste the key", Glyph.KEY) { link.pasteFromClipboard() })
    }

    override fun onPause() {
        log.detach(this); log.unlisten(this); log.flush()
        window.decorView.removeCallbacks(ticker)
        tuc.jarvis.applyWake()
        super.onPause()
    }

    override fun onState() = refreshState()

    override fun onChat(m: ChatLog.Msg?) { refreshState(); page.onChat(m) }

    // ---- the page ----------------------------------------------------------------------------------

    private fun screen(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); fitsSystemWindows = true }
        root.addView(header())
        root.addView(page.view, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(earPanel())
        root.addView(offPanel())
        root.addView(softPanel())
        root.addView(tools())
        root.addView(composer)
        return root
    }

    private fun header() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(10), dp(8))
        background = GradientDrawable().apply { setColor(Hud.GLASS_DEEP); setStroke(dp(1), Hud.CYAN_FAINT) }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Hud.label(HudTextView(context), mono = true, sizeSp = 22f, color = Hud.CYAN).apply { text = "JARVIS" }, LinearLayout.LayoutParams(-2, -2))
        top.addView(Hud.label(HudTextView(context), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "  TUC6.0" }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon(Glyph.HISTORY, "All chats") { history() })
        top.addView(icon(Glyph.PLUS, "New chat") { newChat() })
        top.addView(icon(Glyph.GEAR, "Settings") { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) })
        addView(top)
        stateLine = Hud.label(HudTextView(context), mono = true, sizeSp = 11f, color = Hud.CYAN).also { addView(it) }
        powerLine = Hud.label(HudTextView(context), mono = true, sizeSp = 10.5f, color = Hud.TEXT_DIM).apply {
            setOnClickListener { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) }
        }.also { addView(it) }
        contextLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(30); visibility = View.GONE
            contentDescription = "All chats, and what Jarvis keeps of this one"
            setOnClickListener { history() }
            chatTitle = Hud.label(HudTextView(context), sizeSp = 12.5f, color = Hud.TEXT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }.also { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) }) }
            gauge = ContextGauge(context).also { addView(it) }
            gaugeText = Hud.label(HudTextView(context), mono = true, sizeSp = 10.5f, color = Hud.TEXT_DIM).also { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8); marginEnd = dp(6) }) }
        }.also { addView(it) }
    }

    /** What this chat is called, and how much of it he still has word for word. */
    private fun refreshContext() {
        val c = log.chat
        contextLine.visibility = if (c.empty) View.GONE else View.VISIBLE
        if (c.empty) return
        if (named != c.id to c.title || chatTitle.text.isBlank()) { chatTitle.text = c.name; named = c.id to c.title }
        gauge.fill = c.fill
        gaugeText.text = "CONTEXT ${ContextGauge.percent(c.fill)}"
    }
    private var named: Pair<Long, String>? = null

    private fun history() { startActivity(HistoryActivity.intent(this)) }

    private fun tools() = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(6), dp(10), dp(2)) }
        earChip = chip("Jarvis", Glyph.MIC) { toggleEar() }.also { row.addView(it) }
        headChip = chip("Bubble", Glyph.BUBBLE) { toggleHead() }.also { row.addView(it) }
        row.addView(chip("Point on screen", Glyph.TARGET) { composer.prefill("show me the ") })
        row.addView(chip("Read the screen", Glyph.READ) { tuc.jarvis.send("read the whole screen") })
        row.addView(chip("Go through the screen", Glyph.LIST) { tuc.jarvis.send("go through the screen one by one") })
        row.addView(chip("Teach me", Glyph.TEACH) { composer.prefill("teach me how to ") })
        row.addView(chip("Camera", Glyph.CAMERA) { startActivity(Intent(this@ChatActivity, CameraActivity::class.java)) })
        row.addView(chip("Live", Glyph.LIVE) { live() })
        stopChip = chip("Stop", Glyph.STOP, Hud.AMBER) { tuc.jarvis.stop() }.also { row.addView(it) }
        addView(row)
    }

    /** Shown while TUC is off in Accessibility: what that stops, why it went off, and one tap to fix it. */
    private fun offPanel(): View {
        offText = Hud.label(HudTextView(this), sizeSp = 12.5f, color = Hud.AMBER)
        return trouble(offText, "Turn on", Glyph.POWER) { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.also { offPanel = it }
    }

    /** Shown while calling "Jarvis" would do nothing, so that nobody calls in vain. */
    private fun earPanel(): View {
        earText = Hud.label(HudTextView(this), sizeSp = 14f, color = Hud.AMBER)
        return trouble(earText, "Let him hear me", Glyph.MIC) { earOn() }.also { earPanel = it }
    }

    /** Offers the phone's own ears, which hear a soft voice better, until they are here or not wanted. */
    private fun softPanel(): View {
        softText = Hud.label(HudTextView(this), sizeSp = 12.5f, color = Hud.CYAN)
        softChip = HudKit.chip(this, "Get them", Glyph.LOAD) { EarPack.toggle(this); refreshPower() }
        softLater = HudKit.chip(this, "Later", null, Hud.TEXT_DIM) { tuc.settings.earsLater = true; refreshPower() }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Hud.PanelDrawable(context)
            setPadding(dp(14), dp(8), dp(10), dp(8))
            visibility = View.GONE
            addView(softText)
            addView(LinearLayout(context).apply {
                addView(softChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); marginEnd = dp(8) })
                addView(softLater, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
            })
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(4), dp(10), 0) }
        }.also { softPanel = it }
    }

    private fun refreshSoft(shown: Boolean) {
        val coming = EarPack.coming(this)
        val missing = EarPack.missing(this)
        val failed = missing.firstNotNullOfOrNull { it.state(this) as? EarPack.State.Failed }
        softPanel.visibility = if (shown && (coming || missing.isNotEmpty() && !tuc.settings.earsLater)) View.VISIBLE else View.GONE
        if (softPanel.visibility == View.GONE) return
        softText.text = when {
            coming -> "Fetching his ears for a soft voice: ${(EarPack.progress(this) * 100).toInt()}%"
            failed != null -> failed.why
            else -> "Do you speak softly, or whisper? He hears that better with ears of his own on this phone (${EarPack.size(this)}, once; best over Wi-Fi)."
        }
        softChip.text = if (coming) "Pause" else if (failed != null || missing.any { it.begun(this) }) "Go on" else "Get them"
        softLater.visibility = if (coming) View.GONE else View.VISIBLE
    }

    private fun trouble(text: TextView, fix: String, glyph: Glyph, onFix: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Hud.PanelDrawable(context)
        setPadding(dp(14), dp(8), dp(10), dp(8))
        visibility = View.GONE
        addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        addView(HudKit.chip(context, fix, glyph, Hud.AMBER, onFix), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(4), dp(10), 0) }
    }

    /** Why calling the name does nothing now, or "". */
    private fun deaf(): String {
        val name = tuc.settings.wakeName
        val ear = tuc.jarvis.ear
        return when {
            !micAllowed() -> "$name cannot hear you: the microphone is not allowed yet."
            !tuc.settings.wakeOn -> "$name does not hear you call: listening for the name is off."
            log.state == ChatLog.State.IDLE && ear != null && !ear.running && ear.lastError.isNotBlank() -> "$name cannot hear you now: ${ear.lastError}"
            else -> ""
        }
    }

    private fun earOn() {
        if (!micAllowed()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 2)
            // Refused twice, Android no longer asks: then only its own page helps.
            if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
            asked = true
            return
        }
        tuc.settings.wakeOn = true
        WakeService.start(this)
        tuc.jarvis.applyWake()
        tuc.jarvis.freeEar()
        toast("Say \"${tuc.settings.wakeName}\", wait for the chime, then speak.")
        refreshPower()
    }
    private var asked = false

    private fun whyOff(): String {
        val listed = AccessGuard.enabledInSettings(this)
        val head = if (listed) "TUC is on in Accessibility, but Android is not running it: turn it off and on again." else "TUC cannot point or tap: it is off in Accessibility."
        return head + WhyOff.last(this)?.let { "\nLast stop, $it" }.orEmpty()
    }

    private fun welcome() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(40), dp(8), dp(8))
        if (tuc.settings.brain.apiKey.isBlank()) addView(signInPanel())
        addView(Hud.label(HudTextView(context), sizeSp = 26f).apply { text = "How can I help?" })
        addView(Hud.label(HudTextView(context), sizeSp = 14f, color = Hud.TEXT_DIM).apply {
            text = "Ask me anything, or give me an order: I can do things on your phone and point at them."
            setPadding(0, dp(6), 0, dp(18))
        })
        for (row in EXAMPLES.chunked(2)) addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            for ((e, g) in row) addView(example(e, g), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(8) })
        })
    }

    private fun example(t: String, g: Glyph) = Hud.label(HudTextView(this), sizeSp = 13.5f).apply {
        text = t
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = com.tuc6.app.overlay.ButtonDrawable(context, Hud.CYAN, solid = false)
        val size = dp(18)
        setCompoundDrawables(com.tuc6.app.overlay.GlyphDrawable(g, size) { Hud.CYAN }.apply { setBounds(0, 0, size, size) }, null, null, null)
        compoundDrawablePadding = dp(8)
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); tuc.jarvis.send(t) }
    }

    // ---- doing -------------------------------------------------------------------------------------------

    private fun mic() {
        if (!micAllowed()) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return }
        tuc.jarvis.listen()
    }

    private fun micAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** "Jarvis" on or off, right from the chat. With TUC off in Accessibility the app itself listens. */
    private fun toggleEar() {
        val s = tuc.settings
        if (!s.wakeOn || !micAllowed()) { earOn(); return }
        s.wakeOn = false
        WakeService.stop(this)
        tuc.jarvis.applyWake()
        refreshPower()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!micAllowed()) return
        if (requestCode == 1) mic() else if (requestCode == 2) earOn()
    }

    private fun live() {
        val svc = TucAccessibilityService.instance ?: return toast("Live needs TUC on in Accessibility.")
        svc.toggleLive().takeIf { it.isNotBlank() }?.let { log.add(ChatLog.Who.SYSTEM, it) }
    }

    /** The chat head over other apps, on or off. */
    private fun toggleHead() {
        val head = tuc.head
        // Switched on but not allowed yet: a tap asks again, it does not switch it off.
        toast(head.turn(!head.on || head.lacks))
        if (head.on && head.lacks) runCatching { startActivity(head.permission()) }
        refreshPower()
    }

    private fun newChat() { log.fresh(); composer.input.setText("") }

    private fun refreshState() {
        if (!::stateLine.isInitialized) return
        stateLine.text = Composer.stateLine(log)
        refreshContext()
        stateLine.setTextColor(if (log.state == ChatLog.State.IDLE) Hud.CYAN else Hud.AMBER)
        composer.refresh()
        stopChip.visibility = if (log.state == ChatLog.State.ACTING || tuc.jarvis.working || tuc.jarvis.talking) View.VISIBLE else View.GONE
    }

    private fun refreshPower() {
        val acc = TucAccessibilityService.instance != null
        val via = Privileged.via().label
        val ear = tuc.jarvis.ear
        val hears = ear != null && ear.running && ear.lastError.isBlank()
        val wake = tuc.settings.wakeOn && micAllowed()
        earChip.text = if (!wake) "Hear \"${tuc.settings.wakeName}\": off" else if (hears) "Hears \"${tuc.settings.wakeName}\"" else "Not hearing"
        earChip.setTextColor(if (!wake) Hud.TEXT_DIM else if (hears) Hud.CYAN else Hud.AMBER)
        val head = tuc.head
        headChip.text = if (!head.on) "Bubble: off" else if (head.lacks) "Allow the bubble" else "Bubble: on"
        headChip.setTextColor(if (!head.on) Hud.TEXT_DIM else if (head.lacks) Hud.AMBER else Hud.CYAN)
        if (wake && !hears && ear != null && log.state == ChatLog.State.IDLE && ear.lastError != log.status) log.setStatus(ear.lastError)
        val deaf = deaf()
        earText.text = deaf
        earPanel.visibility = if (deaf.isBlank()) View.GONE else View.VISIBLE
        offPanel.visibility = if (acc) View.GONE else View.VISIBLE
        refreshSoft(deaf.isBlank() && tuc.settings.geminiReady)
        val brain = tuc.settings.brain
        val thinks = brain.apiKey.isNotBlank()
        powerLine.text = listOf(
            if (tuc.settings.geminiReady) "✓ GEMINI" else if (thinks) "✓ AI" else "✗ SIGN IN",
            if (acc) "✓ ACCESSIBILITY" else "✗ ACCESSIBILITY",
            if (via.isNotBlank()) "✓ ${via.uppercase()}" else "✗ SHIZUKU",
            if (hears) "🎙 \"${tuc.settings.wakeName.uppercase()}\"" else "✗ \"${tuc.settings.wakeName.uppercase()}\"",
        ).joinToString("  ·  ") + if (!acc || via.isBlank() || !thinks) "   ▸ fix" else ""
        powerLine.setTextColor(if (acc && via.isNotBlank() && thinks) Hud.TEXT_DIM else Hud.AMBER)
        refreshState()
    }

    // ---- widgets -----------------------------------------------------------------------------------------

    private fun chip(t: String, g: Glyph?, accent: Int = Hud.CYAN, onClick: () -> Unit) = HudKit.chip(this, t, g, accent, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8); topMargin = dp(6) }
    }

    private fun icon(g: Glyph, desc: String, onClick: () -> Unit) = HudKit.dial(this, g, desc, hex = true, onClick = onClick).apply {
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        fun intent(ctx: Context): Intent = Intent(ctx, ChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

        private val BG = Color.rgb(3, 9, 18)
        private val EXAMPLES = listOf(
            "Turn on the flashlight" to Glyph.BOLT, "Open YouTube and search lofi" to Glyph.PLAY,
            "Show me the Play Store" to Glyph.TARGET, "Read my notifications" to Glyph.BELL,
            "Teach me how to make a GitHub account" to Glyph.TEACH, "Read the whole screen" to Glyph.READ,
            "Show me pictures of Mayon Volcano" to Glyph.CAMERA, "What is new in AI? Research it" to Glyph.LIST,
        )
    }
}
