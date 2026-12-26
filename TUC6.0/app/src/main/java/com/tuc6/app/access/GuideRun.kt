package com.tuc6.app.access

import android.view.accessibility.AccessibilityEvent
import com.tuc6.app.agent.Apps
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.tuc
import com.tuc6.core.agent.Teach
import com.tuc6.core.lesson.Guide
import com.tuc6.core.lesson.Next
import com.tuc6.core.llm.LlmErrors
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.Snapper
import com.tuc6.core.model.Frame
import com.tuc6.core.model.FrameSource
import com.tuc6.core.web.Address
import com.tuc6.core.web.Plan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Leads someone through a website or an app, on the real thing ([Guide]): looks at the screen,
 * points at the one next thing and tells what to do with it, waits until they have done it, and
 * looks again. TUC touches nothing here; the person does it all.
 */
internal class GuideRun(private val svc: TucAccessibilityService, private val scope: CoroutineScope, plan: Plan, private val spoken: Boolean) {
    private val guide = Guide(plan)
    val goal: String get() = guide.plan.goal
    private val chat get() = svc.tuc.chat
    private val snapper = Snapper()
    private var job: Job? = null
    private var now: Next? = null
    private var shown: List<PlacedMark> = emptyList()
    private var shownK = 1f
    var paused = false
        private set
    /** Something was said or pressed that asks for a new look: "" or their words. */
    private var cue: String? = null

    // What has happened since the last look; written from the accessibility events.
    @Volatile private var tapped = false
    @Volatile private var typed = false
    @Volatile private var scrolled = false
    @Volatile private var lastAt = 0L
    /** The same, for what their own hand did. */
    @Volatile private var touchedAt = 0L
    private var aliveAt = 0L

    private fun clock() = android.os.SystemClock.uptimeMillis()

    /** [open]: go to the website or app first, unless it is in front already. */
    fun start(open: Boolean) { job = scope.launch { run(open) } }

    /** What the web says about it has arrived while they were on their way. */
    fun learned(p: Plan) { guide.plan = p.copy(goal = guide.plan.goal.ifBlank { p.goal }) }

    fun stop() { job?.cancel(); job = null }

    /** Told as it is shown; the marks and the strip go with whoever ended it. */
    private suspend fun run(open: Boolean) {
        tell("⟳ Looking at the screen…", low = false)
        if (open) go()
        var remark = ""
        var blind = 0
        while (true) {
            val look = see()
            if (look == null) {
                if (++blind > 3) { over("⚠ I cannot see this screen, so I cannot lead you here."); return }
                delay(1_500); continue
            }
            blind = 0
            chat.state = ChatLog.State.THINKING
            svc.marks.scan(look.cap.frame.elements.filter { it.kind != UiElement.Kind.OCR_WORD }.map { it.bounds }, svc.mapping(look.cap.k))
            val said = remark
            val r = scope.async(Dispatchers.IO) { runCatching { svc.tuc.brain().next(guide, look.cap.frame, look.address, said) } }.await()
            svc.marks.stopScan()
            chat.state = ChatLog.State.ACTING
            val (n, marks) = r.getOrElse { over("⚠ " + LlmErrors.friendly(it, svc.tuc.settings.brain.model)); return }
            if (n.done) { done(n); return }
            if (guide.spent) { over("I have looked many times and it is not done yet. Say what you see, or ask me again."); return }
            now = n
            show(n, marks, look)
            remark = wait(n, look) ?: run { over("I am still here when you want to go on. Say \"guide me\"."); return }
        }
    }

    // ---- getting there -------------------------------------------------------------------------------

    private suspend fun go() {
        val p = guide.plan
        val (tree, front) = svc.treeWithApp() ?: (emptyList<UiElement>() to "")
        val app = p.app.takeIf { it.isNotBlank() }?.let { Apps.find(svc, it) }
        val i = when {
            app != null -> if (app.pkg == front) null else svc.packageManager.getLaunchIntentForPackage(app.pkg)
            p.url.isBlank() -> null
            Address.shown(tree, svc.resources.displayMetrics.heightPixels).let { it.isNotBlank() && Address.site(Address.host("https://$it")) == Address.site(Address.host(p.url)) } -> null
            else -> android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(p.url))
        } ?: return
        if (runCatching { svc.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) return
        delay(1_800) // a browser takes a moment to show anything at all
    }

