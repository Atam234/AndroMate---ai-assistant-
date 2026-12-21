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
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.AccessGuard
import com.tuc6.app.agent.Privileged
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.overlay.Hud
import com.tuc6.app.tuc
import com.tuc6.app.voice.Voice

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
    private val views = HashMap<Long, View>()
    private var shown = -1
    private val voice by lazy { Voice(this) }
    private val ticker = object : Runnable { override fun run() { refreshPower(); window.decorView.postDelayed(this, 1500) } }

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
    }

    override fun onPause() {
        log.detach(this); log.unlisten(this)
        window.decorView.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onChat(m: ChatLog.Msg?) {
        refreshState()
        if (m == null) { render(); return }
        val v = views[m.id]
        if (v != null) { bind(v, m); return }
        // A new message at the end: add just it (the whole list is rebuilt only when it was empty or cleared).
        val msgs = log.messages
        if (shown > 0 && msgs.lastOrNull()?.id == m.id && msgs.size == shown + 1) {
            val b = bubble(m); views[m.id] = b; list.addView(b); shown++
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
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
        root.addView(tools())
        root.addView(inputRow())
        return root
    }

    private fun header() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(10), dp(8))
        background = GradientDrawable().apply { setColor(Hud.GLASS_DEEP); setStroke(dp(1), Hud.CYAN_FAINT) }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Hud.label(TextView(context), mono = true, sizeSp = 22f, color = Hud.CYAN).apply { text = "JARVIS" }, LinearLayout.LayoutParams(-2, -2))
        top.addView(Hud.label(TextView(context), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "  TUC6.0" }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon("＋", "Bagong chat") { newChat() })
        top.addView(icon("⚙", "Settings") { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) })
        addView(top)
        stateLine = Hud.label(TextView(context), mono = true, sizeSp = 11f, color = Hud.CYAN).also { addView(it) }
        powerLine = Hud.label(TextView(context), mono = true, sizeSp = 10.5f, color = Hud.TEXT_DIM).apply {
            setOnClickListener { startActivity(Intent(this@ChatActivity, MainActivity::class.java)) }
        }.also { addView(it) }
    }

    private fun tools() = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(6), dp(10), dp(2)) }
        row.addView(chip("◎ Ituro sa screen") { prefill("ituro ang ") })
        row.addView(chip("☰ Isa-isahin ang screen") { tuc.jarvis.send("isa-isahin mo ang nasa screen") })
        row.addView(chip("🎓 Turuan ako") { prefill("turuan mo ako ") })
        row.addView(chip("📷 Camera") { startActivity(Intent(this@ChatActivity, CameraActivity::class.java)) })
        row.addView(chip("≋ Live") { live() })
        stopChip = chip("■ STOP", Hud.AMBER) { tuc.jarvis.stop() }.also { row.addView(it) }
        addView(row)
    }

    private fun inputRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(dp(10), dp(6), dp(10), dp(10))
        input = EditText(context).apply {
            Hud.label(this, sizeSp = 16f)
            hint = "Mag-type kay Jarvis…"
            setHintTextColor(Hud.TEXT_DIM)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, id, e -> if (id == EditorInfo.IME_ACTION_SEND || e?.keyCode == KeyEvent.KEYCODE_ENTER) { send(); true } else false }
            background = GradientDrawable().apply { setColor(Color.argb(150, 0, 22, 36)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = dp(22).toFloat() }
            setPadding(dp(16), dp(11), dp(16), dp(11))
        }
        addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        addView(round("🎙", "Magsalita") { mic() })
        addView(round("➤", "Ipadala") { send() })
    }

    // ---- messages --------------------------------------------------------------------------------------

    private fun render() {
        val msgs = log.messages
        if (msgs.size == shown && msgs.all { views.containsKey(it.id) }) { msgs.forEach { m -> views[m.id]?.let { bind(it, m) } }; return }
        list.removeAllViews(); views.clear()
        if (msgs.isEmpty()) list.addView(welcome())
        for (m in msgs) { val v = bubble(m); views[m.id] = v; list.addView(v) }
        shown = msgs.size
        refreshState()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubble(m: ChatLog.Msg): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) }
        when (m.who) {
            ChatLog.Who.USER -> {
                lp.gravity = Gravity.END; lp.marginStart = dp(48)
                box.background = GradientDrawable().apply { setColor(Color.argb(60, 0, 229, 255)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = dp(16).toFloat() }
                box.setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            ChatLog.Who.TUC -> {
                lp.gravity = Gravity.START; lp.marginEnd = dp(28)
                box.background = Hud.PanelDrawable(this)
                box.setPadding(dp(16), dp(12), dp(16), dp(12))
                box.addView(Hud.label(TextView(this), mono = true, sizeSp = 10f, color = Hud.CYAN).apply { text = "JARVIS"; setPadding(0, 0, 0, dp(3)) })
            }
            ChatLog.Who.SYSTEM -> { lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = dp(4) }
        }
        box.layoutParams = lp
        val body = Hud.label(TextView(this), mono = m.who == ChatLog.Who.SYSTEM, sizeSp = if (m.who == ChatLog.Who.SYSTEM) 11f else 15.5f,
            color = if (m.who == ChatLog.Who.SYSTEM) Hud.TEXT_DIM else Hud.TEXT).apply { setTextIsSelectable(true); tag = "body"; setLineSpacing(0f, 1.12f) }
        box.addView(body)
        val extra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; tag = "extra" }
        box.addView(extra)
        bind(box, m)
        return box
    }

    private fun bind(v: View, m: ChatLog.Msg) {
        val box = v as LinearLayout
        (box.findViewWithTag<TextView>("body")).text = if (m.who == ChatLog.Who.TUC) Md.render(m.text) else m.text
        val extra = box.findViewWithTag<LinearLayout>("extra")
        extra.removeAllViews()
        m.question?.let {
            extra.addView(chip("OO, GAWIN", Hud.CYAN) { log.answer(m, true) })
            extra.addView(chip("HINDI", Hud.AMBER) { log.answer(m, false) })
        }
        m.answered?.let { extra.addView(Hud.label(TextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = if (it) "✓ Oo" else "✗ Hindi"; setPadding(0, dp(6), 0, 0) }) }
        m.replay?.let { i ->
            extra.addView(Hud.label(TextView(this), mono = true, sizeSp = 11.5f, color = Hud.CYAN).apply {
                text = "↗ ITURO ULIT SA SCREEN"; setPadding(0, dp(8), 0, 0)
                setOnClickListener { TucAccessibilityService.instance?.replay(i) }
            })
        }
    }

    private fun welcome() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(40), dp(8), dp(8))
        addView(Hud.label(TextView(context), sizeSp = 26f).apply { text = "Ano ang maitutulong ko?" })
        addView(Hud.label(TextView(context), sizeSp = 14f, color = Hud.TEXT_DIM).apply {
            text = "Magtanong ng kahit ano, o utusan ako: kaya kong gawin at ituro ang mga bagay sa phone mo."
            setPadding(0, dp(6), 0, dp(18))
        })
        for (row in EXAMPLES.chunked(2)) addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            for (e in row) addView(example(e), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(8) })
        })
    }

    private fun example(t: String) = Hud.label(TextView(this), sizeSp = 13.5f).apply {
        text = t
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply { setColor(Color.argb(110, 0, 22, 36)); setStroke(dp(1), Hud.CYAN_FAINT); cornerRadius = dp(10).toFloat() }
        setOnClickListener { tuc.jarvis.send(t) }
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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        TucAccessibilityService.instance?.let { it.askByVoice(inApp = true); return }
        log.state = ChatLog.State.LISTENING
        voice.listen(
            onPartial = { input.setText(it) },
            onError = { log.state = ChatLog.State.IDLE; log.setStatus(it) },
        ) { log.state = ChatLog.State.IDLE; input.setText(""); tuc.jarvis.send(it, spoken = true) }
    }

    private fun live() {
        val svc = TucAccessibilityService.instance ?: return toast("Kailangan si TUC sa Accessibility para sa Live.")
        svc.toggleLive()
    }

    private fun newChat() { log.clear(); input.setText("") }

    private fun refreshState() {
        if (!::stateLine.isInitialized) return
        stateLine.text = when (log.state) {
            ChatLog.State.IDLE -> "● HANDA" + if (log.status.isNotBlank()) " · ${log.status.take(60)}" else ""
            ChatLog.State.LISTENING -> "🎙 NAKIKINIG…" + if (log.status.isNotBlank()) " ${log.status.take(60)}" else ""
            ChatLog.State.THINKING -> "⟳ NAG-IISIP…"
            ChatLog.State.ACTING -> "⚙ GINAGAWA… (STOP para itigil)"
            ChatLog.State.LIVE -> "≋ LIVE"
        }
        stateLine.setTextColor(if (log.state == ChatLog.State.IDLE) Hud.CYAN else Hud.AMBER)
        stopChip.visibility = if (log.state == ChatLog.State.ACTING || tuc.jarvis.working) View.VISIBLE else View.GONE
    }

    private fun refreshPower() {
        val acc = TucAccessibilityService.instance != null
        val via = Privileged.via().label
        val wake = tuc.settings.wakeOn
        powerLine.text = listOf(
            if (acc) "ACCESSIBILITY ✓" else "ACCESSIBILITY ✗",
            if (via.isNotBlank()) "${via.uppercase()} ✓" else "SHIZUKU ✗",
            if (wake && acc) "\"${tuc.settings.wakeName.uppercase()}\" 🎙" else "WAKE ○",
        ).joinToString("  ·  ") + if (!acc || via.isBlank()) "   ▸ ayusin" else ""
        powerLine.setTextColor(if (acc && via.isNotBlank()) Hud.TEXT_DIM else Hud.AMBER)
        refreshState()
    }

    // ---- widgets -----------------------------------------------------------------------------------------

    private fun chip(t: String, accent: Int = Hud.CYAN, onClick: () -> Unit) = Hud.label(TextView(this), mono = true, sizeSp = 11.5f, color = accent).apply {
        text = t
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply { setColor(Color.argb(40, 0, 229, 255)); setStroke(dp(1), accent); cornerRadius = dp(16).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8); topMargin = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun icon(glyph: String, desc: String, onClick: () -> Unit) = Hud.label(TextView(this), sizeSp = 20f, color = Hud.CYAN).apply {
        text = glyph; contentDescription = desc; gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    private fun round(glyph: String, desc: String, onClick: () -> Unit) = Hud.label(TextView(this), sizeSp = 18f, color = Hud.CYAN).apply {
        text = glyph; contentDescription = desc; gravity = Gravity.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(60, 0, 229, 255)); setStroke(dp(1), Hud.CYAN) }
        layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private val BG = Color.rgb(3, 9, 18)
        private val EXAMPLES = listOf(
            "i-on ang flashlight", "buksan ang YouTube at hanapin ang lofi",
            "ituro ang Play Store", "basahin ang mga notification ko",
            "i-on ang dark mode", "isara lahat ng apps",
            "tawagan si Mama", "ano ang magandang ulam ngayong gabi?",
        )
    }
}

/** Just enough Markdown for chat answers: **bold**, `code`, and "- " lists as bullets. */
object Md {
    fun render(s: String): CharSequence {
        val out = SpannableStringBuilder()
        val lines = s.lines()
        lines.forEachIndexed { i, raw ->
            var line = raw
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
            if (i < lines.lastIndex) out.append('\n')
        }
        return out
    }
}
