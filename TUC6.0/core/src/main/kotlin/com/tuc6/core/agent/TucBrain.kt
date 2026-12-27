package com.tuc6.core.agent

import com.tuc6.core.hear.Sound
import com.tuc6.core.grounding.GroundingParser
import com.tuc6.core.grounding.Prompts
import com.tuc6.core.hear.Hearing
import com.tuc6.core.lesson.Guide
import com.tuc6.core.lesson.Next
import com.tuc6.core.llm.LlmClient
import com.tuc6.core.llm.Thinking
import com.tuc6.core.llm.VisionRequest
import com.tuc6.core.llm.Wire
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.MarkTarget
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.RawMark
import com.tuc6.core.model.UiElement
import com.tuc6.core.safety.Guard
import com.tuc6.core.snap.FastPointer
import com.tuc6.core.snap.Mentions
import com.tuc6.core.snap.PhraseFinder
import com.tuc6.core.snap.Snapper
import com.tuc6.core.tour.Inventory
import com.tuc6.core.tour.TourItem
import com.tuc6.core.web.Aim
import com.tuc6.core.web.Card
import com.tuc6.core.talk.NoteTaker
import com.tuc6.core.talk.Past
import com.tuc6.core.talk.Turn
import com.tuc6.core.web.Draw
import com.tuc6.core.web.Found
import com.tuc6.core.web.LookUp
import com.tuc6.core.web.Pic
import com.tuc6.core.web.Writer

/** What TUC says and where it points. */
data class Answer(val speech: String, val marks: List<PlacedMark>, val raw: String = "", val quick: Boolean = false)

/**
 * The pipeline that makes an LLM point:
 *
 * 1. Quick point (Nus System One): a plain "where is X" that names an accessibility node gets an
 *    arrow at once, before any network call ([quickPoint]).
 * 2. Brain (any LLM): sees the picture plus the numbered element list and answers with mark tags.
 * 3. Parser: reads tags, UGround points, Lens/Qwen boxes or Gemini JSON into raw marks.
 * 4. Grounder (optional, UGround-style, SeeAct-V's planner + grounder split): every mark the
 *    snapper cannot place, and every [FIND:...], goes to a grounding model as one description.
 * 5. Snapper: each mark lands on a real node/word/object, or is drawn as "about here", or dropped.
 */
