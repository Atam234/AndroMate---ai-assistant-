package com.tuc6.app

import android.app.Application
import com.tuc6.core.agent.Spoken
import com.tuc6.core.agent.Tagalog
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

    /** What he remembers about you. */
    val memories by lazy { com.tuc6.app.memory.Memories(this) }

    /** The chat head: the same conversation in a small bubble over other apps, when it is turned on. */
    val head by lazy { com.tuc6.app.head.Head(this) }

    /** Whoever is asked to scroll, there is one page and one way to stop it. */
    val scroller by lazy { com.tuc6.app.agent.Scroller(this) { com.tuc6.app.access.TucAccessibilityService.instance } }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        com.tuc6.app.agent.Privileged.init(this)
        registerActivityLifecycleCallbacks(head)
        head.refresh()
        // Android turned TUC off in Accessibility (a crash, battery saving, an update): put it back,
        // if Shizuku or root once allowed TUC to (Settings ▸ "Ibigay ang buong kontrol").
        if (settings.keepOn) Thread { runCatching { com.tuc6.app.agent.AccessGuard.ensureOn(this) } }.start()
        // If TUC ever crashes, keep the reason so the app can show it (Android turns a crashing
        // accessibility service off, and otherwise nobody would know why).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> runCatching { recordError(e) }; previous?.uncaughtException(t, e) }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); head.turned() }

    /** Memory runs short: the phone's own ears let go of theirs. */
    @Suppress("DEPRECATION") // still told to older phones, and to newer ones in the background
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE) { com.tuc6.app.voice.PhoneEar.release(); com.tuc6.app.voice.QuickEar.release() }
    }

    fun recordError(e: Throwable) {
        val where = e.stackTrace.firstOrNull { it.className.startsWith("com.tuc6") }?.let { " @ ${it.fileName}:${it.lineNumber}" }.orEmpty()
        settings.lastCrash = "${java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US).format(java.util.Date())}: ${e.javaClass.simpleName}: ${e.message?.take(160)}$where"
    }

    /** Pages of the web, for looking things up. */
    var web: com.tuc6.core.web.Fetch = com.tuc6.core.web.UrlFetch()
    val pictures by lazy { com.tuc6.app.web.Pictures(this) }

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

    // ---- the language you speak -----------------------------------------------------------------------

    /** You speak Tagalog (or Taglish): so does Jarvis. Goes by your last words; before any, by the language chosen for listening. */
    val tagalog: Boolean get() = when {
        settings.languageAuto -> settings.spokeTagalog ?: settings.voiceLanguage.startsWith("fil")
        else -> Spoken.wantsFilipino(settings.language)
    }

    /** Something you said or typed. "Open YouTube" and the like change nothing. */
    fun heard(words: String) { Spoken.speaks(words)?.let { settings.spokeTagalog = it } }

    /** The language the AI is told to answer in. */
    val answerLanguage: String get() = when {
        !settings.languageAuto -> settings.language
        tagalog -> "natural everyday Tagalog as spoken in Manila (common English words mixed in are fine), because that is what the user speaks"
        else -> "English"
    }

    /** One of TUC's own fixed sentences, in the language you speak. */
    fun phrase(english: String): String = if (tagalog) Tagalog.of(english) else english

    /** A brain built from the current settings (cheap: connections are shared). */
    fun brain(): TucBrain =
        TucBrain(client(), settings.grounder?.let { LlmClient(it, http) }, language = answerLanguage, talker = client(chat = true), memory = memories.told)
}

val android.content.Context.tuc: TucApp get() = applicationContext as TucApp
