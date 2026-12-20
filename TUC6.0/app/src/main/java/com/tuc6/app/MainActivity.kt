package com.tuc6.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.text.InputType
import android.view.Gravity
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
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.overlay.Hud
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Setup in three steps: pick an AI and paste its key (and test it), turn on TUC over your apps,
 * try it. Everything else hides under "Advanced". Settings save themselves.
 */
class MainActivity : AppCompatActivity() {
    private val s get() = tuc.settings
    private lateinit var keyResult: TextView
    private lateinit var serviceState: TextView
    private lateinit var serviceButton: TextView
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
    private lateinit var seconds: EditText
    private lateinit var speak: CheckBox
    private val presetNames = ProviderConfig.PRESETS.keys.toList()
    private val kinds = ProviderKind.entries.map { it.name }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Hud.GLASS_DEEP
        window.navigationBarColor = Hud.GLASS_DEEP
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(page()) })
    }

    override fun onResume() { super.onResume(); refreshStates() }
    override fun onPause() { super.onPause(); save() }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); refreshStates()
    }

    private fun refreshStates() {
        val on = TucAccessibilityService.instance != null
        serviceState.text = if (on) "✓ NAKA-ON — makikita mo ang maliit na TUC sa gilid ng screen." else "✗ NAKA-OFF — buksan, piliin ang TUC6.0, at i-on."
        serviceState.setTextColor(if (on) Hud.CYAN else Hud.AMBER)
        serviceButton.text = if (on) "Buksan ang Accessibility settings" else "I-on ang TUC ▸"
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micState.text = if (mic) "✓ Mikropono: pinayagan (para sa boses, opsyonal)" else "○ Mikropono: hindi pa pinapayagan (opsyonal, para sa boses)"
    }

    private fun page(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(48)) }
        col.addView(Hud.label(TextView(this), mono = true, sizeSp = 30f, color = Hud.CYAN).apply { text = "TUC6.0" })
        col.addView(Hud.label(TextView(this), sizeSp = 15f, color = Hud.TEXT_DIM).apply {
            text = "Ang AI na hindi lang sumasagot — itinuturo nito kung nasaan sa screen o sa camera."
            setPadding(0, dp(4), 0, dp(12))
        })

        // Step 1: the brain.
        col.addView(card("1 ▸ PUMILI NG AI") { c ->
            c.addView(note("Saan kukuha ng talino si TUC. Kailangan ng API key mula sa napiling provider."))
            preset = spinner(presetNames).also { c.addView(it) }
            key = field(c, "API key", s.brain.apiKey, secret = true)
            c.addView(hudButton("Subukan ang key") { testKey() })
            keyResult = note("").also { c.addView(it) }
        })

        // Step 2: the pointer over other apps.
        col.addView(card("2 ▸ I-ON SI TUC SA SCREEN") { c ->
            c.addView(note("Para makita ni TUC ang screen at makaguhit ng marka sa ibabaw ng ibang app. Hindi siya kailanman nagta-tap para sa iyo."))
            serviceState = note("").also { c.addView(it) }
            serviceButton = hudButton("I-on ang TUC ▸") { startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }.also { c.addView(it) }
            micState = note("").also { c.addView(it) }
            c.addView(hudButton("Payagan ang mikropono at camera", accent = Hud.TEXT_DIM) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), 1)
            })
        })

        // Step 3: use it.
        col.addView(card("3 ▸ SUBUKAN") { c ->
            c.addView(note("Sa kahit anong app: pindutin ang maliit na TUC para mag-chat, o i-hold para magsalita."))
            c.addView(hudButton("Buksan ang chat sa ibabaw ng screen") {
                val svc = TucAccessibilityService.instance ?: return@hudButton toast("I-on muna si TUC (hakbang 2).")
                save(); moveTaskToBack(true)
                window.decorView.postDelayed({ svc.openChat() }, 600)
            })
            c.addView(hudButton("Camera mode: ituro sa totoong mundo") { save(); startActivity(Intent(this, CameraActivity::class.java)) })
        })

        // Advanced: hidden until asked for.
        val advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val toggle = Hud.label(TextView(this), mono = true, sizeSp = 13f, color = Hud.CYAN).apply {
            text = "ADVANCED ▾"; setPadding(dp(4), dp(20), dp(4), dp(8))
        }
        toggle.setOnClickListener {
            val show = advanced.visibility != View.VISIBLE
            advanced.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "ADVANCED ▴" else "ADVANCED ▾"
        }
        col.addView(toggle)
        advanced.addView(card("MODEL") { c ->
            kind = spinner(kinds).also { it.setSelection(kinds.indexOf(s.brain.kind.name)); c.addView(it) }
            base = field(c, "Base URL", s.brain.baseUrl)
            model = field(c, "Model", s.brain.model)
        })
        advanced.addView(card("GROUNDER (opsyonal, hal. UGround)") { c ->
            c.addView(note("Pangalawang model para sa mas tumpak na pagturo."))
            val g = s.grounder ?: ProviderConfig.PRESETS.getValue("UGround on vLLM (grounder)")
            useGrounder = CheckBox(this).apply { text = "Gamitin"; isChecked = s.grounder != null; setTextColor(Hud.TEXT) }
            c.addView(useGrounder)
            gBase = field(c, "Base URL", g.baseUrl); gKey = field(c, "API key", g.apiKey, secret = true); gModel = field(c, "Model", g.model)
        })
        advanced.addView(card("LIVE VOICE (Gemini Live)") { c ->
            liveKey = field(c, "Gemini API key", s.geminiLiveKey, secret = true)
            liveModel = field(c, "Live model", s.geminiLiveModel)
        })
        advanced.addView(card("PAG-UUGALI") { c ->
            language = field(c, "Wika ng sagot", s.language)
            seconds = field(c, "Ilang segundo bago mawala ang marka", s.markSeconds.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
            speak = CheckBox(this).apply { text = "Basahin nang malakas pati ang sagot sa tinype na tanong"; isChecked = s.speak; setTextColor(Hud.TEXT) }
            c.addView(speak)
        })
        col.addView(advanced)
        col.addView(note("Privacy: ang screenshot at mga label ng screen ay ipinapadala lang sa AI na pinili mo, at kapag nagtanong ka lang. Hindi ipinapadala ang laman ng password field.").apply { setPadding(dp(4), dp(20), dp(4), 0) })

        // Picking a preset fills the advanced fields; the current settings pick the initial preset.
        val current = presetNames.indexOfFirst { ProviderConfig.PRESETS[it]?.baseUrl == s.brain.baseUrl }.coerceAtLeast(0)
        preset.setSelection(current)
        var first = true
        preset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (first) { first = false; return }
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
        s.brain = brainConfig()
        s.grounder = if (useGrounder.isChecked) ProviderConfig(ProviderKind.OPENAI_COMPATIBLE, gBase.text.toString().trim(), gKey.text.toString().trim(), gModel.text.toString().trim()) else null
        s.geminiLiveKey = liveKey.text.toString().trim()
        s.geminiLiveModel = liveModel.text.toString().trim().ifBlank { Settings.DEFAULT_LIVE_MODEL }
        s.language = language.text.toString().trim().ifBlank { s.language }
        s.markSeconds = seconds.text.toString().toIntOrNull() ?: 12
        s.speak = speak.isChecked
    }

    private fun testKey() {
        save()
        val cfg = brainConfig()
        if (cfg.apiKey.isBlank()) { keyResult.text = "✗ Ilagay muna ang API key."; keyResult.setTextColor(Hud.AMBER); return }
        keyResult.text = "⟳ Sinusubukan…"; keyResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { TucBrain(LlmClient(cfg, UrlConnectionTransport())).ping() } }
            r.onSuccess { keyResult.text = "✓ Gumagana! (${cfg.model})"; keyResult.setTextColor(Hud.CYAN) }
                .onFailure { keyResult.text = "✗ Hindi gumana: ${it.message?.take(160)}"; keyResult.setTextColor(Hud.AMBER) }
        }
    }

    // ---- HUD widgets ------------------------------------------------------------------------------

    private fun card(title: String, content: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Hud.PanelDrawable(this@MainActivity)
        setPadding(dp(18), dp(16), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        addView(Hud.label(TextView(this@MainActivity), mono = true, sizeSp = 13f, color = Hud.CYAN).apply { text = title; setPadding(0, 0, 0, dp(6)) })
        content(this)
    }

    private fun note(t: String) = Hud.label(TextView(this), sizeSp = 14f, color = Hud.TEXT_DIM).apply { text = t; setPadding(0, dp(4), 0, dp(4)) }

    private fun hudButton(t: String, accent: Int = Hud.CYAN, onClick: () -> Unit) = Hud.label(TextView(this), mono = true, sizeSp = 13.5f, color = accent).apply {
        text = t; gravity = Gravity.CENTER
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = GradientDrawable().apply { setColor(Color.argb(35, 0, 229, 255)); setStroke(dp(1), accent); cornerRadius = dp(6).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup) =
                (super.getView(position, convertView, parent) as TextView).also { Hud.label(it, sizeSp = 16f) }
        }
        background = GradientDrawable().apply { setColor(Color.argb(120, 0, 20, 32)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = dp(6).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun field(c: LinearLayout, hint: String, value: String, secret: Boolean = false): EditText {
        c.addView(Hud.label(TextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = hint.uppercase(); setPadding(0, dp(10), 0, dp(2)) })
        return EditText(this).apply {
            Hud.label(this, sizeSp = 15f)
            setText(value); isSingleLine = true; setHintTextColor(Hud.TEXT_DIM)
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = GradientDrawable().apply { setColor(Color.argb(120, 0, 20, 32)); setStroke(dp(1), Hud.CYAN_SOFT); cornerRadius = dp(6).toFloat() }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            c.addView(this)
        }
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