    // ---- looking ---------------------------------------------------------------------------------------

    private class Look(val cap: TucAccessibilityService.Captured, val names: Set<String>, val address: String, val app: String, val at: Long)

    /** The screen once it holds still, or null when it cannot be seen. */
    private suspend fun see(): Look? {
        while (chat.isOpen) delay(300) // they are in the chat: wait
        var before: Set<String>? = null
        var tree: Pair<List<UiElement>, String>? = null
        val until = clock() + 4_000
        while (clock() < until) { // pages build up piece by piece
            tree = svc.treeWithApp()
            val names = Guide.names(tree?.first.orEmpty())
            if (before != null && Guide.alike(before, names) > 0.95f) break
            before = names
            delay(350)
        }
        tapped = false; typed = false; scrolled = false
        val at = clock()
        val shown = svc.agentBar.isShown
        if (shown) svc.agentBar.hideForAWhile(true)
        val cap = try { runCatching { svc.capture(hide = true, live = false, tree) }.getOrNull() ?: svc.blind() } finally { if (shown) svc.agentBar.hideForAWhile(false) } ?: return null
        val nodes = tree?.first.orEmpty()
        return Look(cap, Guide.names(nodes), Address.shown(nodes, svc.resources.displayMetrics.heightPixels), tree?.second.orEmpty(), at)
    }

    /**
     * Until it is time to look again. Returns what they said meanwhile, "" for nothing, or null when
     * nothing at all has happened for a long time.
     */
    private suspend fun wait(first: Next, look: Look): String? {
        var n = first
        val from = clock()
        aliveAt = from
        var checked = 0L
        var cleared = false
        while (true) {
            delay(TICK_MS)
            cue?.let { cue = null; return it }
            val t = clock()
            if (chat.isOpen || paused) { aliveAt = t; continue }
            aliveAt = maxOf(aliveAt, touchedAt)
            if (t - aliveAt > IDLE_MS) return null
            svc.agentBar.dodge(svc.keyboardUp())
            // A page that is loading is looked at again by itself.
            if (n.wait && t - from > WAIT_MS) return ""
            // What they did while the AI was still thinking counts too: it is about a screen that is gone.
            if (lastAt <= look.at) continue
            // They have begun to fill it in: the arrow must not lie over the fields that come next.
            if (typed && !cleared) { cleared = true; svc.marks.clear() }
            // On a page that never holds still (a film, an advert that turns) their own hand is what counts.
            val quiet = if (touchedAt > look.at && t - touchedAt > 3_000) t - touchedAt else t - lastAt
            if (quiet < 600 || t - checked < 500 || checked > lastAt + 4_500 && checked > touchedAt + 4_500) continue
            checked = t
            val (tree, app) = svc.treeWithApp() ?: continue
            // The words they were to look for are on the screen now, or the button that comes after the fields: the arrow goes there at once.
            if (n.further.isNotBlank()) place(n.further, tree)?.let { m -> n = n.copy(further = ""); point(m); guide.happened("they scrolled to it"); tapped = false; scrolled = false; return@let }
            else if (typed && !tapped && quiet >= 1_500) n.then.firstNotNullOfOrNull { place(it, tree) }?.let { m -> n = n.copy(then = emptyList()); point(m); guide.happened("they filled it in"); typed = false; return@let }
            val address = Address.shown(tree, svc.resources.displayMetrics.heightPixels)
            val elsewhere = app.isNotBlank() && look.app.isNotBlank() && app != look.app && app !in PASSING || address.isNotBlank() && look.address.isNotBlank() && address != look.address
            if (Guide.Since(Guide.alike(look.names, Guide.names(tree)), quiet, tapped, typed, scrolled, elsewhere, t - look.at).due) {
                guide.happened(if (elsewhere) "another page came" else if (tapped) "they tapped it" else if (typed) "they typed" else "the screen changed")
                return ""
            }
        }
    }

