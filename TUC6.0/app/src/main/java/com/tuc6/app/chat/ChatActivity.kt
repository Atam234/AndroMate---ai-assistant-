package com.tuc6.app.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.tuc6.app.MainActivity
import com.tuc6.app.R
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.AccessGuard
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.WhyOff
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.brain.GoogleLink
import com.tuc6.app.overlay.Hud
import com.tuc6.app.overlay.HudButton
import com.tuc6.app.overlay.HudDial
import com.tuc6.app.overlay.HudKit
import com.tuc6.app.overlay.HudTextView
import com.tuc6.app.tuc
import com.tuc6.app.wake.WakeService
import com.tuc6.core.web.Rich

/**
 * The chat with Jarvis, inside the app, like any LLM chat: type or speak, answers in words,
 * orders done on the phone. To point at something, TUC steps aside and draws on the app behind;
 * the answer waits here. Settings are behind ⚙.
 */
class ChatActivity : AppCompatActivity(), ChatLog.Listener {
    private val log get() = tuc.chat
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var stateLine: TextView
    private lateinit var powerLine: TextView
    private lateinit var stopChip: TextView
    private lateinit var micDial: HudDial
    private lateinit var sendDial: HudDial
    private val views = HashMap<Long, View>()
    private var shown = -1
    private lateinit var earChip: HudButton
    private lateinit var offPanel: View
    private lateinit var earPanel: View
    private lateinit var earText: TextView
    private lateinit var offText: TextView
    /** How many of the latest messages are on the page; older ones come with "Earlier messages". */
    private var page = PAGE
    private val ticker = object : Runnable { override fun run() { refreshPower(); window.decorView.postDelayed(this, 1500) } }
    private val link = GoogleLink(this) { st -> onGoogle(st) }
    private var googleNote: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(page())
    }

    override fun onResume() {
        super.onResume()
        log.attach(this); log.listen(this)
        render()
        log.draft?.let { input.setText(it); input.setSelection(it.length); log.draft = null }
        window.decorView.post(ticker)
        // TUC was turned off (crash, battery saver, update): put it back on if Shizuku/root allowed it once.
        Thread { AccessGuard.heal(this, 0) }.start()
        Thread { GeminiSetup.refreshIfStale(tuc.settings) }.start() // Google retires models: move to the newest
        GeminiSetup.warm(tuc.settings)
        tuc.jarvis.refreshVoice()
        if (tuc.settings.wakeOn && micAllowed()) WakeService.start(this) // the name is heard behind other apps too
        tuc.jarvis.applyWake()
        offText.text = whyOff()
    }

    override fun onStop() { link.onLeave(); super.onStop() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) link.onFocus() }

    private fun onGoogle(st: GoogleLink.Status) {
        if (st.ok == true) { toast(st.text.removePrefix("✓ ")); shown = -1; render(); refreshPower(); return }
        val note = googleNote ?: return toast(st.text)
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
        log.detach(this); log.unlisten(this)
        window.decorView.removeCallbacks(ticker)
        tuc.jarvis.applyWake()
        super.onPause()
    }

    override fun onState() = refreshState()

    override fun onChat(m: ChatLog.Msg?) {
        refreshState()
        if (m == null) { render(); return }
        val v = views[m.id]
        if (v != null) {
            // An answer being written grows at the end: stay with it, unless the user scrolled up to read.
            val atEnd = scroll.scrollY + scroll.height >= list.height - dp(48)
            bind(v, m)
            if (atEnd) toEnd()
            return
        }
        // A new message at the end: add just it (the whole list is rebuilt only when it was empty or cleared).
        val msgs = log.messages
        if (shown > 0 && msgs.lastOrNull()?.id == m.id && msgs.size == shown + 1) {
            val b = bubble(m); views[m.id] = b; list.addView(b); shown++
            toEnd()
            return
        }
        render()
    }

    // ---- the page ----------------------------------------------------------------------------------

    private fun page(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); fitsSystemWindows = true }
        root.addView(header())
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(12)) }
        scroll = ScrollView(this).apply { addView(list); isFillViewport = true; isVerticalScrollBarEnabled = false }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(earPanel())
        root.addView(offPanel())
        root.addView(tools())
        root.addView(inputRow())
        return root
    }

    private fun header() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(10), dp(8))
        background = GradientDrawable().apply { setColor(Hud.GLASS_DEEP); setStroke(dp(1), Hud.CYAN_FAINT) }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Hud.label(HudTextView(context), mono = true, sizeSp = 22f, color = Hud.CYAN).apply { text = "JARVIS" }, LinearLayout.LayoutParams(-2, -2))
        top.addView(Hud.label(HudTextView(context), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "  TUC6.0" }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon(Glyph.PLUS, "New chat") { newChat() })
        top.addView(icon(Glyph.GEAR, "Settings") { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) })
        addView(top)
        stateLine = Hud.label(HudTextView(context), mono = true, sizeSp = 11f, color = Hud.CYAN).also { addView(it) }
        powerLine = Hud.label(HudTextView(context), mono = true, sizeSp = 10.5f, color = Hud.TEXT_DIM).apply {
            setOnClickListener { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) }
        }.also { addView(it) }
    }

    private fun tools() = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(6), dp(10), dp(2)) }
        earChip = chip("Jarvis", Glyph.MIC) { toggleEar() }.also { row.addView(it) }
        row.addView(chip("Point on screen", Glyph.TARGET) { prefill("show me the ") })
        row.addView(chip("Read the screen", Glyph.READ) { tuc.jarvis.send("read the whole screen") })
        row.addView(chip("Go through the screen", Glyph.LIST) { tuc.jarvis.send("go through the screen one by one") })
        row.addView(chip("Teach me", Glyph.TEACH) { prefill("teach me how to ") })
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

    private fun inputRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(dp(10), dp(6), dp(10), dp(10))
        input = EditText(context).apply {
            Hud.label(this, sizeSp = 16f)
            hint = "Message Jarvis…"
            setHintTextColor(Hud.TEXT_DIM)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, id, e -> if (id == EditorInfo.IME_ACTION_SEND || e?.keyCode == KeyEvent.KEYCODE_ENTER) { send(); true } else false }
            background = HudKit.field(context)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        micDial = HudKit.dial(context, Glyph.MIC, "Speak") { mic() }.also { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }) }
        sendDial = HudKit.dial(context, Glyph.SEND, "Send") { send() }.also { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) }) }
    }

    // ---- messages --------------------------------------------------------------------------------------

    private fun render() {
        val all = log.messages
        val msgs = all.takeLast(page)
        if (all.size == shown && msgs.all { views.containsKey(it.id) }) { msgs.forEach { m -> views[m.id]?.let { bind(it, m) } }; return }
        list.removeAllViews(); views.clear()
        googleNote = null
        if (msgs.isEmpty()) list.addView(welcome())
        if (all.size > msgs.size) list.addView(chip("Earlier messages", Glyph.BACK) { page += PAGE; shown = -1; render(); scroll.post { scroll.scrollTo(0, 0) } })
        for (m in msgs) { val v = bubble(m); views[m.id] = v; list.addView(v) }
        shown = all.size
        refreshState()
        toEnd()
    }

    /** To the last message, without taking the focus from the text box. */
    private fun toEnd() { scroll.post { scroll.scrollTo(0, list.height) } }

    private fun bubble(m: ChatLog.Msg): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) }
        when (m.who) {
            ChatLog.Who.USER -> {
                lp.gravity = Gravity.END; lp.marginStart = dp(48)
                box.background = com.tuc6.app.overlay.ButtonDrawable(this, Hud.CYAN, solid = true)
                box.setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            ChatLog.Who.TUC -> {
                lp.gravity = Gravity.START; lp.marginEnd = dp(28)
                box.background = Hud.PanelDrawable(this)
                box.setPadding(dp(16), dp(12), dp(16), dp(12))
                box.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 10f, color = Hud.CYAN).apply { text = "JARVIS"; setPadding(0, 0, 0, dp(3)) })
            }
            ChatLog.Who.SYSTEM -> { lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = dp(4) }
        }
        box.layoutParams = lp
        box.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "body" })
        box.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "more" })
        // Buttons that do not fit beside each other are a swipe away.
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; tag = "extra" }) })
        bind(box, m)
        return box
    }

    private fun words(m: ChatLog.Msg) = Hud.label(HudTextView(this), mono = m.who == ChatLog.Who.SYSTEM, sizeSp = if (m.who == ChatLog.Who.SYSTEM) 11f else 15.5f,
        color = if (m.who == ChatLog.Who.SYSTEM) Hud.TEXT_DIM else Hud.TEXT).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.12f) }

    /** The words with the pictures between them. While an answer is being written only what is new changes. */
    private fun fill(body: LinearLayout, m: ChatLog.Msg) {
        val parts = if (m.who == ChatLog.Who.TUC) Rich.parts(Rich.shown(m.text), m.extras.pics.size) else emptyList()
        val all = parts.ifEmpty { listOf(Rich.Part.Words(if (m.who == ChatLog.Who.TUC) "" else m.text)) }
        for ((i, p) in all.withIndex()) {
            val old = body.getChildAt(i)
            when (p) {
                is Rich.Part.Words -> {
                    val t = old as? HudTextView ?: words(m).also { if (old != null) body.removeViewAt(i); body.addView(it, i) }
                    t.text = if (m.who == ChatLog.Who.TUC) Md.render(p.text) else p.text
                }
                is Rich.Part.Pictures -> if (old?.tag != p) {
                    if (old != null) body.removeViewAt(i)
                    body.addView(PictureCards.row(this, p.which.map { m.extras.pics[it] }).apply { tag = p }, i)
                }
            }
        }
        while (body.childCount > all.size) body.removeViewAt(all.size)
    }

    /** Under an answer from the web: where it comes from, and, when it was about how to do something, being led through it. */
    private fun fillMore(more: LinearLayout, m: ChatLog.Msg) {
        val writing = log.state == ChatLog.State.THINKING && log.messages.lastOrNull() === m
        val key = if (writing) null else m.extras
        if (more.childCount > 0 && more.getTag(R.id.tuc_extras) == key) return
        more.removeAllViews()
        more.setTag(R.id.tuc_extras, key)
        if (writing || m.extras.empty) return
        val cited = Rich.cited(m.text)
        val from = m.extras.sources.withIndex().filter { it.index + 1 in cited }.ifEmpty { m.extras.sources.withIndex().take(3) }.filter { it.value.host.isNotBlank() }
        if (from.isNotEmpty()) more.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(2)) }
            for ((i, s) in from) row.addView(chip("${i + 1} ${s.host}", null, Hud.TEXT_DIM) { PictureCards.open(context, s.url) }.apply { contentDescription = "Source ${i + 1}: ${s.title}"; setPadding(dp(9), dp(5), dp(9), dp(5)) })
            addView(row)
        })
        m.extras.plan?.let { p ->
            more.addView(HudKit.button(this, if (p.place.isBlank()) "Guide me on the screen" else if (p.app.isNotBlank()) "Guide me in ${p.app}" else "Guide me on ${p.place}", Glyph.TARGET, sizeSp = 12.5f) { tuc.jarvis.guide(p) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(6) })
        }
    }

    private fun bind(v: View, m: ChatLog.Msg) {
        val box = v as LinearLayout
        fill(box.findViewWithTag("body"), m)
        fillMore(box.findViewWithTag("more"), m)
        // Pictures need the room; a line of words does not.
        val wide = if (m.extras.pics.isNotEmpty() || m.extras.plan != null) -1 else -2
        (box.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.width != wide && m.who == ChatLog.Who.TUC) { it.width = wide; it.marginEnd = dp(if (wide == -1) 10 else 28); box.layoutParams = it } }
        val extra = box.findViewWithTag<LinearLayout>("extra")
        extra.removeAllViews()
        m.question?.let {
            extra.addView(chip("Yes, do it", Glyph.CHECK, Hud.CYAN) { log.answer(m, true) })
            extra.addView(chip("No", Glyph.CROSS, Hud.AMBER) { log.answer(m, false) })
        }
        if (m.pick != null) {
            for (o in m.choices) extra.addView(chip(o, if (o == com.tuc6.core.agent.Own.LIVE.title) Glyph.LIVE else Glyph.CHECK, Hud.CYAN) { log.pick(m, o) })
            extra.addView(chip("None", Glyph.CROSS, Hud.AMBER) { log.pick(m, null) })
        }
        m.picked?.let { extra.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = if (it.isBlank()) "✗ None" else "✓ $it"; setPadding(0, dp(6), 0, 0) }) }
        m.answered?.let { extra.addView(Hud.label(HudTextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = if (it) "✓ Yes" else "✗ No"; setPadding(0, dp(6), 0, 0) }) }
        // Any answer longer than a line can be read aloud, to its end.
        if (m.who == ChatLog.Who.TUC && m.question == null && m.choices.isEmpty() && m.plain.length >= READABLE && !m.text.startsWith("⟳")) {
            val on = tuc.jarvis.reads(m)
            extra.addView(chip(if (on) "Stop reading" else "Read aloud", if (on) Glyph.STOP else Glyph.SOUND, if (on) Hud.AMBER else Hud.CYAN) { tuc.jarvis.readAloud(m) })
        }
        if (m.link.isNotBlank()) extra.addView(chip("Open in Google", Glyph.TARGET) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(m.link))) }.onFailure { toast("No browser on this phone.") }
        })
        m.replay?.let { i ->
            extra.addView(chip("Point again on screen", Glyph.POINT) { TucAccessibilityService.instance?.replay(i) })
        }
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

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        tuc.jarvis.send(t)
    }

    private fun prefill(s: String) { input.setText(s); input.setSelection(s.length); input.requestFocus() }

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

    private fun newChat() { log.clear(); input.setText("") }

    private fun refreshState() {
        if (!::stateLine.isInitialized) return
        stateLine.text = when (log.state) {
            ChatLog.State.IDLE -> "● READY" + if (log.status.isNotBlank()) " · ${log.status.take(60)}" else ""
            ChatLog.State.LISTENING -> (if (log.whisper) "🎙 WHISPER ▸ " else "🎙 ") + (if (log.heard.isNotBlank()) log.heard.takeLast(60) else if (log.whisper) "I hear you…" else "LISTENING… speak after the chime")
            ChatLog.State.THINKING -> "⟳ THINKING…"
            ChatLog.State.ACTING -> "⚙ WORKING… (STOP to end it)"
            ChatLog.State.LIVE -> "≋ LIVE"
        }
        stateLine.setTextColor(if (log.state == ChatLog.State.IDLE) Hud.CYAN else Hud.AMBER)
        if (::micDial.isInitialized) {
            micDial.active = log.state == ChatLog.State.LISTENING
            micDial.level = log.level
            // What it hears shows where the words will go.
            input.hint = when { log.state != ChatLog.State.LISTENING -> "Message Jarvis…"; log.heard.isBlank() -> "Listening…"; else -> log.heard }
            sendDial.active = log.state == ChatLog.State.THINKING || log.state == ChatLog.State.ACTING
        }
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
        if (wake && !hears && ear != null && log.state == ChatLog.State.IDLE && ear.lastError != log.status) log.setStatus(ear.lastError)
        val deaf = deaf()
        earText.text = deaf
        earPanel.visibility = if (deaf.isBlank()) View.GONE else View.VISIBLE
        offPanel.visibility = if (acc) View.GONE else View.VISIBLE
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
        private const val PAGE = 60
        private const val READABLE = 60
        private val BG = Color.rgb(3, 9, 18)
        private val EXAMPLES = listOf(
            "Turn on the flashlight" to Glyph.BOLT, "Open YouTube and search lofi" to Glyph.PLAY,
            "Show me the Play Store" to Glyph.TARGET, "Read my notifications" to Glyph.BELL,
            "Teach me how to make a GitHub account" to Glyph.TEACH, "Read the whole screen" to Glyph.READ,
            "Show me pictures of Mayon Volcano" to Glyph.CAMERA, "What is new in AI? Research it" to Glyph.LIST,
        )
    }
}

