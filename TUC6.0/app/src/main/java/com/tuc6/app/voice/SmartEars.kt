package com.tuc6.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.tuc6.app.tuc
import com.tuc6.core.agent.Coming
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.Wake
import com.tuc6.core.hear.Endpointer
import com.tuc6.core.hear.Finish
import com.tuc6.core.hear.Hearing
import com.tuc6.core.hear.KnownOrders
import com.tuc6.core.hear.Lift
import com.tuc6.core.hear.Sound
import com.tuc6.core.hear.Tape
import com.tuc6.core.hear.TwoEars
import com.tuc6.core.hear.Wav
import com.tuc6.core.llm.GeminiModels
import com.tuc6.core.read.ReadIntent
import com.tuc6.core.agent.Teach
import com.tuc6.core.web.LookUp

/**
 * Hearing with Gemini: TUC records the order itself and Gemini writes down what was said, already
 * while you say it ([LiveWriter]). The words so far also tell when you are done ([Finish]): a whole
 * order is carried out at once, "buksan ang…" gets the time it needs. The phone's own ear
 * ([PhoneEar]), when it was fetched, writes the same order down beside it, and so does the quick one
 * ([QuickEar]); a soft or whispered order all of them only half heard is known by its sound
 * ([KnownOrders]). When the live line does
 * not work, or the two do not agree, Gemini hears the recording in one piece; when that fails too,
 * the phone's recognizer hears instead for a while. A quiet voice is lifted first. Used only after
 * the wake name or the microphone button. Without Gemini or internet the phone's own ear hears alone.
 * Main thread only.
 */
