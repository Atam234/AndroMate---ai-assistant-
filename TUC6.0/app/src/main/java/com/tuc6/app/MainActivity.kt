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
import com.tuc6.app.agent.PowerSetup
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.RootShell
import com.tuc6.app.agent.ShizukuShell
import com.tuc6.app.wake.WakeService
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
 * Settings, behind ⚙ in the chat: pick an AI and paste its key (and test it), give TUC full control
 * through Shizuku or root, turn on TUC over your apps, the wake word. Everything else hides under
 * "Advanced". Settings save themselves.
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
    private lateinit var wakeSwitch: TextView
    private lateinit var wakeName: EditText
    private lateinit var picoKey: EditText
    private lateinit var shizukuState: TextView
    private lateinit var wakeState: TextView
    private lateinit var sayReply: CheckBox
    private lateinit var contactsButton: TextView
    private val sensitivityButtons = mutableListOf<Pair<com.tuc6.core.wake.WakeSensitivity, TextView>>()
    private lateinit var crashState: TextView
    private lateinit var batteryButton: TextView
    private val ticker = object : Runnable { override fun run() { refreshStates(); window.decorView.postDelayed(this, 700) } }
    private lateinit var shizukuButton: TextView
    private lateinit var powerState: TextView
    private lateinit var powerResult: TextView
    private lateinit var rootButton: TextView
    private val shizukuListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refreshStates() } }
    private val presetNames = ProviderConfig.PRESETS.keys.toList()
    private val kinds = ProviderKind.entries.map { it.name }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Hud.GLASS_DEEP
        window.navigationBarColor = Hud.GLASS_DEEP
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(3, 9, 18)); addView(page()) })
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) }
    }

    override fun onDestroy() { runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }; super.onDestroy() }

    override fun onResume() { super.onResume(); window.decorView.post(ticker) }
    override fun onPause() { super.onPause(); window.decorView.removeCallbacks(ticker); save() }

    /** On in Accessibility settings, even before (or between) its connections. */
    private fun serviceEnabled(): Boolean {
        val list = SystemSettings.Secure.getString(contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return list.split(':').any { it.startsWith("$packageName/") }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); refreshStates()
    }

    private fun refreshStates() {
        val connected = TucAccessibilityService.instance != null
        val on = connected || serviceEnabled()
        serviceState.text = when {
            connected -> "✓ NAKA-ON — nakikita at naituturo ni TUC ang screen." + if (PowerSetup.canWriteSecure(this)) " Kusa siyang babalik kapag pinatay ng Android." else ""
            on -> "⟳ NAKA-ON sa settings, kumokonekta pa… Kung matagal, i-off at i-on ulit ang TUC6.0 sa Accessibility."
            else -> "✗ NAKA-OFF — buksan, piliin ang TUC6.0, at i-on."
        }
        serviceState.setTextColor(if (on) Hud.CYAN else Hud.AMBER)
        serviceButton.text = if (on) "Buksan ang Accessibility settings" else "I-on ang TUC ▸"
        val free = getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        batteryButton.text = if (free) "✓ Hindi papatayin ng battery saver" else "Huwag patayin ng battery saver ▸"
        batteryButton.setTextColor(if (free) Hud.TEXT_DIM else Hud.AMBER)
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val ear = TucAccessibilityService.instance?.ear
        val wake = s.wakeOn
        wakeSwitch.text = if (wake) "■ Patayin ang \"${s.wakeName}\"" else "▶ Buhayin ang \"${s.wakeName}\""
        wakeSwitch.setTextColor(if (wake) Hud.AMBER else Hud.CYAN)
        val err = ear?.lastError.orEmpty()
        wakeState.text = when {
            !wake -> "○ Hindi nakikinig. I-tap ang Buhayin, saka sabihin: \"${s.wakeName}\"."
            ear == null -> "⚠ Naka-off si TUC sa Accessibility (hakbang 2), kaya walang nakikinig."
            err.isNotBlank() -> "⚠ $err\nTainga: ${ear.engine}" + levelLine(ear.level) + heardLine(ear.lastHeard, ear.heardAt)
            else -> "✓ Nakikinig gamit ang ${ear.engine}. Sabihin: \"${s.wakeName}\"" + levelLine(ear.level) + heardLine(ear.lastHeard, ear.heardAt)
        }
        for ((level, b) in sensitivityButtons) {
            val chosen = level == s.wakeSensitivity
            b.setTextColor(if (chosen) Hud.CYAN else Hud.TEXT_DIM)
            b.text = if (chosen) "● ${level.label}" else level.label
        }
        wakeState.setTextColor(if (wake && ear != null && err.isBlank()) Hud.CYAN else if (wake) Hud.AMBER else Hud.TEXT_DIM)
        val people = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        contactsButton.text = if (people) "✓ Puwede na ang \"tawagan si…\" at \"i-text si…\"" else "Payagan ang contacts at pagtawag ▸"
        contactsButton.setTextColor(if (people) Hud.TEXT_DIM else Hud.AMBER)
        crashState.text = if (s.lastCrash.isBlank()) "" else "Huling error ni TUC: ${s.lastCrash}"
        crashState.visibility = if (s.lastCrash.isBlank()) View.GONE else View.VISIBLE
        shizukuState.text = when {
            ShizukuShell.ready() -> "✓ Shizuku: KONEKTADO"
            ShizukuShell.running() -> "○ Shizuku: tumatakbo — i-tap sa ibaba para payagan si TUC."
            s.useRoot -> "○ Shizuku: wala — root ang gamit."
            else -> "○ Shizuku: wala. I-install at paganahin ito (Wireless debugging), o gamitin ang root."
        }
        shizukuState.setTextColor(if (ShizukuShell.ready()) Hud.CYAN else Hud.TEXT_DIM)
        shizukuButton.text = when {
            ShizukuShell.ready() -> "✓ Pinayagan na si TUC sa Shizuku"
            ShizukuShell.running() -> "Payagan si TUC sa Shizuku ▸"
            else -> "Paano i-install ang Shizuku ▸"
        }
        rootButton.text = if (Privileged.via() == Privileged.Via.ROOT) "✓ Root: gamit" else if (s.useRoot) "Root: subukan ulit ▸" else "Gamitin ang root (kung rooted ang phone) ▸"
        fun mark(ok: Boolean, t: String) = (if (ok) "✓ " else "○ ") + t
        val via = Privileged.via()
        powerState.text = listOf(
            if (via != Privileged.Via.NONE) "⚡ LAKAS: ${via.label.uppercase()} — kontrolado ni TUC ang system" else "⚡ LAKAS: wala pang Shizuku o root",
            mark(PowerSetup.canWriteSecure(this), "Kusang bumabalik si TUC sa Accessibility"),
            mark(PowerSetup.notificationsAllowed(this), "Nababasa ang notifications"),
            mark(PowerSetup.batteryFree(this), "Hindi pinapatay ng battery saver"),
            mark(people, "Contacts at pagtawag"),
            mark(mic, "Mikropono"),
            mark(android.provider.Settings.System.canWrite(this), "Liwanag at ikot ng screen"),
        ).joinToString("\n")
        powerState.setTextColor(if (via != Privileged.Via.NONE) Hud.CYAN else Hud.AMBER)
        micState.text = if (mic) "✓ Mikropono: pinayagan (para sa boses, opsyonal)" else "○ Mikropono: hindi pa pinapayagan (opsyonal, para sa boses)"
    }

    private fun page(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(48)) }
        col.addView(Hud.label(TextView(this), mono = true, sizeSp = 30f, color = Hud.CYAN).apply { text = "⚙ SETTINGS" })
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

        // Full control: Shizuku or root.
        col.addView(card("⚡ BUONG KONTROL: SHIZUKU / ROOT") { c ->
            c.addView(note("Sa Shizuku (o root), si TUC mismo ang mag-o-on/off ng Wi-Fi, Bluetooth, data, airplane, dark mode, battery saver, NFC, location; magsasara ng app, maglilinis ng RAM at cache, magre-restart; magta-tap at magta-type kahit naka-off ang Accessibility; at kusang ibabalik ang sarili kapag pinatay ng Android."))
            powerState = note("").also { c.addView(it) }
            shizukuState = note("").also { c.addView(it) }
            shizukuButton = hudButton("Shizuku") {
                if (ShizukuShell.running()) ShizukuShell.requestPermission()
                else startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/guide/setup/")))
            }.also { c.addView(it) }
            rootButton = hudButton("Root", accent = Hud.TEXT_DIM) { useRoot() }.also { c.addView(it) }
            c.addView(hudButton("⚡ Ibigay kay TUC ang buong kontrol") { giveAll() })
            powerResult = note("").also { c.addView(it) }
            c.addView(CheckBox(this).apply {
                text = "Kusang i-on ulit si TUC kapag pinatay ng Android"
                isChecked = s.keepOn; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on -> s.keepOn = on }
            })
            c.addView(hudButton("Payagan ang pagbasa ng notifications ▸", accent = Hud.TEXT_DIM) {
                startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
        })

        // Step 2: the pointer over other apps.
        col.addView(card("2 ▸ I-ON SI TUC SA SCREEN") { c ->
            c.addView(note("Para makita ni TUC ang screen, makaguhit ng marka sa ibabaw ng ibang app, at (kapag inutusan mo) makapag-tap para sa iyo."))
            serviceState = note("").also { c.addView(it) }
            serviceButton = hudButton("I-on ang TUC ▸") { startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }.also { c.addView(it) }
            batteryButton = hudButton("Huwag patayin ng battery saver ▸") {
                runCatching { startActivity(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    .onFailure { startActivity(Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }.also { c.addView(it) }
            micState = note("").also { c.addView(it) }
            c.addView(hudButton("Payagan ang mikropono at camera", accent = Hud.TEXT_DIM) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), 1)
            })
        })

        // Step 3: use it.
        col.addView(card("3 ▸ SUBUKAN") { c ->
            c.addView(note("Ang chat ay ang app mismo. Mula sa kahit anong app: tawagin si \"Jarvis\", o i-swipe pababa ang Quick Settings at idagdag ang tile na \"Jarvis\" para mabuksan ang chat sa isang pindot."))
            c.addView(hudButton("◀ Bumalik sa chat") { save(); finish() })
            c.addView(hudButton("Camera mode: ituro sa totoong mundo") { save(); startActivity(Intent(this, CameraActivity::class.java)) })
        })

        // Step 4: the agent that does things.
        col.addView(card("4 ▸ JARVIS AGENT: GAGAWIN PARA SA IYO") { c ->
            c.addView(note("Sabihin ang \"Jarvis\" o i-type ang utos sa chat: \"Jarvis, buksan ang YouTube at hanapin ang lofi\", \"i-on ang Bluetooth\". Bago magpadala, magbayad, magbura o tumawag, magtatanong muna siya. Hindi siya nagta-type ng password o OTP. May STOP button sa itaas habang gumagawa siya."))
            wakeName = field(c, "Pangalan na gigising sa kanya", s.wakeName)
            c.addView(note("Sa phone mismo nakikinig si TUC: walang key, walang internet, at pinapalakas niya ang mahinang boses. Sabihin ang \"Jarvis\", hintayin ang \"ting\", saka ang utos."))
            c.addView(Hud.label(TextView(this), mono = true, sizeSp = 11f, color = Hud.TEXT_DIM).apply { text = "GAANO KADALING MARINIG"; setPadding(0, dp(10), 0, 0) })
            c.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                sensitivityButtons.clear()
                for (level in com.tuc6.core.wake.WakeSensitivity.entries.reversed()) {
                    val b = hudButton(level.label) { s.wakeSensitivity = level; refreshStates() }
                    b.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(6); marginEnd = dp(6) }
                    sensitivityButtons += level to b
                    addView(b)
                }
            })
            c.addView(note("Mataas: naririnig kahit mahina o malayo ka. Kung nagigising siya nang hindi mo tinatawag, ibaba sa Katamtaman o Mababa."))
            sayReply = CheckBox(this).apply {
                text = "Sumagot ng boses (\"Opo?\") sa halip na \"ting\" (mas mabagal)"
                isChecked = s.wakeSayReply; setTextColor(Hud.TEXT)
                setOnCheckedChangeListener { _, on -> s.wakeSayReply = on }
            }.also { c.addView(it) }
            wakeSwitch = hudButton("▶ Buhayin") { toggleWake() }.also { c.addView(it) }
            wakeState = note("").also { c.addView(it) }
            picoKey = field(c, "Picovoice AccessKey (opsyonal, hindi na kailangan)", s.picovoiceKey, secret = true)
            c.addView(note("AGAD, WALANG AI: flashlight, volume, music, liwanag, alarm, timer, oras, baterya, screenshot, buksan o isara ang app, isara lahat ng app, linisin ang cache, dark mode, battery saver, NFC, restart, basahin ang notifications, YouTube, Google, daan papunta sa isang lugar, \"tawagan si Mama\", \"i-text si Ben: pauwi na ako\". Ang mas mahaba, ang agent ang gagawa."))
            contactsButton = hudButton("Payagan ang contacts at pagtawag ▸", accent = Hud.TEXT_DIM) {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE), 4)
            }.also { c.addView(it) }
            crashState = note("").also { it.setTextColor(Hud.AMBER); c.addView(it) }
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
        s.wakeName = wakeName.text.toString().ifBlank { "Jarvis" }
        s.picovoiceKey = picoKey.text.toString()
    }

    /** Everything through Shizuku or root, in one go. */
    private fun giveAll() {
        if (!Privileged.ready()) { powerResult.text = "Ikonekta muna ang Shizuku (o gamitin ang root), saka pindutin ulit."; powerResult.setTextColor(Hud.AMBER); return }
        powerResult.text = "⟳ Ibinibigay…"; powerResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val steps = withContext(Dispatchers.IO) { runCatching { PowerSetup.giveAll(this@MainActivity) }.getOrElse { listOf(PowerSetup.Step("Hindi nagawa: ${it.message}", false)) } }
            powerResult.text = steps.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.name }
            powerResult.setTextColor(if (steps.all { it.ok }) Hud.CYAN else Hud.AMBER)
            refreshStates()
        }
    }

    private fun useRoot() {
        powerResult.text = "⟳ Tinatanong ang root… (payagan sa root manager)"; powerResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { RootShell.check() }
            s.useRoot = ok
            powerResult.text = if (ok) "✓ Root: gumagana. Pindutin ang \"Ibigay ang buong kontrol\"." else "✗ Walang root sa phone na ito (o hindi pinayagan)."
            powerResult.setTextColor(if (ok) Hud.CYAN else Hud.AMBER)
            refreshStates()
        }
    }

    private fun heardLine(h: String, at: Long): String {
        if (h.isBlank()) return ""
        val ago = if (at > 0) (android.os.SystemClock.elapsedRealtime() - at) / 1000 else -1
        return "\nHuling narinig: \"${h.take(80)}\"" + if (ago >= 0) " ($ago s ang nakalipas)" else ""
    }

    /** A live meter of how loud the microphone hears you, so a too-quiet microphone shows. */
    private fun levelLine(level: Float): String {
        if (level < 0f) return ""
        val bars = (kotlin.math.sqrt(level.coerceIn(0f, 1f)) * 10).toInt().coerceIn(0, 10)
        return "\nLakas ng naririnig: " + "▮".repeat(bars) + "▯".repeat(10 - bars)
    }

    private fun toggleWake() {
        save()
        if (s.wakeOn) { s.wakeOn = false; WakeService.stop(this); refreshStates(); return }
        val need = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.RECORD_AUDIO in need) { requestPermissions(need.toTypedArray(), 2); toast("Payagan ang mikropono, saka i-tap ulit."); return }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 3)
        if (TucAccessibilityService.instance == null) toast("I-on din si TUC (hakbang 2) para may sasagot sa \"${s.wakeName}\".")
        s.wakeOn = true // the accessibility service sees this and starts listening
        WakeService.start(this) // the notification; it also helps some phones allow the microphone
        wakeSwitch.postDelayed(::refreshStates, 500)
    }

    private fun testKey() {
        save()
        val cfg = brainConfig()
        if (cfg.apiKey.isBlank()) { keyResult.text = "✗ Ilagay muna ang API key."; keyResult.setTextColor(Hud.AMBER); return }
        keyResult.text = "⟳ Sinusubukan…"; keyResult.setTextColor(Hud.TEXT_DIM)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { TucBrain(LlmClient(cfg, UrlConnectionTransport())).ping() } }
            r.onSuccess { keyResult.text = "✓ Gumagana! (${cfg.model})"; keyResult.setTextColor(Hud.CYAN) }
                .onFailure { keyResult.text = "✗ Hindi gumana: ${com.tuc6.core.llm.LlmErrors.friendly(it, cfg.model)}"; keyResult.setTextColor(Hud.AMBER) }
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