/** Just enough Markdown for chat answers: **bold**, `code`, and "- " lists as bullets. */
object Md {
    private val HANG = (18 * android.content.res.Resources.getSystem().displayMetrics.density).toInt()
    /** "[2]": where it is from. */
    private val SOURCE = Regex("\\[\\d{1,2}(?:, ?\\d{1,2})*]")

    fun render(s: String): CharSequence {
        val out = SpannableStringBuilder()
        val lines = s.lines()
        lines.forEachIndexed { i, raw ->
            var line = raw
            val from = out.length
            if (Regex("^\\s*[-*] ").containsMatchIn(line)) line = line.replaceFirst(Regex("^(\\s*)[-*] "), "$1• ")
            if (Regex("^#{1,4} ").containsMatchIn(line)) line = "**" + line.replaceFirst(Regex("^#{1,4} "), "") + "**"
            var rest = line
            while (rest.isNotEmpty()) {
                val b = Regex("\\*\\*(.+?)\\*\\*").find(rest)
                val c = Regex("`([^`]+)`").find(rest)
                val m = listOfNotNull(b, c).minByOrNull { it.range.first }
                if (m == null) { out.append(rest); break }
                out.append(rest.substring(0, m.range.first))
                val start = out.length
                out.append(m.groupValues[1])
                if (m === b) out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                else out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                rest = rest.substring(m.range.last + 1)
            }
            // The second line of a step or a point starts under its words, not under its number.
            Regex("^\\s*(?:\\d{1,2}\\.|•) ").find(line)?.let { out.setSpan(LeadingMarginSpan.Standard(0, HANG), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            for (c in SOURCE.findAll(out.substring(from))) {
                val a = from + c.range.first; val b = from + c.range.last + 1
                out.setSpan(ForegroundColorSpan(Hud.CYAN), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(0.72f), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (i < lines.lastIndex) out.append('\n')
        }
        return out
    }
}
