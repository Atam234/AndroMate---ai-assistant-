package com.tuc6.app.live

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.tuc
import com.tuc6.app.voice.Names
import com.tuc6.core.hear.Hearing
import com.tuc6.core.live.HearingHints
import com.tuc6.core.live.LiveLadder
import com.tuc6.core.live.LiveMessage
import com.tuc6.core.live.LiveResult
import com.tuc6.core.live.LiveTool
import com.tuc6.core.live.LiveWire
import com.tuc6.core.live.LiveWords
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.vision.FramePacer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A live voice talk with Gemini, over the screen or the camera ([View]). You can start talking at
 * once: what you say while the line opens is kept and sent. The line is opened anew without you
 * noticing when Google closes it (it does so every few minutes), and the talk goes on where it was.
 * When a model does not answer, is used up or gone, the next one takes over ([LiveLadder]).
 * Start and stop on the main thread; [View]'s functions run there too, except [View.does].
 */
class LiveTalk(private val ctx: Context, private val scope: CoroutineScope, private val view: View) {
    enum class State { CONNECTING, LISTENING, ANSWERING, RECONNECTING }
    class Picture(val jpeg: ByteArray, val hash: LongArray?)

    interface View {
        val tools: List<LiveTool>
        /** What Gemini is told; [apps]: the names on this phone. */
        fun system(apps: List<String>): String
        /** The picture as it is now, or null when there is none to show. */
        suspend fun look(): Picture?
        /** Does what Gemini asked for. On a thread of its own: it may take its time. [words]: what the user said last, "" while unknown. */
        fun does(call: LiveMessage.Call, words: () -> String): LiveResult
        fun state(s: State)
        /** What the user says and what the voice says, each turn as a whole so far; [first]: a new turn. */
        fun heard(text: String, first: Boolean)
        fun said(text: String, first: Boolean)
        /** It is over by itself. */
        fun ended(why: String)
    }

