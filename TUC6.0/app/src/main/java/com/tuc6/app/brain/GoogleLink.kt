package com.tuc6.app.brain

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.lifecycleScope
import com.tuc6.app.Settings
import com.tuc6.app.overlay.Hud
import com.tuc6.app.tuc
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.JsonTools
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.llm.LlmException
import com.tuc6.core.llm.ProviderConfig
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI

/**
 * "Sign in with Google": Gemini becomes TUC's brain on the user's own Google account.
 *
 * Google lets an app call Gemini with a person's Google login only when the app's publisher has
 * registered it in Google Cloud. TUC has no publisher there, so it uses the free Gemini key that
 * Google AI Studio makes for the person's own account: pick the account on the phone, AI Studio
 * opens as that account, tap "Create API key" and copy it, and when you come back TUC takes the
 * key from the clipboard, picks the newest Gemini the key can use, tests it, and clears the clipboard.
 */
class GoogleLink(private val activity: AppCompatActivity, private val onStatus: (Status) -> Unit) {
    /** [ok] null: working on it. */
    data class Status(val ok: Boolean?, val text: String)

    private val s: Settings get() = activity.tuc.settings

    /** Set when TUC was left for AI Studio, so coming back (not every focus change) looks for the key. */
    private var awaySet: Boolean? = null
    private var away: Boolean
        get() = awaySet ?: waiting().also { awaySet = it } // read late: settings need the attached app
        set(v) { awaySet = v }

    private val pickAccount = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val email = r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (r.resultCode == Activity.RESULT_OK && !email.isNullOrBlank()) openStudio(email)
        else onStatus(Status(false, "No Google account picked. Tap \"Sign in with Google\" to try again."))
    }

    fun start() {
        val chooser = AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)
        try { pickAccount.launch(chooser) } catch (_: ActivityNotFoundException) { openStudio(null) }
    }

    private fun openStudio(email: String?) {
        s.googleAccount = email.orEmpty()
        s.googleCaughtKey = ""
        s.googleFrom = activity.javaClass.name
        s.googleSignInAt = System.currentTimeMillis()
        away = false // set when AI Studio covers TUC (onLeave), so a focus change before that is not a "return"
        val url = Uri.parse(STUDIO + (email?.let { "?authuser=" + Uri.encode(it) } ?: ""))
        val colors = CustomTabColorSchemeParams.Builder().setToolbarColor(Hud.GLASS_DEEP).build()
        try {
            CustomTabsIntent.Builder().setShowTitle(true).setDefaultColorSchemeParams(colors).build().launchUrl(activity, url)
        } catch (_: ActivityNotFoundException) {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, url)) }
        }
        val auto = com.tuc6.app.access.TucAccessibilityService.instance != null
        Toast.makeText(activity, if (auto) "TUC gets the key for you. Just wait." else "Tap the copy button next to a key (or \"Create API key\"), then come back to TUC.", Toast.LENGTH_LONG).show()
        onStatus(Status(null, if (auto) "⟳ TUC is getting your Gemini key from Google AI Studio…" else "⟳ Waiting for Google AI Studio: copy a key there, then come back here."))
    }

    /** From onStop: TUC went to the background while waiting for the key. */
    fun onLeave() { if (waiting()) away = true }

    /** From onWindowFocusChanged(true): Android lets an app read the clipboard only while it has focus. */
    fun onFocus() {
        if (!away || !waiting()) return
        away = false
        val caught = s.googleCaughtKey.takeIf { it.isNotBlank() }?.also { s.googleCaughtKey = "" }
        val key = caught ?: clipboardKey()
        if (key == null) {
            val auto = com.tuc6.app.access.TucAccessibilityService.instance != null
            onStatus(Status(false, if (auto) "The key did not come through. Tap \"Sign in with Google\" again and wait on the AI Studio page: TUC copies the key and comes back by itself."
                else "No key copied yet. In Google AI Studio tap the copy button next to a key (or \"Create API key\" first), then come back. Turn on TUC in Accessibility (step 2) and TUC does this for you."))
            return
        }
        connect(key)
    }

    /** The "Paste the key" button: the same, from a key the user copied by hand. */
    fun pasteFromClipboard() {
        val key = clipboardKey() ?: return onStatus(Status(false, "There is no Gemini key on the clipboard. It starts with \"AIza\"."))
        connect(key)
    }

    private fun clipboardKey(): String? {
        val cm = activity.getSystemService(ClipboardManager::class.java) ?: return null
        val text = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString() }.getOrNull()
        val key = GeminiModels.findKey(text) ?: return null
        runCatching { cm.clearPrimaryClip() } // the key does not stay where other apps can paste it
        return key
    }

    fun connect(key: String) {
        s.googleSignInAt = 0L
        onStatus(Status(null, "⟳ Connecting Gemini…"))
        activity.lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { GeminiSetup.connect(s, key) } }
            onStatus(r.fold({ Status(true, it) }, { Status(false, "✗ " + LlmErrors.friendly(it)) }))
        }
    }

    fun signOut() {
        val b = s.brain
        if (b.kind == ProviderKind.GEMINI) s.brain = b.copy(apiKey = "")
        if (s.geminiLiveKey == b.apiKey) s.geminiLiveKey = ""
        s.googleAccount = ""
        onStatus(Status(false, "Signed out. Jarvis has no brain until you sign in again."))
    }

    private fun waiting() = s.googleSignInAt != 0L && System.currentTimeMillis() - s.googleSignInAt < WAIT_MS

    companion object {
        const val STUDIO = "https://aistudio.google.com/apikey"
        private const val WAIT_MS = 30 * 60_000L
    }
}

