package com.tuc6.app

import android.app.Application
import com.tuc6.core.agent.TucBrain
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.UrlConnectionTransport

class TucApp : Application() {
    lateinit var settings: Settings
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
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
