package com.tuc6.app

import android.app.Application
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.UrlConnectionTransport

class TucApp : Application() {
    lateinit var settings: Settings
        private set

    /** The one conversation with Jarvis (the chat screen, the wake word, the agent). */
    val chat by lazy { com.tuc6.app.chat.ChatLog(this) }
    val jarvis by lazy { com.tuc6.app.chat.Jarvis(this) }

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

    /** The brain alone, for the agent's one-JSON-action replies. */
    fun client(): LlmClient = LlmClient(settings.brain, UrlConnectionTransport())

    /** A brain built from the current settings (cheap: no connection is held). */
    fun brain(): TucBrain {
        val http = UrlConnectionTransport()
        return TucBrain(
            LlmClient(settings.brain, http),
            settings.grounder?.let { LlmClient(it, http) },
            language = settings.language,
        )
    }
}

val android.content.Context.tuc: TucApp get() = applicationContext as TucApp