class SmartEars(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    /** One order being heard; a later one, or [drop], makes it stale. */
    private class Session(val tape: Tape, val onNothing: (String) -> Unit) { var writer: LiveWriter? = null; var quick: QuickEar.Listener? = null }
    private var session: Session? = null
    /** The order being said now is whispered. */
    val whispered: Boolean get() = session?.tape?.whisper == true
    private val audio by lazy { ctx.getSystemService(AudioManager::class.java) }
    /** Music and videos go quiet while you speak, and go on afterwards. */
    private val quietPlease by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        ).build()
    }

    /**
     * [given]: a recording the wake ear already started. [onReady]: speak now (chime); not called
     * when you are already speaking. [onBroken]: this way of hearing does not work now.
     */
    fun listen(
        given: Tape?, afterMs: Long, onReady: () -> Unit, onPartial: (String) -> Unit, onLevel: (Float) -> Unit,
        onNothing: (String) -> Unit, onBroken: (String) -> Unit, onText: (String) -> Unit,
    ) {
        drop()
        val mine = Session(given ?: Tape(), onNothing).also { session = it }
        val tape = mine.tape
        val gemini = gemini(ctx)
        fun current() = session === mine
        fun broken(why: String) { if (!current()) return; drop(); if (gemini) failed(); onBroken(why) }
        fun ready() { tape.ignore(CHIME_MS); onReady() }
        val names = Names.now()
        val name = ctx.tuc.settings.wakeName
        val doing = ctx.tuc.jarvis.doing()
        // A question like "Live, or Loklok?" is open: then those are the words to expect.
        val options = ctx.tuc.chat.choice?.choices.orEmpty()
        // The recording can begin with the name itself; the name alone is not an order.
        fun order(said: String) = Wake.command(said, name) ?: said
        PhoneEar.warm(ctx)
        QuickEar.warm(ctx)
        val own = if (PhoneEar.usable(ctx)) PhoneEar.Listener(ctx, tape) else null
        val quick = if (QuickEar.usable(ctx)) QuickEar.Listener(ctx, tape).also { mine.quick = it } else null
        fun known(all: List<String>, how: Sound.How) = if (options.isNotEmpty()) null else KnownOrders.nearest(all, names, how)?.takeIf { it.sure }?.text
        if (gemini && LiveWriter.usable(ctx)) mine.writer = LiveWriter(ctx, tape, options) { soFar ->
            tape.patienceMs = Finish.quietMs(soFar, names, name)
            main.post { if (current() && !tape.over) order(soFar).takeIf { it.isNotBlank() }?.let(onPartial) }
        }
        runCatching { audio.requestAudioFocus(quietPlease) }
        if (given != null) main.postDelayed({ if (current() && !tape.over && !tape.speaking) ready() }, BREATH_MS)
        else main.postDelayed({
            if (current()) Microphone.record(ctx, tape, onOpen = { main.post { if (current()) ready() } }, onFail = { why -> main.post { broken(why) } })
        }, afterMs)
        main.post(object : Runnable {
            private var seen = ""
            private var all = listOf<String?>()
            private var since = SystemClock.uptimeMillis()
            override fun run() {
                if (!current() || tape.over) return
                onLevel(tape.level)
                own?.look(); quick?.look()
                val now = listOf(mine.writer?.text, own?.words, quick?.words)
                // An order TUC knows by its sound is whole: no need to wait for more, and you see it was heard.
                if (now != all) { all = now; since = SystemClock.uptimeMillis(); known(now.filterNotNull().map(::order), if (tape.whisper) Sound.How.WHISPER else Sound.How.VOICE)?.let { tape.patienceMs = Finish.quietMs(it, names, name); if (now[0].isNullOrBlank()) onPartial(it) } }
                // Sound goes on, but no more words come of it: that is the room, not you.
                else if (tape.speaking && SystemClock.uptimeMillis() - since > NO_MORE_MS && !(now[0] ?: now[2]).isNullOrBlank()) tape.enough()
                // Without the line, the phone's own words show, and tell when the order is whole.
                if (mine.writer == null) own?.words?.takeIf { it.isNotBlank() && it != seen }?.let { seen = it; tape.patienceMs = Finish.quietMs(it, names, name); onPartial(order(it)) }
                main.postDelayed(this, 80)
            }
        })
        tape.whenOver { pcm ->
            main.post {
                if (!current()) return@post
                release()
                if (pcm == null) { drop(); onNothing(NOTHING); return@post }
                onLevel(0f)
                val how = if (tape.whisper) Sound.How.WHISPER else Sound.How.VOICE
                HowSaid.said(tape.whisper)
                val stopped = System.nanoTime()
                val quiet = tape.quietMs
                val room = tape.roomDb
                fun heard(said: String, by: String, reply: Coming? = null, first: String = "") {
                    if (!current()) return
                    drop(); fails = 0
                    last = "Your last order${if (how == Sound.How.WHISPER) ", a whisper," else ""} was understood ${"%.1f".format(java.util.Locale.US, (quiet + (System.nanoTime() - stopped) / 1_000_000) / 1000f)} s after your last word ($by)."
                    val order = order(said)
                    if (order.isBlank()) { onNothing(NOTHING); return }
                    val text = Hearing.repair(order, names, how)
                    // Heard twice, and it was "loy" once and "Loklok" the next time: that is worth a question.
                    val torn = if (first.isBlank()) emptyList() else Hearing.torn(order(first), text, names, how)
                    if (torn.isNotEmpty()) ctx.tuc.jarvis.doubt(text, torn)
                    else if (reply != null) ctx.tuc.jarvis.foresee(text, reply)
                    onText(text)
                }
                val w = mine.writer
                val by = w?.let { GeminiModels.pretty(it.model) }.orEmpty()
                // What each of the two ears wrote; null while it is busy, "" when it is not there.
                var line: String? = if (w == null) "" else null
                var phone: String? = if (own == null) "" else null
                var fast: String? = if (quick == null) "" else null
                var asked = false
                /**
                 * The whole recording to the model that also acts and answers. It hears with all it knows of
                 * what is going on, and gives its reply to it in the same go: the words come first, and are
                 * acted on while the reply is still being written. [guess]: what the ears made of it, a hint
                 * for it; [otherwise]: what to go by when it fails.
                 */
                fun again(guess: String, otherwise: String) {
                    if (asked) return
                    asked = true
                    onPartial("understanding you…")
                    val jarvis = ctx.tuc.jarvis
                    val now = jarvis.now(); val about = jarvis.about(); val soFar = ctx.tuc.chat.soFar()
                    val reply = Coming()
                    Thread {
                        val r = runCatching {
                            val wav = Wav.of(Lift.all(pcm, room))
                            if (jarvis.wordsOnly) ctx.tuc.brain().hear(wav, how, doing) to null
                            else ctx.tuc.brain().replyTo(wav, guess, now.copy(past = soFar.past(guess, com.tuc6.core.talk.Window.EAR)), about, how, onHeard = { said -> main.post { heard(said, "the sound itself", reply, first = otherwise) } }, onText = reply::more)
                        }
                        reply.end(r.map { it.second })
                        main.post {
                            if (!current()) return@post // acted on already, or nobody waits any more
                            val said = r.getOrNull()?.first.orEmpty()
                            if (said.isBlank() && otherwise.isNotBlank()) heard(otherwise, "words as they came")
                            else if (r.isFailure) broken("Gemini could not listen just now.")
                            else heard(if (said == guess) otherwise else said, "the sound itself", reply.takeIf { r.getOrNull()?.second != null }, first = otherwise)
                        }
                    }.start()
                }
                /**
                 * Holds the two ears against each other ([TwoEars]). What the phone can do by itself with the
                 * words is done at once, and so is what both wrote the same, whispered or not. When the line's
                 * words are not enough the AI gets the sound itself, and the phone's ear may still be quicker.
                 */
                fun weigh() {
                    if (!current()) return
                    val v = TwoEars.judge(
                        line?.let(::order), phone?.let(::order), how,
                        clear = { t -> options.isNotEmpty() && Hearing.pick(t, options, how) != null || clear(Hearing.repair(t, names, how)) },
                        sound = { t -> options.isNotEmpty() && Hearing.pick(t, options, how) != null || !Hearing.doubtful(t, names) && !Hearing.unsure(t, names, how) },
                        quick = fast?.let(::order), known = { known(it, how) },
                    )
                    val words = listOf(line, phone).mapNotNull { it?.let(::order) }.firstOrNull { it.isNotBlank() && !Hearing.isReply(it) }.orEmpty()
                    when (v) {
                        is TwoEars.Verdict.Go -> heard(
                            v.said, if (v.both) "two ears agree" else if (v.by == TwoEars.Ear.LINE) by else if (v.by == TwoEars.Ear.KNOWN) "known by its sound" else OWN,
                            first = (line ?: w?.text)?.takeIf { v.by != TwoEars.Ear.LINE && !Hearing.isReply(it) }.orEmpty(), // the line heard another app: ask
                        )
                        // Not one second is lost waiting for the phone: whoever is first is acted on.
                        TwoEars.Verdict.Wait -> if (gemini && line != null) again(words, words)
                        is TwoEars.Verdict.Listen -> when {
                            // Something faint in the room, and no ear made a word of it.
                            tape.unsure && words.isBlank() && (w != null || own != null || quick != null) -> { drop(); onNothing(NOTHING) }
                            gemini -> again(v.guess, words)
                            words.isNotBlank() -> heard(words, OWN)
                            PhoneEar.usable(ctx) -> { drop(); onNothing(NOTHING) }
                            else -> broken("The phone's own ear could not start.")
                        }
                    }
                }
                if (w != null) {
                    // A whole order that stood there unchanged all through the quiet needs no last word from the line.
                    w.text.takeIf { how == Sound.How.VOICE && w.stillMs >= STILL_MS && Hearing.whole(order(it), names) }?.let { line = it }
                    w.finish { said -> main.post { if (line == null) { line = said.orEmpty(); weigh() } } }
                    // The last words are settled within a moment; when they are not, the words so far are good.
                    main.postDelayed({ if (current() && line == null) { line = w.text; weigh() } }, SETTLE_MS)
                }
                if (own != null) {
                    own.finish { main.post { if (phone == null) { phone = own.words.orEmpty(); weigh() } } }
                    main.postDelayed({ if (current() && phone == null) { phone = ""; weigh() } }, if (gemini) OWN_MS else TOO_LONG_MS - 1_000)
                }
                if (quick != null) {
                    quick.finish { main.post { if (fast == null) { fast = quick.words.orEmpty(); weigh() } } }
                    main.postDelayed({ if (current() && fast == null) { fast = quick.words.orEmpty(); weigh() } }, OWN_MS)
                }
                weigh()
                main.postDelayed({ broken("Gemini took too long to listen.") }, TOO_LONG_MS)
            }
        }
    }

    /** Words the phone acts on without the AI. */
    private fun clear(t: String) = QuickCommand.parse(t) != null || LookUp.of(t) != null || Teach.of(t) != null || Router.looks(t) || ReadIntent.parse(t) != null

    private fun release() { runCatching { audio.abandonAudioFocusRequest(quietPlease) } }

    /** Ends without telling anyone. */
    fun drop() { val s = session ?: return; session = null; s.writer?.close(); s.quick?.close(); s.tape.close(); release() }

    /** Ends as if nothing was said. */
    fun cancel() { val s = session ?: return; drop(); s.onNothing(NOTHING) }

    companion object {
        private const val NOTHING = "I did not hear you."
        /** The chime and its echo in the room. */
        private const val CHIME_MS = 350
        /** After the name: still speaking by now means the order follows in the same breath. */
        private const val BREATH_MS = 260L
        private const val TOO_LONG_MS = 14_000L
        /** Longest wait for the live line's last word. */
        private const val SETTLE_MS = 900L
        /** Sound that brings no new word for so long is not the order going on. */
        private const val NO_MORE_MS = 2_500L
        /** Words that did not change for so long, in the quiet after them, are the last ones. */
        private const val STILL_MS = 350L
        /** Longest wait for the phone's own ear while Gemini can be asked. */
        private const val OWN_MS = 2_000L
        private const val OWN = "the phone's own ear"

        /** How the last order was heard and how long it took, for the settings screen. */
        @Volatile var last = ""; private set
        private const val REST_MS = 2 * 60_000L

        private var fails = 0
        @Volatile private var badUntil = 0L
        private fun failed() { badUntil = SystemClock.elapsedRealtime() + REST_MS * (1L shl minOf(fails++, 5)) }
        /** Forget earlier failures (signed in again, or a test starts). */
        fun forgive() { fails = 0; badUntil = 0L; LiveWriter.forgive() }

        /** TUC can hear an order by itself right now: with Gemini, with the phone's own ear, or both. Safe on any thread. */
        fun usable(ctx: Context): Boolean =
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (gemini(ctx) || PhoneEar.usable(ctx))

        /** Gemini can listen right now. */
        fun gemini(ctx: Context): Boolean {
            val s = ctx.tuc.settings
            return s.smartEars && s.geminiReady && SystemClock.elapsedRealtime() >= badUntil && online(ctx)
        }

        private fun online(ctx: Context): Boolean = runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val net = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != false
        }.getOrDefault(true)
    }
}

/** The phone's microphone, recording one order into a [Tape] on a thread of its own. */
internal object Microphone {
    private const val CHUNK = Endpointer.RATE / 25 // 40 ms

    @SuppressLint("MissingPermission") // checked by SmartEars.usable
    fun record(ctx: Context, tape: Tape, onOpen: () -> Unit, onFail: (String) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { onFail("The microphone is not allowed yet."); return }
        Thread({
            val min = AudioRecord.getMinBufferSize(Endpointer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Endpointer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 8))
            }.getOrNull()
            try {
                if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { onFail("The microphone did not open."); return@Thread }
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { onFail("Another app is using the microphone."); return@Thread }
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val pcm = ShortArray(CHUNK)
                var open = false
                while (!tape.over) {
                    val n = rec.read(pcm, 0, CHUNK)
                    if (n < 0) { onFail("The microphone stopped."); return@Thread }
                    if (n == 0) continue
                    if (!open) { open = true; onOpen() }
                    if (!tape.add(pcm, n)) break
                }
            } catch (e: RuntimeException) {
                onFail("The microphone stopped: ${e.message}")
            } finally {
                runCatching { rec?.stop() }; rec?.release()
            }
        }, "tuc-order").apply { isDaemon = true }.start()
    }
}
