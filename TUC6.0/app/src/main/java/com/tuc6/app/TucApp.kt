package com.tuc6.app

import android.app.Application
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.ModelPool
import com.tuc6.core.llm.ProviderKind
import com.tuc6.core.llm.UrlConnectionTransport

class TucApp : Application() {
    lateinit var settings: Settings
        private set

    /** The one conversation with Jarvis (the chat screen, the wake word, the agent). */
    val chat by lazy { com.tuc6.app.chat.ChatLog(this) }
    val jarvis by lazy { com.tuc6.app.chat.Jarvis(this) }

    /** Whoever is asked to scroll, there is one page and one way to stop it. */
    val scroller by lazy { com.tuc6.app.agent.Scroller(this) { com.tuc6.app.access.TucAccessibilityService.instance } }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        com.tuc6.app.agent.Privileged.init(this)
        // Android turned TUC off in Accessibility (a crash, battery saving, an update): put it back,
        // if Shizuku or root once allowed TUC to (Settings ▸ "Ibigay ang buong kontrol").
        if (settings.keepOn) Thread { runCatching { com.tuc6.app.agent.AccessGuard.ensureOn(this) } }.start()
        // If TUC ever crashes, keep the reason so the app can show it (Android turns a crashing
        // accessibility service off, and otherwise nobody would know why).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> runCatching { recordError(e) }; previous?.uncaughtException(t, e) }
    }

    fun recordError(e: Throwable) {
        val where = e.stackTrace.firstOrNull { it.className.startsWith("com.tuc6") }?.let { " @ ${it.fileName}:${it.lineNumber}" }.orEmpty()
        settings.lastCrash = "${java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US).format(java.util.Date())}: ${e.javaClass.simpleName}: ${e.message?.take(160)}$where"
    }

    private val http = UrlConnectionTransport()
    /** Which Gemini models are used up or busy, remembered from one question to the next. */
    private val pool = ModelPool()

    /**
     * The brain alone (the agent's one-JSON-action replies). With Gemini on automatic, the key's
     * other models stand in when one is used up or busy; [chat]: words only, the quickest first.
     */
    fun client(chat: Boolean = false): LlmClient {
        val b = settings.brain
        if (b.kind != ProviderKind.GEMINI || !settings.geminiAuto) return LlmClient(b, http, pool = pool)
        val others = GeminiModels.lineup(settings.geminiModels, settings.geminiTier, chat)
        val line = (if (chat) others + b.model else listOf(b.model) + others).distinct()
        return LlmClient(b.copy(model = line.first()), http, backups = line.drop(1), pool = pool)
    }

    /** A brain built from the current settings (cheap: connections are shared). */
    fun brain(): TucBrain =
        TucBrain(client(), settings.grounder?.let { LlmClient(it, http) }, language = settings.language, talker = client(chat = true))
}

val android.content.Context.tuc: TucApp get() = applicationContext as TucApp