    private fun place(words: String, tree: List<UiElement>): PlacedMark? {
        val m = svc.resources.displayMetrics
        val e = snapper.byWords(words, MarkShape.ARROW, Frame(FrameSource.SCREEN, m.widthPixels, m.heightPixels, null, tree)) ?: return null
        return PlacedMark(MarkShape.ARROW, e.bounds, e.text.take(40), Certainty.CONFIRMED, elementId = e.id)
    }

    // ---- showing ---------------------------------------------------------------------------------------

    private fun show(n: Next, marks: List<PlacedMark>, look: Look) {
        shown = marks; shownK = look.cap.k
        chat.add(ChatLog.Who.SYSTEM, "${guide.steps.size} ▸ ${n.say.replace("**", "")}")
        tell(n.say, low(marks.firstOrNull()?.rect, look.cap.frame.height.toFloat()))
        if (marks.isEmpty()) svc.marks.clear() else svc.showMarks(marks, look.cap.k)
        speak(n.say)
    }

    /** Found by its words, without the AI. In screen pixels. */
    private fun point(m: PlacedMark) {
        shown = listOf(m); shownK = 1f
        val say = "Now this: **${m.label}**."
        tell(say, low(m.rect, svc.resources.displayMetrics.heightPixels.toFloat()))
        svc.showMarks(shown, 1f)
        speak(say)
    }

    /** The strip goes where the target is not. */
    private fun low(target: Rect?, height: Float) = target != null && target.center.y < height * 0.45f

    private fun tell(text: String, low: Boolean) {
        val head = "${svc.tuc.settings.wakeName.uppercase()} ▸ GUIDE" + (if (guide.steps.isEmpty()) "" else " ▸ ${guide.steps.size}") + if (paused) " ▸ PAUSED" else ""
        svc.agentBar.guiding(head, text.replace("**", ""), paused, low)
    }

    private fun speak(text: String) { if (svc.aloud(spoken)) svc.say(text.replace("**", "")) }

    // ---- what they do, say and press ---------------------------------------------------------------------

    fun on(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> tapped = true
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> typed = true // that something is typed, not what
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> scrolled = true
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> Unit
            else -> return
        }
        lastAt = clock()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED || event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED || event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) touchedAt = lastAt
    }

    /** True when [said] was for the guide: "tapos na", "hindi ko makita", or a question on the way. */
    fun took(said: String, question: Boolean): Boolean {
        val w = Teach.word(said)
        if (w == null && !question) return false
        chat.add(ChatLog.Who.USER, said)
        if (w == null) { paused = false; cue = said } else word(w, said)
        return true
    }

    fun word(w: Teach.Word, said: String = "") {
        when (w) {
            Teach.Word.NEXT -> { guide.happened("they say it is done"); paused = false; cue = "" }
            Teach.Word.LOOK -> { paused = false; cue = said.ifBlank { "I do not see it" } }
            Teach.Word.AGAIN -> { paused = false; again() }
            Teach.Word.PAUSE -> { paused = true; svc.marks.clear(); svc.hush(); again() }
            Teach.Word.GO_ON -> if (paused) { paused = false; cue = "" } else again()
            Teach.Word.TAKE_OVER -> svc.takeOver(guide)
        }
    }

    private fun again() {
        val n = now ?: return
        tell(n.say, low(shown.firstOrNull()?.rect, svc.resources.displayMetrics.heightPixels * shownK))
        if (paused) return
        if (shown.isNotEmpty()) svc.showMarks(shown, shownK)
        speak(n.say)
    }

    // ---- the end -------------------------------------------------------------------------------------------

    private fun done(n: Next) {
        svc.marks.clear()
        val say = n.say.ifBlank { "It is done." }
        chat.add(ChatLog.Who.TUC, "✓ $say")
        svc.guideOver(this, "GUIDE ▸ DONE", say, spoken)
    }

    private fun over(why: String) {
        svc.marks.clear()
        chat.add(ChatLog.Who.TUC, why)
        svc.guideOver(this, "GUIDE ▸ ENDED", why, spoken)
    }

    private companion object {
        const val TICK_MS = 250L
        const val WAIT_MS = 6_000L
        const val IDLE_MS = 5 * 60_000L
        /** They pass over an app without being another place. */
        val PASSING = setOf("com.android.systemui", "android")
    }
}