class TucBrain(
    private val brain: LlmClient,
    private val grounder: LlmClient? = null,
    private val snapper: Snapper = Snapper(),
    private val language: String = "the language of the question",
    /** Answers the chat's questions in words; a quicker model than the one that points, if there is one. */
    private val talker: LlmClient = brain,
    /** Listens to what was said; must be a model that takes sound (Gemini). */
    private val ears: LlmClient = talker,
    /** What is remembered about this person ([com.tuc6.core.memory.Memory.told]); null: he is not to remember anything. */
    private val memory: String? = null,
) {
    /** What is known of them, after what the AI is told anyway. */
    private val known = if (memory.isNullOrBlank()) "" else "\n\n" + memory

    private val maxMarks = 4
    /** Someone is waiting: a model that says nothing for this long gets company. */
    private val HURRY_MS = 2_500L

    /**
     * The arrow that needs no AI: a control the question names (FastPointer), else the asked words
     * wherever the screen shows them, letter slips allowed (PhraseFinder, after Nus find.js).
     * Several equally good places are all ringed, so the user picks the one they mean.
     */
    fun quickPoint(question: String, frame: Frame): Answer? {
        FastPointer.pick(question, frame)?.let { e ->
            val label = e.text
            return Answer("", listOf(PlacedMark(MarkShape.ARROW, e.bounds, label, Certainty.CONFIRMED, elementId = e.id)), quick = true)
        }
        val subject = FastPointer.subject(question) ?: return null
        val hits = PhraseFinder.find(subject, frame).filter { it.complete }
        if (hits.isEmpty()) return byEar(subject, frame)
        val shape = if (hits.size == 1) MarkShape.ARROW else MarkShape.CIRCLE
        return Answer("", hits.map { PlacedMark(shape, it.rect, it.text.take(40), Certainty.CONFIRMED, elementId = it.element?.id) }, quick = true)
    }

    /** The name was heard, not read: "pesbuk" still finds the label that sounds like it, if only one does. */
    private fun byEar(subject: String, frame: Frame): Answer? {
        val labels = frame.elements.filter {
            (it.kind == UiElement.Kind.NODE || it.kind == UiElement.Kind.OCR_LINE) && !it.password && it.text.length in 3..30 &&
                !Guard.sensitive(it.text) && !Guard.irreversible(it.text)
        }
        val name = Hearing.closest(subject, labels.map { it.text }) ?: return null
        val e = labels.first { it.text == name }
        return Answer("", listOf(PlacedMark(MarkShape.ARROW, e.bounds, e.text, Certainty.CONFIRMED, elementId = e.id)), quick = true)
    }

    /** What the person said in [wav], in their own words; "" when nobody spoke, or it only answered. [doing]: what TUC does meanwhile. */
    fun hear(wav: ByteArray, how: Sound.How = Sound.How.VOICE, doing: String = ""): String =
        said((if (how == Sound.How.WHISPER) brain else ears).ask(VisionRequest("", Prompts.hear(how, doing), null, 0, 0, Thinking.MINIMAL, wav))).replace(Regex("\\s+"), " ")
            .takeUnless { Hearing.isReply(it) || '{' in it }.orEmpty()

    /**
     * One thought ([Mind]): what [said] is answered with, or what has to be done; null when the reply
     * makes no sense. [onText] gets the words so far while an answer is being written.
     */
    fun reply(said: String, now: Now, apps: List<String>, about: String = "", how: Sound.How = Sound.How.VOICE, onText: (String) -> Unit = {}): Mind.Reply? {
        val req = VisionRequest(Mind.system(language, apps, about, how == Sound.How.WHISPER, memory), Mind.turn(said, now), null, 0, 0, thinking(said), patienceMs = if (Depth.hard(said)) 0 else HURRY_MS)
        // A hard question goes to the better model, which may think for a moment; it still writes as it goes.
        return Mind.read((if (Depth.hard(said)) brain else talker).stream(req) { soFar -> Mind.words(soFar)?.let(onText) }, said)
    }

    /**
     * The same from the sound itself, which says more than words written down in haste: what was heard,
     * and the reply to it. It is not told which apps there are: it would hear one of them in every
     * unclear word. What it answers is never taken for what was said ([Hearing.isReply]); then the
     * words are asked for once more, and nothing else. [onHeard] gets the words as soon as they are
     * written, long before the reply is; [onText] the reply's words so far.
     */
    fun replyTo(wav: ByteArray, guess: String, now: Now, about: String = "", how: Sound.How = Sound.How.VOICE, onHeard: (String) -> Unit = {}, onText: (String) -> Unit = {}): Pair<String, Mind.Reply?> {
        val req = VisionRequest(Mind.system(language, emptyList(), about, how == Sound.How.WHISPER, memory) + Mind.byEar(guess), Mind.turn("(in the recording)", now), null, 0, 0, Thinking.MINIMAL, wav, HURRY_MS)
        fun lineIn(t: String) = t.lineSequence().firstOrNull { it.trim().startsWith("HEARD:", ignoreCase = true) }
        fun words(line: String) = said(line.substringAfter(':')).replace(Regex("\\s+"), " ")
        var told = false
        // A whisper is hard to hear: the better model listens.
        val all = (if (how == Sound.How.WHISPER) brain else ears).stream(req) { soFar ->
            val line = lineIn(soFar) ?: return@stream
            val rest = soFar.substringAfter(line)
            if ('\n' !in rest) return@stream // the line may still go on
            val heard = words(line)
            if (heard.isBlank() || Hearing.isReply(heard)) return@stream
            if (!told) { told = true; onHeard(heard) }
            Mind.words(rest)?.let(onText)
        }.trim()
        val line = lineIn(all)
        // Without that line it only replied, to what [guess] says if there is one.
        if (line == null && guess.isNotBlank()) return guess to Mind.read(all, guess)
        // Or it only wrote the words. An order is one; anything else may be its answer.
        val heard = line?.let(::words) ?: said(all).takeIf { '\n' !in it && '?' !in it && !Hearing.isReply(it) && QuickCommand.parse(it) != null }
        if (heard == null || Hearing.isReply(heard)) return hear(wav, how, now.doing) to null
        return heard to if (heard.isBlank()) null else line?.let { Mind.read(all.substringAfter(it), heard) }
    }

    /** The same question in other words, so that a search finds websites the first words do not: most of the web is not in Tagalog. */
    fun wordings(query: String): List<String> {
        val ask = "Someone in the Philippines wants to look this up on the web: \"${query.take(200)}\"\nReply with only JSON: {\"queries\":[\"...\",\"...\",\"...\"]}, three different search engine queries for exactly this, two in English and one in Tagalog, at most 8 words each, keeping every name in it."
        val o = AgentParser.firstObject(talker.ask(VisionRequest("", ask, null, 0, 0, Thinking.MINIMAL, patienceMs = HURRY_MS))) ?: return emptyList()
        return (o["queries"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim() }.filter { it.isNotEmpty() }.take(3)
    }

    /**
     * What to type into a search engine to learn how [goal] is done, and on which website it is, if
     * that is certain. Words said in Tagalog find little; the instructions are mostly in English.
     */
    fun searchFor(goal: String, past: Past = Past.NONE): LookUp {
        val ask = past.told("Jarvis") + "Someone wants to learn this: \"${goal.take(300)}\"\n" +
            "Reply with only JSON: {\"goal\":\"what they want to get done, complete, in their own language\",\"query\":\"what to type into a search engine to find good step-by-step instructions, in English, with the name of the website or app if there is one, at most 9 words\",\"screen\":true when it is done on a website, in an app or on the phone, false when it is done by hand or elsewhere,\"site\":\"the address of the website it is done on, only when certain, else empty\",\"pages\":[\"full address of a page on that website's own help or sign-up pages that explains it; at most 3, only ones you know, else none\"]}"
        val o = AgentParser.firstObject(talker.ask(VisionRequest("", ask, null, 0, 0, Thinking.MINIMAL, patienceMs = HURRY_MS))) ?: return LookUp(goal, how = goal, real = Teach.real(goal))
        fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
        return LookUp(str("query").take(120).ifBlank { goal }, how = str("goal").take(300).ifBlank { goal }, site = str("site").takeIf { com.tuc6.core.web.Address.said(it) != null }.orEmpty(),
            real = (o["screen"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()?.not() ?: Teach.real(goal),
            pages = (o["pages"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content })
    }

    /** The answer out of all that was [found], with pictures from the [sheet] ([pics], as numbered on it) where they belong. */
    fun write(asked: String, l: LookUp, found: Found, pics: List<Pic>, sheet: Sheet?, apps: List<String> = emptyList(), past: Past = Past.NONE, onText: (String) -> Unit = {}): String {
        val lesson = l.how.isNotBlank() || l.explain
        val req = VisionRequest(Writer.system(l, language, pics.size, apps) + known, Writer.user(asked, l, found, pics, past = past), sheet?.jpeg, sheet?.width ?: 0, sheet?.height ?: 0, if (lesson) Thinking.LOW else Thinking.MINIMAL, maxTokens = 12_000)
        // Steps have to be right: the better model writes them.
        return (if (lesson) brain else talker).stream(req) { onText(it.trim()) }.trim()
    }

    /** Which pictures on [sheet] really show what they are to explain, and where the things to point at are; [cells]: where each picture lies on it. */
    fun aim(sheet: Sheet, asks: List<Aim.Ask>, cells: Map<Int, com.tuc6.core.model.Rect>): Map<Int, Aim.Seen> {
        val space = Wire.coordSpace(brain.config, sheet.width, sheet.height)
        val reply = brain.ask(VisionRequest("", Aim.prompt(asks, space), sheet.jpeg, sheet.width, sheet.height, Thinking.MINIMAL))
        return Aim.read(reply, asks, space, sheet.width, sheet.height, cells)
    }

    /** Draws what no picture was found for; [onCard] gets each drawing, with its marks, as soon as it is finished. */
    fun draw(goal: String, asks: List<Draw.Ask>, onCard: (Int, Card) -> Unit): Map<Int, Card> {
        val told = HashSet<Int>()
        fun tell(all: Map<Int, Card>) { for ((n, c) in all) if (asks.any { it.n == n } && told.add(n)) onCard(n, c) }
        val req = VisionRequest(Draw.system(language), Draw.user(goal, asks), null, 0, 0, Thinking.LOW, patienceMs = 20_000, maxTokens = 24_000)
        return Draw.read(brain.stream(req) { tell(Draw.read(it, coming = true)) }).also(::tell)
    }

    /** Many small pictures on one, each with its number. */
    class Sheet(val jpeg: ByteArray, val width: Int, val height: Int)

    /** Leading someone ([Guide]): the one next thing on this screen, and where it is. */
    fun next(g: Guide, frame: Frame, address: String = "", remark: String = ""): Pair<Next, List<PlacedMark>> {
        val space = Wire.coordSpace(brain.config, frame.width, frame.height)
        val n = g.take(brain.ask(VisionRequest(g.system(language, space), g.user(frame, space, address, remark), frame.jpeg, frame.width, frame.height, Thinking.LOW)), space)
        return n to n.marks.mapNotNull { place(it, frame) }
    }

    /** All the text in the picture, for reading aloud; "" when there is none. */
    fun copyText(frame: Frame): String =
        said(brain.ask(VisionRequest("", Prompts.TRANSCRIBE, frame.jpeg, frame.width, frame.height, Thinking.MINIMAL)))

    private fun said(reply: String) = reply.trim().trim('"', '\u201c', '\u201d').trim().let { if (it.trimEnd('.').equals("(nothing)", ignoreCase = true)) "" else it }

    /**
     * The quick arrow answers [question] by itself: a plain "show me X", and X was found by name.
     * Then the AI is not asked at all, which saves the wait and the free quota.
     */
    fun enough(question: String, quick: List<PlacedMark>?): Boolean =
        !quick.isNullOrEmpty() && quick.all { it.certainty == Certainty.CONFIRMED } &&
            FastPointer.subject(question) != null && !Mentions.wantsMany(question)

    /**
     * "Isa-isahin": everything in view, one entry each, merged with the phone's own detections.
     * Throws when the AI fails; the caller then tours the detections alone ([Inventory.fromDetections]).
     */
    fun inventory(frame: Frame, language: String = "English", max: Int = 12): List<TourItem> {
        val space = Wire.coordSpace(brain.config, frame.width, frame.height)
        val reply = brain.ask(VisionRequest("", Prompts.inventory(frame, space, language, max), frame.jpeg, frame.width, frame.height, Thinking.MINIMAL))
        return Inventory.merge(Inventory.parse(reply, space, frame), frame, max)
    }

    /** [past]: the conversation so far, so follow-ups like "and then?" work. */
    fun ask(question: String, frame: Frame, past: Past = Past.NONE): Answer {
        val space = Wire.coordSpace(brain.config, frame.width, frame.height)
        val many = Mentions.wantsMany(question)
        val reply = brain.ask(
            VisionRequest(Prompts.system(frame.source, space, language, many) + known, Prompts.user(question, frame, space, past), frame.jpeg, frame.width, frame.height, thinking(question)),
        )
        val limit = if (many) Mentions.MAX_MANY else maxMarks
        val marks = dedupe(GroundingParser.parse(reply, space).take(limit).mapNotNull { place(it, frame) })
        val speech = GroundingParser.speakable(reply)
        // The answer names things it did not mark (small models list five and tag two): mark them too.
        val named = if (many || Mentions.wantsMany(speech) || marks.isNotEmpty()) Mentions.mentioned(speech, frame, marks, limit - marks.size) else emptyList()
        if (named.isEmpty()) return Answer(speech, marks, reply)
        // Numbered in the order the answer names them, so "1, 2, 3" on the screen follows the sentence.
        val said = " ${com.tuc6.core.snap.TextMatch.normalize(speech)} "
        val ordered = (marks + named).withIndex()
            .sortedWith(compareBy({ said.indexOf(" ${com.tuc6.core.snap.TextMatch.normalize(it.value.label)} ").let { at -> if (at < 0) Int.MAX_VALUE else at } }, { it.index }))
            .map { it.value }
        return Answer(speech, ordered, reply)
    }

    /**
     * A question about the camera's picture. The answer is used as it is being written: [onMarks]
     * gets the marks as soon as the model has placed them, [onText] the words so far (both on a
     * background thread). [words]: what the phone itself read in the picture, asked for only when
     * the model names a thing by the words on it.
     */
    fun look(
        question: String, frame: Frame, past: Past = Past.NONE, words: () -> List<UiElement> = { emptyList() },
        onMarks: (List<PlacedMark>) -> Unit = {}, onText: (String) -> Unit = {},
    ): Answer {
        val space = Wire.coordSpace(brain.config, frame.width, frame.height)
        val many = Mentions.wantsMany(question)
        val limit = if (many) Mentions.MAX_MANY else maxMarks
        val read by lazy { Frame(frame.source, frame.width, frame.height, null, words()) }
        fun marks(reply: String) = dedupe(GroundingParser.parse(reply, space).take(limit).mapNotNull { m -> snapper.place(m, if (m.target is MarkTarget.Place) frame else read) })
        var shown = 0
        val req = VisionRequest(Prompts.camera(space, language, many) + known, Prompts.user(question, frame, space, past), frame.jpeg, frame.width, frame.height, thinking(question))
        val reply = brain.stream(req) { soFar ->
            val whole = soFar.replace(OPEN_TAG, "")
            if (whole.count { it == ']' } > shown) { shown = whole.count { it == ']' }; marks(whole).takeIf { it.isNotEmpty() }?.let(onMarks) }
            GroundingParser.speakable(whole).replace(Prompts.NOT_HERE, "").trim().takeIf { it.isNotEmpty() }?.let(onText)
        }
        return Answer(GroundingParser.speakable(reply).replace(Prompts.NOT_HERE, "").trim(), marks(reply), reply)
    }

    /** The AI looked and said it is not there. */
    fun notThere(a: Answer) = a.marks.isEmpty() && Prompts.NOT_HERE in a.raw

    /**
     * The AI's answer, unless the quick arrow is surer: when the AI marked nothing, or only guessed
     * places ("about here") while the quick pointer landed on the very control or words asked for,
     * the quick marks stay. [quick] must already be in the same pixels as [a].
     */
    fun preferSure(a: Answer, quick: List<PlacedMark>?): Answer {
        if (quick.isNullOrEmpty()) return a
        val sureQuick = quick.all { it.certainty == Certainty.CONFIRMED }
        val aiGuessed = a.marks.isEmpty() || a.marks.all { it.certainty == Certainty.APPROXIMATE }
        if (!sureQuick || !aiGuessed) return a
        return a.copy(marks = quick, speech = a.speech.ifBlank { "Here is ${quick.first().label}." })
    }

    /**
     * The chat inside the app: an answer in words, no screen and no marks, like any LLM chat.
     * [about] tells the model what this phone and TUC can do, so it can say how to ask for it.
     * [onText] gets the answer so far while it is being written, on a background thread.
     */
    fun chat(question: String, past: Past = Past.NONE, about: String = "", onText: (String) -> Unit = {}): String {
        fun clean(t: String) = GroundingParser.speakable(t).ifBlank { t.trim() }
        val req = VisionRequest(Prompts.chat(language, about) + known, Prompts.chatTurns(question, past), null, 0, 0, thinking(question))
        // A hard question goes to the better model, which may think for a moment; it still writes as it goes.
        return clean((if (Depth.hard(question)) brain else talker).stream(req) { onText(clean(it)) })
    }

    /**
     * The older part of a conversation, folded into its notes: [notes] so far and the [turns] that leave
     * the window now. Done by the quick model while nobody waits; null when what came back is no use.
     */
    fun notes(notes: String, turns: List<Turn>): NoteTaker.Taken? =
        NoteTaker.read(talker.ask(VisionRequest("", NoteTaker.ask(notes, turns), null, 0, 0, Thinking.MINIMAL, maxTokens = 2_500)), notes, turns)

    private fun thinking(question: String) = if (Depth.hard(question)) Thinking.LOW else Thinking.MINIMAL

    /** Checks the key and model with a text-only call; returns the model's short reply. */
    fun ping(): String = brain.ask(VisionRequest("", "Reply with exactly: OK", null, 0, 0, Thinking.MINIMAL)).trim()

    /** One description to a point, straight from the grounder (or the brain when no grounder is set). */
    fun ground(description: String, frame: Frame, shape: MarkShape = MarkShape.ARROW): PlacedMark? {
        val client = grounder ?: brain
        val space = Wire.coordSpace(client.config, frame.width, frame.height)
        val prompt = Prompts.ground(description, space, camera = frame.source == FrameSource.CAMERA)
        val reply = runCatching { client.ask(VisionRequest("", prompt, frame.jpeg, frame.width, frame.height, Thinking.MINIMAL)) }.getOrNull() ?: return null
        val rect = GroundingParser.parsePoint(reply, space) ?: return null
        return snapper.place(RawMark(shape, MarkTarget.Place(rect, description), description), frame)
    }

    private fun place(m: RawMark, frame: Frame): PlacedMark? {
        snapper.place(m, frame)?.let { return it }
        val description = when (val t = m.target) {
            is MarkTarget.Describe -> t.description
            is MarkTarget.Words -> t.text
            else -> return null
        }
        if (m.shape == MarkShape.UNDERLINE || m.shape == MarkShape.LINK) return null
        return ground(description, frame, m.shape)?.copy(label = m.label.ifBlank { description })
    }

    /** Two marks on the same thing are one mark. */
    private fun dedupe(marks: List<PlacedMark>): List<PlacedMark> {
        val out = mutableListOf<PlacedMark>()
        for (m in marks) if (out.none { it.rect.iou(m.rect) > 0.7f }) out += m
        return out
    }

    companion object {
        /** A tag that is still being written. */
        private val OPEN_TAG = Regex("""\[[^\]]*$""")
        private val CLOSER = setOf(
            "look closer", "look again", "not it", "not that", "that is not it", "wrong one", "that is wrong",
            "hindi yan", "hindi iyan", "hindi yun", "mali", "mali yan", "tingnan mo ulit", "tingnan mong mabuti",
        )

        /** The quick arrow was not what the user meant: the AI should look for itself. */
        fun wantsCloserLook(text: String): Boolean = text.lowercase().trim().trimEnd('.', '!').replace("that's", "that is") in CLOSER
    }
}