/** Reads the models a key can use and makes the newest Gemini TUC's brain. Blocking: call off the main thread. */
object GeminiSetup {
    private const val RECHECK_MS = 3 * 24 * 3600_000L

    fun connect(s: Settings, key: String): String {
        val models = GeminiModels.parse(get(GeminiModels.LIST_URL, key))
        var note = ""
        var cfg = config(key, GeminiModels.pickBrain(models, s.geminiTier) ?: alias(s.geminiTier))
        try {
            TucBrain(LlmClient(cfg, UrlConnectionTransport())).ping()
        } catch (e: LlmException) {
            // Pro often has no free quota: fall back to Flash rather than fail.
            if (s.geminiTier != GeminiModels.Tier.SMART || e.status != 429) throw e
            cfg = config(key, GeminiModels.pickBrain(models, GeminiModels.Tier.FAST) ?: GeminiModels.FAST_ALIAS)
            TucBrain(LlmClient(cfg, UrlConnectionTransport())).ping()
            note = "\nPro has no free quota on this account, so TUC uses Flash."
        }
        s.brain = cfg
        s.geminiAuto = true
        s.geminiLiveKey = key
        GeminiModels.pickLive(models)?.let { s.geminiLiveModel = it }
        s.geminiCheckedAt = System.currentTimeMillis()
        val who = s.googleAccount.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return "✓ Signed in with Google$who. Jarvis thinks with ${GeminiModels.pretty(cfg.model)}.$note"
    }

    /** Every few days, move to the newest Gemini (Google retires old ones). Quiet when offline. */
    fun refreshIfStale(s: Settings) {
        val b = s.brain
        if (b.kind != ProviderKind.GEMINI || b.apiKey.isBlank() || !s.geminiAuto) return
        if (System.currentTimeMillis() - s.geminiCheckedAt < RECHECK_MS) return
        runCatching {
            val models = GeminiModels.parse(get(GeminiModels.LIST_URL, b.apiKey))
            if (models.isEmpty()) return
            val tier = if (b.model.contains("pro")) GeminiModels.Tier.SMART else GeminiModels.Tier.FAST
            GeminiModels.pickBrain(models, tier)?.let { if (it != b.model) s.brain = b.copy(model = it) }
            if (s.geminiLiveKey == b.apiKey) GeminiModels.pickLive(models)?.let { s.geminiLiveModel = it }
            s.geminiCheckedAt = System.currentTimeMillis()
        }
    }

    private fun alias(t: GeminiModels.Tier) = if (t == GeminiModels.Tier.SMART) GeminiModels.SMART_ALIAS else GeminiModels.FAST_ALIAS
    private fun config(key: String, model: String) = ProviderConfig(ProviderKind.GEMINI, GeminiModels.BASE_URL, key, model)

    private fun get(url: String, key: String): String {
        val c = URI.create(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("x-goog-api-key", key)
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JsonTools.errorMessage(JsonTools.json.parseToJsonElement(text)) }.getOrNull()
                throw LlmException("HTTP $code: ${msg ?: text.take(200)}", code)
            }
            return text
        } finally {
            c.disconnect()
        }
    }
}
