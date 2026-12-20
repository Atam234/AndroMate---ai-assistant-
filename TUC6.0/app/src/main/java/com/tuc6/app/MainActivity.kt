package com.tuc6.app

import android.Manifest
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.camera.CameraActivity
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind

/** Setup: choose the brain (any LLM API), turn on the pointer, open camera mode, try a question. */
class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private val s get() = tuc.settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), 1)
        setContentView(ScrollView(this).apply { addView(form()) })
    }

    override fun onResume() {
        super.onResume()
        status.text = if (TucAccessibilityService.instance != null) "✅ TUC pointer is ON. Look for the orange TUC bubble on any app."
        else "⚠️ TUC pointer is OFF. Tap \"Turn on TUC pointer\" and enable TUC6.0 under Installed apps / Downloaded apps."
    }

    private fun form(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(40)) }
        col.addView(TextView(this).apply { text = "TUC6.0"; textSize = 32f; setTypeface(typeface, Typeface.BOLD) })
        col.addView(TextView(this).apply { text = "Ang AI na hindi lang sumasagot — itinuturo nito kung nasaan sa screen o sa camera."; textSize = 15f })
        status = TextView(this).apply { setPadding(0, dp(16), 0, dp(8)); textSize = 15f }
        col.addView(status)
        col.addView(button("Turn on TUC pointer (Accessibility)") { startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) })
        col.addView(button("Camera mode: ituro sa totoong mundo") { startActivity(Intent(this, CameraActivity::class.java)) })

        col.addView(header("Brain (LLM API)"))
        val brainFields = providerFields(col, s.brain) { s.brain = it }

        col.addView(header("Grounder (optional, e.g. UGround on vLLM)"))
        val useGrounder = CheckBox(this).apply { text = "Use a separate grounding model for precise points"; isChecked = s.grounder != null }
        col.addView(useGrounder)
        val g = s.grounder ?: ProviderConfig.PRESETS.getValue("UGround on vLLM (grounder)")
        val grounderFields = providerFields(col, g) { if (useGrounder.isChecked) s.grounder = it }
        useGrounder.setOnCheckedChangeListener { _, on -> if (!on) s.grounder = null else grounderFields() }

        col.addView(header("Live voice (Gemini Live)"))
        val liveKey = field(col, "Gemini API key", s.geminiLiveKey, secret = true)
        val liveModel = field(col, "Live model", s.geminiLiveModel)

        col.addView(header("Behaviour"))
        val language = field(col, "Answer language", s.language)
        val seconds = field(col, "Seconds before marks disappear", s.markSeconds.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val speak = CheckBox(this).apply { text = "Speak answers"; isChecked = s.speak }
        col.addView(speak)

        col.addView(button("Save") {
            brainFields()
            if (useGrounder.isChecked) grounderFields()
            s.geminiLiveKey = liveKey.text.toString().trim()
            s.geminiLiveModel = liveModel.text.toString().trim().ifBlank { Settings.DEFAULT_LIVE_MODEL }
            s.language = language.text.toString().trim()
            s.markSeconds = seconds.text.toString().toIntOrNull() ?: 12
            s.speak = speak.isChecked
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        })

        col.addView(header("Try it"))
        val question = field(col, "Question (e.g. Saan ang Wi-Fi?)", "")
        col.addView(button("Ask about the screen (after 3 s)") {
            val svc = TucAccessibilityService.instance ?: return@button toast("Turn on the TUC pointer first.")
            val q = question.text.toString().ifBlank { return@button toast("Type a question.") }
            moveTaskToBack(true)
            window.decorView.postDelayed({ svc.ask(q) }, 3000)
        })
        col.addView(button("Teach me step by step (after 3 s)") {
            val svc = TucAccessibilityService.instance ?: return@button toast("Turn on the TUC pointer first.")
            val q = question.text.toString().ifBlank { return@button toast("Type what you want to learn.") }
            moveTaskToBack(true)
            window.decorView.postDelayed({ svc.teach(q) }, 3000)
        })
        col.addView(TextView(this).apply {
            setPadding(0, dp(16), 0, 0)
            text = "Bubble: tap = ask by voice · long-press = live conversation · during a lesson, tap = next step.\n" +
                "Privacy: a screenshot and the screen's labels are sent only to the providers above, only when you ask. Password fields are never sent as text. TUC never taps for you."
        })
        return col
    }

    /** Preset picker + kind/base/key/model fields. Returns a function that saves them through [save]. */
    private fun providerFields(col: LinearLayout, current: ProviderConfig, save: (ProviderConfig) -> Unit): () -> Unit {
        val names = listOf("Custom") + ProviderConfig.PRESETS.keys
        val preset = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, names) }
        col.addView(preset)
        val kinds = ProviderKind.entries.map { it.name }
        val kind = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, kinds)
            setSelection(kinds.indexOf(current.kind.name))
        }
        col.addView(kind)
        val base = field(col, "Base URL", current.baseUrl)
        val key = field(col, "API key", current.apiKey, secret = true)
        val model = field(col, "Model", current.model)
        var first = true
        preset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (first) { first = false; return }
                val p = ProviderConfig.PRESETS[names[pos]] ?: return
                kind.setSelection(kinds.indexOf(p.kind.name)); base.setText(p.baseUrl); model.setText(p.model)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return {
            save(ProviderConfig(ProviderKind.valueOf(kind.selectedItem as String), base.text.toString().trim(), key.text.toString().trim(), model.text.toString().trim()))
        }
    }

    private fun field(col: LinearLayout, hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true
        if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        col.addView(TextView(this@MainActivity).apply { text = hint; textSize = 12f; setPadding(0, dp(8), 0, 0) })
        col.addView(this)
    }

    private fun header(t: String) = TextView(this).apply { text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(24), 0, dp(4)) }
    private fun button(t: String, onClick: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { onClick() } }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
