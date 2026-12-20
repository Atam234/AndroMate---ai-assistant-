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