    private val settings = ctx.tuc.settings
    private val lock = Any()
    private val speaker = LiveSpeaker()
    private val mic = LiveMic(whispers = settings.hearWhispers, playing = { speaker.sounding }, onSound = ::sound, onVoice = ::voice, onLost = { why -> end(why) })
    private val audio by lazy { ctx.getSystemService(AudioManager::class.java) }
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        ).build()
    }
    private val tools = Executors.newCachedThreadPool { r -> Thread(r, "tuc-live-tool").apply { isDaemon = true } }
    private val cancelled = ConcurrentHashMap.newKeySet<String>()

    private lateinit var ladder: LiveLadder
    private lateinit var hints: HearingHints
    private lateinit var system: String
    private var line: LiveLine? = null
    /** Sound and notes from before the line was ready. */
    private val waiting = ArrayDeque<String>()
    private var handle: String? = null
    /** Google said this line is about to close: change over at the next pause. */
    private var leaving = false
    @Volatile private var over = false
    /** Gemini answered at least once: this model works. */
    private var alive = false
    private var answering = false
    private var spokeAt = 0L
    private var loop: Job? = null
    @Volatile private var wantPicture = true

    private val heard = LiveWords(sentences = false)
    private val said = LiveWords(sentences = false)
    /** The next words of the user, or of the voice, start a new turn. */
    private var newHeard = true
    private var newSaid = true
    /** These words belong to what is being answered now, not to an earlier turn. */
    private var fresh = false
    private var cutIn = false

    /** The model that talks now, for the screen. */
    val model: String get() = synchronized(lock) { if (::ladder.isInitialized) ladder.model else "" }

    fun start() {
        runCatching { audio.requestAudioFocus(focus) }
        view.state(State.CONNECTING)
        speaker.start()
        mic.start()
        Names.warm(ctx)
        Thread({
            // An older TUC did not keep the list of live models: read it now, once.
            if (settings.geminiLiveModels.isEmpty()) runCatching { GeminiSetup.refreshIfStale(settings) }
            synchronized(lock) {
                val names = Names.now()
                system = view.system(names.apps)
                hints = HearingHints(if (settings.voiceLanguage.startsWith("en")) listOf("en-US", "fil-PH") else listOf("fil-PH", "en-US"), names.apps.take(70) + Hearing.SETTINGS + Hearing.WORDS)
                val models = GeminiModels.talkers(settings.geminiLiveModel, settings.geminiLiveModels)
                ladder = LiveLadder(models, levels[models.first()] ?: LiveWire.Level.FULL)
                open()
            }
        }, "tuc-live-open").start()
        loop = scope.launch { pictures() }
    }

    /** The user ends it; [View.ended] is not called. */
    fun stop() {
        over = true
        loop?.cancel()
        mic.stop(); speaker.stop()
        synchronized(lock) { line?.close(); line = null; waiting.clear() }
        tools.shutdownNow()
        runCatching { audio.abandonAudioFocusRequest(focus) }
    }

    /** Tells Gemini something the user did not say: how an order ended. It says so in its own words. */
    fun note(text: String) = send(LiveWire.text("($text)"))

    // ---- the line --------------------------------------------------------------------------------------

    /** With [lock] held. */
    private fun open() {
        if (over) return
        leaving = false
        line = LiveLine(GeminiSetup.server, settings.liveKeyOrBrain, LiveWire.talk(ladder.model, VOICE, system, view.tools, hints, ladder.level, handle), ::got, ::closed)
    }

    private fun send(message: String) {
        synchronized(lock) {
            val l = line
            if (l?.ready == true) l.send(message)
            else { waiting += message; while (waiting.size > MOST_WAITING) waiting.removeFirst() }
        }
    }

    private fun got(from: LiveLine, m: LiveMessage) {
        val tell = mutableListOf<() -> Unit>()
        synchronized(lock) {
            if (from !== line || over) return
            if (m.ready) {
                levels[ladder.model] = ladder.level
                wantPicture = true
                while (waiting.isNotEmpty()) from.send(waiting.removeFirst())
                tell += { view.state(State.LISTENING) }
            }
            if (m.alive) { alive = true; ladder.works() }
            m.handle?.let { handle = it }
            m.leavingInMs?.let { ms ->
                leaving = true
                LiveLine.clock.schedule({ synchronized(lock) { if (from === line && leaving) changeOver() } }, (ms - 3_000).coerceAtLeast(500), TimeUnit.MILLISECONDS)
            }
            if (m.interrupted) {
                speaker.flush(); newSaid = true; cutIn = true
                if (newHeard) fresh = false // what you say now is not known yet, and what you said before no longer counts
            }
            if (m.interim != null || m.heard != null) {
                val first = newHeard
                if (first) { heard.clear(); newHeard = false }
                m.interim?.let { heard.open(it) }
                m.heard?.let { heard.settle(it) }
                fresh = true
                val t = heard.text
                if (t.isEmpty()) newHeard = first else tell += { view.heard(t, first) }
            }
            m.said?.let {
                val first = newSaid
                if (first) { said.clear(); newSaid = false }
                said.settle(it)
                val t = said.text
                if (t.isEmpty()) newSaid = first else tell += { view.said(t, first) }
            }
            if (m.sound.isNotEmpty()) {
                if (!answering) { answering = true; tell += { view.state(State.ANSWERING) } }
                m.sound.forEach(speaker::play)
            }
            cancelled += m.cancelled
            for (c in m.calls) runCatching { tools.execute { answer(from, c) } }
            if (m.interrupted || m.turnOver) {
                if (answering) tell += { view.state(State.LISTENING) }
                answering = false
            }
            if (m.turnOver) {
                newSaid = true
                if (!cutIn) { newHeard = true; fresh = false } // after a cut-in, you are still talking
                cutIn = false
                if (leaving) changeOver()
            }
        }
        if (tell.isNotEmpty()) scope.launch { if (!over) tell.forEach { it() } }
    }

    private fun answer(from: LiveLine, c: LiveMessage.Call) {
        val r = runCatching { view.does(c) { synchronized(lock) { if (fresh) heard.text else "" } } }.getOrElse { LiveResult("It did not work: ${it.message}") }
        if (cancelled.remove(c.id)) return // you spoke over it: Gemini no longer waits for this
        val level = synchronized(lock) { if (from === line) ladder.level else null } ?: return
        from.send(LiveWire.answer(c, r, level))
    }

    /** A new line in place of this one, before Google cuts it. With [lock] held. */
    private fun changeOver() {
        line?.close()
        open()
    }

    private fun closed(from: LiveLine, code: Int, reason: String, wasReady: Boolean) {
        synchronized(lock) {
            if (from !== line || over) return
            var why = LiveLadder.why(code, reason, wasReady)
            answering = false; newHeard = true; newSaid = true; fresh = false; cutIn = false
            if (!wasReady && handle != null && why != LiveLadder.Why.NETWORK && why != LiveLadder.Why.BAD_KEY) { handle = null; open(); return } // the old talk cannot be picked up: a new one
            // It opened, but hung up without ever having answered: some models are broken like that.
            if (wasReady && !alive && code >= 1007 && why == LiveLadder.Why.NETWORK) why = LiveLadder.Why.WENT_SILENT
            if (!ladder.next(why)) { end(friendly(why, reason)); return }
            if (why != LiveLadder.Why.NETWORK && wasReady) handle = null
            scope.launch { if (!over) view.state(State.RECONNECTING) }
            LiveLine.clock.schedule({ synchronized(lock) { if (from === line) open() } }, ladder.waitMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun end(why: String) { if (!over) scope.launch { if (!over) view.ended(why) } }

    private fun friendly(why: LiveLadder.Why, reason: String): String = when {
        why == LiveLadder.Why.BAD_KEY -> "Google did not accept the key. Sign in again: ⚙ Settings ▸ 1."
        ladder.usedUp -> "Live's free limit on this account is used up for now. Try again later; the chat and \"${settings.wakeName}\" still work."
        why == LiveLadder.Why.NETWORK -> "The internet connection was lost."
        else -> "Gemini Live is not available now: ${reason.take(160)}"
    }

    // ---- sound and pictures ----------------------------------------------------------------------------

    private fun sound(pcm: ShortArray) = send(LiveWire.sound(pcm))

    private fun voice(over: Boolean) {
        if (over) speaker.duck()
        wantPicture = true // what you are talking about is what you see now
        synchronized(lock) { if (spokeAt == 0L) spokeAt = now(); if (answering) newHeard = true }
    }

    private suspend fun pictures() {
        val pacer = FramePacer()
        var lastAt = 0L
        var lookedAt = 0L
        while (scope.isActive && !over) {
            delay(150)
            if (!mic.speaking) speaker.unduck()
            speaker.softly(mic.soft && settings.answerSoftly)
            notDeaf()
            if (synchronized(lock) { line?.ready } != true) continue
            val now = now()
            val asked = wantPicture && now - lastAt > 600
            // Taking a picture costs something, also when it turns out to be the same as the last.
            if (now - lookedAt < if (asked) 350 else 1000) continue
            if (!asked && !pacer.due(now, mic.speaking)) continue
            lookedAt = now
            val p = view.look() ?: continue
            if (!pacer.shouldSend(now, mic.speaking, p.hash) && !asked) continue
            wantPicture = false; lastAt = now()
            send(LiveWire.picture(p.jpeg))
        }
    }

    /** You spoke, and this model has never said a thing: the next one, if there is one. */
    private fun notDeaf() = synchronized(lock) {
        if (alive || spokeAt == 0L || line?.ready != true || mic.speaking || now() - spokeAt < DEAF_MS) return@synchronized
        spokeAt = 0L
        if (ladder.next(LiveLadder.Why.WENT_SILENT)) { handle = null; line?.close(); view.state(State.RECONNECTING); open() }
    }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val VOICE = "Leda"
        /** About six seconds of sound. */
        const val MOST_WAITING = 150
        const val DEAF_MS = 9_000L
        /** What each model accepted, so the next talk starts right there. */
        val levels = ConcurrentHashMap<String, LiveWire.Level>()
    }
}
