package com.tuc6.app.chat

import android.os.BatteryManager
import com.tuc6.app.TucApp
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.AccessGuard
import com.tuc6.app.agent.Apps
import com.tuc6.app.agent.Privileged
import com.tuc6.app.agent.QuickHands
import com.tuc6.app.agent.ShellPhone
import com.tuc6.app.voice.Voice
import com.tuc6.core.agent.AgentEvent
import com.tuc6.core.agent.AgentLoop
import com.tuc6.core.agent.AgentResult
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Wake
import com.tuc6.core.llm.LlmErrors
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the chat screen talks to. With TUC on in Accessibility everything goes to the service (it
 * sees and points). Without it, Jarvis still answers like any LLM chat, runs the instant commands,
 * and does orders through Shizuku or root ([ShellPhone]); first, if it may, it turns TUC back on.
 */
class Jarvis(private val app: TucApp) {
    private val log get() = app.chat
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, t ->
        app.recordError(t)
        runCatching { log.state = ChatLog.State.IDLE; log.add(ChatLog.Who.SYSTEM, "⚠ May error: ${t.message?.take(140)}") }
    })
    private val quickHands by lazy { QuickHands(app) { TucAccessibilityService.instance } }
    private val voice by lazy { Voice(app) }
    private var agentCancel: AtomicBoolean? = null

    /** Everything typed or said in the chat screen. */
    fun send(text: String, spoken: Boolean = false) {
        val t = text.trim()
        if (t.isEmpty()) return
        TucAccessibilityService.instance?.let { it.fromApp(t, spoken); return }
        scope.launch {
            // Allowed to (through Shizuku or root, once): turn TUC back on, then everything works as usual.
            val back = withContext(Dispatchers.IO) { AccessGuard.heal(app) }
            val svc = TucAccessibilityService.instance
            if (back && svc != null) svc.fromApp(t, spoken) else withoutAccessibility(t, spoken)
        }
    }

    private fun withoutAccessibility(text: String, spoken: Boolean) {
        val word = text.lowercase().trim().trimEnd('.', '!')
        if (word in STOP && agentCancel != null) { log.add(ChatLog.Who.USER, text); stop(); return }
        val said = Wake.command(text, app.settings.wakeName)?.takeIf { it.isNotBlank() } ?: text
        QuickCommand.parse(said)?.let { quick(it, said, spoken); return }
        when (Router.inApp(said) { onPhone(it) }) {
            Router.Mode.CHAT -> chat(said, spoken)
            Router.Mode.DO -> {
                log.add(ChatLog.Who.USER, said)
                if (Privileged.ready()) agent(said, spoken)
                else reply("Para magawa ko ito, kailangan si TUC sa Accessibility, o ang Shizuku (o root). Buksan ang ⚙ Settings.", spoken)
            }
            Router.Mode.POINT, Router.Mode.TEACH -> {
                log.add(ChatLog.Who.USER, said)
                reply("Para maituro ko sa screen, kailangang naka-on si TUC sa Accessibility. ⚙ Settings ▸ \"I-on si TUC\"" +
                    if (Privileged.ready()) ", o pindutin ang \"Ibigay ang buong kontrol\" para ako na ang mag-on." else ".", spoken)
            }
        }
    }

    // ---- answers in words ------------------------------------------------------------------------

    /** The chat as any LLM chat: no screen, no marks. Also used by the service for questions typed in the app. */
    fun chat(question: String, spoken: Boolean, addUser: Boolean = true) {
        val history = log.history()
        if (addUser) log.add(ChatLog.Who.USER, question)
        val reply = log.add(ChatLog.Who.TUC, "⟳ …")
        log.state = ChatLog.State.THINKING
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { app.brain().chat(question, history, about()) } }
            log.state = ChatLog.State.IDLE
            r.onSuccess { reply.text = it.ifBlank { "(Walang sagot.)" }; if (spoken || app.settings.speak) voice.say(it.substringBefore("\n\n")) }
                .onFailure { reply.text = "⚠ ${LlmErrors.friendly(it, app.settings.brain.model)}" }
        }
    }

    /** What this phone and TUC can do now, for the chat model. */
    private fun about(): String {
        val battery = runCatching { app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()
        return listOf(
            "Today is " + SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", Locale.US).format(Date()) + ".",
            if (battery != null) "Battery: $battery%." else "",
            "Accessibility (seeing and pointing): " + if (TucAccessibilityService.instance != null) "on." else "off.",
            "Shell rights: " + Privileged.via().label.ifBlank { "none (no Shizuku or root)" } + ".",
        ).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun reply(text: String, spoken: Boolean) {
        log.add(ChatLog.Who.TUC, text)
        if (spoken) voice.say(text)
    }

    private fun onPhone(subject: String): Boolean =
        Apps.find(app, subject) != null || SETTING_WORDS.containsMatchIn(subject.lowercase())

    // ---- instant commands ----------------------------------------------------------------------------

    private fun quick(cmd: QuickCommand, said: String, spoken: Boolean) {
        log.add(ChatLog.Who.USER, said)
        log.state = ChatLog.State.THINKING
        scope.launch {
            val out = withContext(Dispatchers.IO) { runCatching { quickHands.run(cmd) }.getOrElse { QuickHands.Outcome.Done("Hindi ko nagawa: ${it.message}") } }
            log.state = ChatLog.State.IDLE
            when (out) {
                is QuickHands.Outcome.Done -> reply("⚡ ${out.say}", spoken)
                is QuickHands.Outcome.Agent -> if (Privileged.ready()) agent(said, spoken) else reply("Kailangan si TUC sa Accessibility o ang Shizuku para dito.", spoken)
                is QuickHands.Outcome.Confirm -> {
                    if (spoken) voice.say(out.question)
                    log.ask("⚠ ${out.question}") { yes ->
                        if (!yes) { reply("Sige, hindi ko itinuloy.", spoken); return@ask }
                        scope.launch { reply("⚡ " + withContext(Dispatchers.IO) { runCatching { out.go() }.getOrElse { "Hindi ko nagawa: ${it.message}" } }, spoken) }
                    }
                }
            }
        }
    }

    // ---- the agent through Shizuku or root -------------------------------------------------------------

    private fun agent(goal: String, spoken: Boolean) {
        agentCancel?.set(true)
        val cancel = AtomicBoolean(false).also { agentCancel = it }
        val via = Privileged.via().label
        val reply = log.add(ChatLog.Who.TUC, "⟳ Ginagawa sa pamamagitan ng $via…")
        log.state = ChatLog.State.ACTING
        AgentNotice.show(app, goal)
        if (spoken) voice.say("Sige.")
        log.close() // step aside: the agent works on the app behind
        scope.launch {
            val phone = ShellPhone(app, ask = { _, reason -> confirm(reason, cancel) }, progress = { e -> scope.launch { progress(e, cancel) } })
            val r = withContext(Dispatchers.IO) {
                Thread.sleep(700) // the chat steps aside first: the agent must see the app behind it
                runCatching { AgentLoop(app.client(), phone, app.settings.language, app.settings.agentMaxSteps).run(goal) { cancel.get() } }
                    .getOrElse { AgentResult(false, LlmErrors.friendly(it, app.settings.brain.model), 0) }
            }
            if (agentCancel !== cancel) return@launch // stopped or replaced: already reported
            agentCancel = null
            AgentNotice.hide(app)
            log.state = ChatLog.State.IDLE
            val icon = when { r.ok -> "✓"; r.needsUser -> "?"; else -> "⚠" }
            reply.text = "$icon ${r.message}"
            if (r.needsUser) bringChat()
            if (spoken || app.settings.speak) voice.say(r.message)
        }
    }

    private fun progress(e: AgentEvent, cancel: AtomicBoolean) {
        if (cancel.get()) return
        when (e) {
            is AgentEvent.Step -> {
                val line = e.step.say.ifBlank { AgentLoop.describe(e.step.action, e.frame) }
                log.add(ChatLog.Who.SYSTEM, "${e.n} ▸ $line")
                AgentNotice.step(app, e.n, line)
            }
            is AgentEvent.Blocked -> log.add(ChatLog.Who.SYSTEM, "⛔ ${e.reason}")
            is AgentEvent.Retry -> Unit
        }
    }

    /** Asked from the agent's thread: the chat comes up with OO / HINDI, then steps aside again. */
    private fun confirm(reason: String, cancel: AtomicBoolean): Boolean {
        val latch = CountDownLatch(1)
        var yes = false
        scope.launch {
            log.ask("⚠ Kumpirmahin: $reason") { yes = it; latch.countDown() }
            bringChat()
        }
        while (!latch.await(500, TimeUnit.MILLISECONDS)) if (cancel.get()) return false
        if (yes) { log.close(); Thread.sleep(700) }
        return yes && !cancel.get()
    }

    /** The chat screen to the front, from the background: the shell may start it when the app may not. */
    private fun bringChat() {
        log.open()
        Thread { Privileged.tryRun(ShellCommands.start("${app.packageName}/${ChatActivity::class.java.name}")) }.start()
    }

    fun stop() {
        val c = agentCancel
        if (c != null) {
            c.set(true); agentCancel = null
            AgentNotice.hide(app)
            log.state = ChatLog.State.IDLE
            log.add(ChatLog.Who.SYSTEM, "AGENT ▸ TINIGIL MO")
        }
        TucAccessibilityService.instance?.stopAgent()
    }

    val working: Boolean get() = agentCancel != null

    fun speak(text: String) = voice.say(text)

    companion object {
        private val STOP = setOf("stop", "tigil", "itigil", "cancel", "tama na", "hinto")
        private val SETTING_WORDS = Regex("\\b(wi-?fi|bluetooth|data|hotspot|airplane|display|sound|tunog|battery|baterya|storage|location|notification|settings?|dark mode|nfc|brightness|liwanag|volume|vpn|password|security|wallpaper|font)\\b")
    }
}
