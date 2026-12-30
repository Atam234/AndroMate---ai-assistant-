package com.tuc6.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.tuc6.app.overlay.AgentBar
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.overlay.Glyph
import com.tuc6.app.overlay.HudKit
import org.robolectric.Robolectric
import com.tuc6.app.overlay.MarkView
import com.tuc6.core.model.Certainty
import com.tuc6.core.model.MarkShape
import com.tuc6.core.model.PlacedMark
import com.tuc6.core.model.Rect
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real HUD views (marks, orb, chat) over a stand-in settings screen into PNGs, so the
 * look can be checked without a phone. Output: build/hud-preview/ (or HUD_PREVIEW_DIR).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HudPreviewTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val out = File(System.getenv("HUD_PREVIEW_DIR") ?: "build/hud-preview").apply { mkdirs() }
    private val w = (411 * 3)
    private val h = (891 * 3)

    @Test fun marksOverSettings() {
        val shot = screen()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(
                listOf(
                    PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "Turn on Bluetooth here", Certainty.CONFIRMED),
                    PlacedMark(MarkShape.BOX, Rect(40f, 645f, 1150f, 200f), "Connected devices: pair your earbuds here", Certainty.CONFIRMED),
                    PlacedMark(MarkShape.CIRCLE, Rect(1080f, 205f, 90f, 90f), "Search settings", Certainty.APPROXIMATE),
                ),
            )
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        save(shot, "hud-marks.png")
    }

    /** The chat inside the app: a conversation, and the welcome screen of a new chat. */
    @Test fun chatInTheApp() {
        val log = ctx.tuc.chat
        val signedIn = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
        ctx.tuc.settings.brain = signedIn
        log.clear()
        log.add(ChatLog.Who.USER, "What should I cook for dinner tonight?")
        log.add(ChatLog.Who.TUC, "Try **chicken adobo**: easy, and great with rice.\n- Chicken, soy sauce, vinegar, garlic, pepper\n- Simmer for 30 minutes, then reduce the sauce")
        log.add(ChatLog.Who.USER, "Turn on dark mode")
        log.add(ChatLog.Who.TUC, "⚡ Dark mode: on.")
        log.add(ChatLog.Who.USER, "Close all apps")
        log.add(ChatLog.Who.TUC, "⚡ Closed the background apps.")
        log.add(ChatLog.Who.USER, "Restart the phone")
        log.ask("⚠ Really restart the phone?") {}
        save(activityShot(), "app-chat.png")
        // Research, told in the language it was asked in, with the page for the rest.
        log.clear()
        log.add(ChatLog.Who.USER, "Mag research ka nga sa google ng mga balitang AI")
        log.add(ChatLog.Who.TUC, "Ito ang mga bagong balita tungkol sa AI (halimbawa lang ang mga ito para sa larawan):\n- May bagong batas sa paggamit ng AI sa mga paaralan (Pahayagan A, 3 h ago).\n- Naglabas ng bagong modelo ang isang kumpanya (Pahayagan B, 5 h ago).\n- Mas maraming trabaho sa AI sa Maynila (Pahayagan C, 1 d ago).").link = "https://www.google.com/search?q=AI&tbm=nws"
        log.add(ChatLog.Who.USER, "kumusta?")
        log.add(ChatLog.Who.TUC, "Mabuti naman po! Ano po ang maitutulong ko?")
        log.add(ChatLog.Who.USER, "i-on ang flashlight")
        ctx.tuc.heard("i-on ang flashlight")
        log.add(ChatLog.Who.TUC, "⚡ Flashlight on.")
        ctx.tuc.settings.wakeOn = false
        save(activityShot(), "app-brain.png")
        ctx.tuc.settings.wakeOn = true
        // Not sure which app was said: it asks, and opens nothing by itself.
        log.clear()
        log.add(ChatLog.Who.USER, "buksan ang live")
        log.add(ChatLog.Who.TUC, "⚡ Naka-on na ang Live: magsalita lang po.")
        log.add(ChatLog.Who.USER, "buksan ang laik")
        log.choose("Ang dinig ko po ay \"laik\". Alin po rito?", listOf("Live", "Loklok")) {}
        save(activityShot(), "app-which.png")
        // Listening for an order: the words so far, and the dial breathing with the voice.
        log.clear()
        log.add(ChatLog.Who.USER, "Kumusta")
        log.add(ChatLog.Who.TUC, "I am well, thank you! What can I do for you?")
        ctx.tuc.settings.voiceLanguage = "fil-PH"
        save(activityShot { log.state = ChatLog.State.LISTENING; log.heard = "ituro mo ang Play Store"; log.level = 0.8f }, "app-listening.png")
        log.state = ChatLog.State.IDLE
        save(activityShot { log.state = ChatLog.State.LISTENING; log.heard = "buksan ang YouTube"; log.level = 0.3f; log.whisper = true }, "app-whispering.png")
        log.state = ChatLog.State.IDLE
        log.clear()
        ctx.tuc.settings.brain = signedIn.copy(apiKey = "") // a first run: one button signs in
        save(activityShot(), "app-welcome.png")
    }

    /** The settings screen, top part: the AI, full control and the accessibility card. */
    @Test fun settingsScreen() {
        save(activityShot(MainActivity::class.java), "app-settings.png")
    }

    /** The card where Jarvis's Filipino voice is picked: a phone with two, and one with none. */
    @Test fun voiceCard() {
        for (with in listOf(true, false)) {
            org.robolectric.shadows.ShadowTextToSpeech.reset()
            if (with) for (n in listOf("fil-ph-x-fic-local", "fil-ph-x-fie-local")) org.robolectric.shadows.ShadowTextToSpeech.addVoice(
                android.speech.tts.Voice(n, java.util.Locale("fil", "PH"), 400, 200, false, emptySet()))
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            render(a.window.decorView, Canvas(b), w, h)
            val found = ArrayList<android.view.View>()
            a.window.decorView.findViewsWithText(found, "A Filipino voice reads", android.view.View.FIND_VIEWS_WITH_TEXT)
            val note = found.single()
            val scroll = generateSequence(note.parent) { it.parent }.first { it is android.widget.ScrollView } as android.widget.ScrollView
            val r = android.graphics.Rect(); note.getDrawingRect(r); scroll.offsetDescendantRectToMyCoords(note, r)
            scroll.scrollTo(0, r.top - 250)
            render(a.window.decorView, Canvas(b), w, h)
            save(b, if (with) "app-voices.png" else "app-voices-none.png")
            a.finish()
        }
        org.robolectric.shadows.ShadowTextToSpeech.reset()
    }

    private fun activityShot(type: Class<out android.app.Activity> = ChatActivity::class.java, then: () -> Unit = {}): Bitmap {
        val a = Robolectric.buildActivity(type).setup().get()
        Thread.sleep(300)
        then()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        render(a.window.decorView, Canvas(b), w, h)
        a.finish()
        return b
    }

    @Test fun agentWorkingAndAsking() {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val shot = screen()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(listOf(PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "", Certainty.CONFIRMED)))
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val bar = AgentBar(ctx, wm) {}.apply { step("JARVIS ▸ STEP 3", "Turning on Bluetooth") }
        c.save(); c.translate(0f, 102f); renderWrap(bar.view, c); c.restore()
        save(shot, "hud-agent.png")

        val ask = screen()
        val c2 = Canvas(ask)
        val bar2 = AgentBar(ctx, wm) {}.apply { ask("⚠ CONFIRM", "I am about to: tap \"Send\"\nSends \"On my way home\" to Mom") {} }
        c2.save(); c2.translate(0f, 102f); renderWrap(bar2.view, c2); c2.restore()
        save(ask, "hud-agent-confirm.png")
    }

    /** Live over the screen: the strip with your words, and the arrow while it talks. */
    @Test fun liveOverTheScreen() {
        val shot = screen()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(listOf(PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "Bluetooth", Certainty.CONFIRMED)))
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val bar = AgentBar(ctx, ctx.getSystemService(WindowManager::class.java)) {}.apply { live("LIVE ▸ JARVIS", "The Bluetooth switch is at the bottom right. It is off now.") }
        c.save(); c.translate(0f, 102f); renderWrap(bar.view, c); c.restore()
        save(shot, "hud-live.png")
    }

    /** A long article read aloud: the paragraph is framed, the strip at the bottom has the sentence and its dials. */
    @Test fun readingAloud() {
        val shot = article()
        val c = Canvas(shot)
        render(MarkView(ctx).apply { showReading(Rect(60f, 1010f, 1110f, 330f), MarkView.Mapping.IDENTITY) }, c, w, h)
        val bar = AgentBar(ctx, ctx.getSystemService(WindowManager::class.java)) {}
            .apply { reading("READING ▸ 4/38", "The farmers planted the first seedlings in June, when the rain had softened the ground.", paused = false) }
        val spec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        bar.view.measure(spec, View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        c.save(); c.translate(0f, h - 190f - bar.view.measuredHeight); renderWrap(bar.view, c); c.restore()
        save(shot, "hud-read.png")
    }

    /** A page of a website to be led through, as a browser shows it: made up for the picture. */
    private fun website(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(241, 243, 244); c.drawRect(0f, 0f, w.toFloat(), 250f, p)
        p.color = Color.WHITE; c.drawRoundRect(60f, 120f, 1060f, 220f, 50f, 50f, p)
        p.color = Color.rgb(60, 64, 67); p.textSize = 42f; c.drawText("photos.example/join", 130f, 184f, p)
        p.color = Color.rgb(25, 28, 32); p.textSize = 84f; p.isFakeBoldText = true; c.drawText("Create your account", 80f, 470f, p); p.isFakeBoldText = false
        for ((i, t) in listOf("Email", "Password", "Username").withIndex()) {
            val y = 620f + i * 270f
            p.color = Color.rgb(90, 95, 100); p.textSize = 44f; c.drawText(t, 80f, y, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; c.drawRoundRect(80f, y + 30f, 1150f, y + 160f, 16f, 16f, p); p.style = Paint.Style.FILL
        }
        p.color = Color.rgb(31, 136, 61); c.drawRoundRect(80f, 1470f, 1150f, 1610f, 20f, 20f, p)
        p.color = Color.WHITE; p.textSize = 52f; p.textAlign = Paint.Align.CENTER; c.drawText("Continue", 615f, 1558f, p); p.textAlign = Paint.Align.LEFT
        p.color = Color.rgb(120, 125, 130); p.textSize = 40f; c.drawText("By continuing you accept the terms of this site.", 80f, 1710f, p)
        return b
    }

    /** "Turuan mo ako": the steps with a picture between them, where they are from, and the button that leads through them. */
    @Test fun taughtInTheChat() {
        val page = website()
        ctx.tuc.web = object : com.tuc6.core.web.Fetch {
            override fun get(url: String) = throw java.io.IOException()
            override fun bytes(url: String) = com.tuc6.app.util.Images.jpeg(Bitmap.createBitmap(page, 0, if ("top" in url) 260 else 900, w, if ("top" in url) 640 else 820))
        }
        try {
            val log = ctx.tuc.chat
            ctx.tuc.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            log.clear()
            log.add(ChatLog.Who.USER, "turuan mo ako gumawa ng account sa Photos")
            val m = log.add(ChatLog.Who.TUC, "Madali lang po ito (halimbawa lang ito para sa larawan).\n1. Buksan ang **photos.example** at pindutin ang **Join** [1].\n2. I-type ang email, password at username ninyo [1].\n[[pic 1]]\n3. Pindutin ang **Continue**, saka buksan ang email para sa code [2].")
            fun pic(n: String, t: String, h: Int) = com.tuc6.core.web.Pic("https://help.photos.example/$n.jpg", page = "https://help.photos.example/join", title = t, w = w, h = h)
            m.extras = com.tuc6.core.web.Extras(
                listOf(pic("top", "The form for a new account", 640), pic("low", "Continue is the green button", 820)),
                listOf(com.tuc6.core.web.Source("Make an account", "https://help.photos.example/join"), com.tuc6.core.web.Source("Your first day", "https://guides.example/photos")),
                com.tuc6.core.web.Plan("gumawa ng account sa Photos", "1. ...", "https://photos.example/join"),
            )
            m.link = "https://www.google.com/search?q=photos"
            save(activityShot { repeat(20) { Thread.sleep(60); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }, "app-howto.png")
        } finally { ctx.tuc.web = com.tuc6.core.web.UrlFetch(); ctx.tuc.chat.clear() }
    }

    /** A lesson: each step with its own picture, the arrows on it, and what it explains; found on the web, or drawn. */
    @Test fun pictureLesson() {
        val page = website()
        ctx.tuc.web = object : com.tuc6.core.web.Fetch {
            override fun get(url: String) = throw java.io.IOException()
            override fun bytes(url: String) = com.tuc6.app.util.Images.jpeg(Bitmap.createBitmap(page, 0, 260, w, 900))
        }
        val log = ctx.tuc.chat
        fun loaded() = repeat(30) { Thread.sleep(50); org.robolectric.shadows.ShadowLooper.idleMainLooper(60, java.util.concurrent.TimeUnit.MILLISECONDS) }
        fun View.all(): List<View> = listOf(this) + if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
        fun drawn(n: Int) = com.tuc6.core.web.Draw.read(SampleLesson.drawing(n)).getValue(n)
        try {
            ctx.tuc.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            fun lesson(q: String, text: String, vararg cards: com.tuc6.core.web.Card) { log.clear(); log.add(ChatLog.Who.USER, q); log.add(ChatLog.Who.TUC, text).extras = com.tuc6.core.web.Extras(lesson = true, cards = cards.toList()) }
            fun shot(name: String, down: Int = 0, whole: Int = -1) {
                val a = Robolectric.buildActivity(ChatActivity::class.java).setup().get(); loaded()
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val top = a.window.decorView; render(top, Canvas(b), w, h)
                if (whole >= 0) {
                    top.all().filterIsInstance<com.tuc6.app.chat.LessonCard>()[whole].performClick(); loaded()
                    val dv = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                    render(dv, Canvas(b), w, h); loaded(); render(dv, Canvas(b), w, h)
                } else { top.all().filterIsInstance<android.widget.ScrollView>().first().scrollTo(0, down); render(top, Canvas(b), w, h) }
                save(b, name); a.finish()
            }
            lesson("paano gumagana ang solar panel, may larawan at paliwanag", "Ginagawa po nitong kuryente ang sikat ng araw (halimbawa lang ito para sa larawan).\n1. **Sinasalo ang araw.** Tumatama ang liwanag sa panel at gumagalaw ang kuryente sa loob nito.\n[[draw]]\n2. **Pinapalitan ang kuryente.** Ang inverter ang gumagawa ng kuryenteng magagamit sa bahay.\n[[draw]]", drawn(1), drawn(2))
            shot("app-lesson.png")
            shot("app-lesson-whole.png", whole = 1)
            val real = com.tuc6.core.web.Card(com.tuc6.core.web.Pic("https://help.photos.example/a.jpg", page = "https://help.photos.example/join", title = "Join", w = w, h = 900),
                listOf(com.tuc6.core.web.Spot("email box", "I-type ang email mo", 0.06f, 0.43f, 0.88f, 0.15f), com.tuc6.core.web.Spot("title", "Dapat ganito ang page", 0.06f, 0.155f, 0.63f, 0.09f)), com.tuc6.core.web.Card.State.DONE)
            lesson("turuan mo ako gumawa ng account sa Photos", "Madali lang po ito (halimbawa lang ito para sa larawan).\n1. Buksan ang **photos.example** at i-type ang email ninyo.\n[[draw]]\n2. Ilagay ang password, saka pindutin ang **Continue**.\n[[draw]]", real, drawn(3))
            shot("app-lesson-web.png")
        } finally { ctx.tuc.web = com.tuc6.core.web.UrlFetch(); log.clear() }
    }

    /** A long conversation with its gauge, all chats, and what a search finds in them. */
    @Test fun chatHistory() {
        val app = ctx.tuc; val log = app.chat
        try {
            app.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            fun talk(vararg t: String) { log.fresh(); t.forEachIndexed { i, s -> log.add(if (i % 2 == 0) ChatLog.Who.USER else ChatLog.Who.TUC, s) } }
            log.deleteAll()
            talk("Paano magluto ng adobo?", "Igisa ang bawang at sibuyas, ilagay ang manok, toyo at suka, saka pakuluan nang 30 minuto.")
            talk("Kailan ang flight ko sa Palawan?", "Sabi ninyo kanina, Enero 5, alas-nuwebe ng umaga. Dumating po kayo sa airport nang alas-siyete.")
            talk("Turuan mo ako gumawa ng GitHub account", "Madali lang po ito. Buksan ang github.com at pindutin ang Sign up.")
            talk("Gusto kong magpakabit ng solar panel sa bahay", "Sige po! Magkano ang bill ninyo sa kuryente bawat buwan?")
            for (i in 1..13) { log.add(ChatLog.Who.USER, "Tanong bilang $i tungkol sa solar"); log.add(ChatLog.Who.TUC, "Sagot $i. " + "Depende ito sa laki ng bubong, sa sikat ng araw at sa gamit ninyo sa gabi. ".repeat(9)) }
            log.add(ChatLog.Who.USER, "Magkano ulit ang isang panel?")
            log.add(ChatLog.Who.TUC, "Mga **₱7,800** po ang isa. Anim ang kailangan ninyo, kaya mga ₱46,800 lahat.")
            log.chat.title = "Solar panel para sa bahay"
            log.chat.notes = com.tuc6.core.talk.Notes("ABOUT:\n- Gusto niyang magpakabit ng solar panel sa bahay niya sa Cebu.\nFACTS:\n- Bill sa kuryente: ₱4,500 bawat buwan\n- 550 watts na panel: ₱7,800 ang isa, 6 ang kailangan\nWISHES:\n- Maikli lang ang sagot\nOPEN:\n- Aling inverter ang bagay?", log.chat.turns[7].id)
            log.settle(); log.renew(log.chat)
            val end = System.currentTimeMillis() + 5_000
            while (log.chat.fill.noted == 0 && System.currentTimeMillis() < end) { Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            save(activityShot(), "app-context.png")
            save(activityShot(com.tuc6.app.chat.HistoryActivity::class.java), "app-history.png")
        } finally { log.deleteAll(); app.settings.spokeTagalog = null }
    }

    /** What he remembers: in the chat, and on its own page. */
    @Test fun hisMemory() {
        val app = ctx.tuc; val log = app.chat
        try {
            app.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            app.settings.spokeTagalog = true; log.clear(); app.memories.clear()
            fun said(s: String) { log.add(ChatLog.Who.USER, s); app.jarvis.memo(com.tuc6.core.memory.MemoryIntent.parse(s)!!, false) }
            said("Tandaan mo na si Ana ang kapatid ko")
            log.add(ChatLog.Who.USER, "Allergic ako sa hipon. Ano ang masarap na ulam mamaya?")
            log.add(ChatLog.Who.TUC, "Subukan po ninyo ang **sinigang na bangus** o adobong manok, parehong walang hipon.").memory = "Allergic ako sa hipon"
            for (f in listOf("Allergic ako sa hipon", "Nakatira ako sa Cebu", "Maikli lang dapat ang sagot mo")) app.memories.keep(f)
            said("Ano ang naaalala mo tungkol sa akin?")
            save(activityShot(), "app-memory-chat.png")
            save(activityShot(com.tuc6.app.memory.MemoryActivity::class.java), "app-memory.png")
        } finally { log.clear(); app.memories.clear(); app.settings.spokeTagalog = null }
    }

    /** An answer out of twenty websites with fifteen pictures. */
    @Test fun wideAnswer() {
        val home = home(); val site = website(); val text = article()
        ctx.tuc.web = object : com.tuc6.core.web.Fetch {
            override fun get(url: String) = throw java.io.IOException()
            override fun bytes(url: String): ByteArray {
                val n = Regex("(\\d+)\\.jpg").find(url)!!.groupValues[1].toInt()
                val from = listOf(home, site, text)[n % 3]
                return com.tuc6.app.util.Images.jpeg(Bitmap.createBitmap(from, 0, 100 + 90 * n, w, 800))
            }
        }
        val log = ctx.tuc.chat
        try {
            ctx.tuc.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            log.clear()
            log.add(ChatLog.Who.USER, "mag-research ka ng solar panel, 20 website at 15 picture")
            val m = log.add(ChatLog.Who.TUC, "Halimbawa lang ito para sa larawan: ganito ang sagot mula sa maraming website [1, 7].\n- May numero ang bawat sinabi, para makita kung saan galing [3].\n" +
                (1..15).joinToString("\n") { "$it. **Larawan $it.** May sariling paliwanag ang bawat isa.\n[[pic $it]]" })
            m.extras = com.tuc6.core.web.Extras(
                (1..15).map { com.tuc6.core.web.Pic("https://img.example/$it.jpg", page = "https://site$it.example/p", title = "Example $it", w = w, h = 800) },
                (1..20).map { com.tuc6.core.web.Source("Example page $it", "https://site$it.example/p") }, lesson = true,
            )
            fun loaded() = repeat(20) { Thread.sleep(60); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            save(activityShot { loaded() }, "app-wide.png")
            val a = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
            loaded()
            fun View.all(): List<View> = listOf(this) + if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
            a.window.decorView.all().filterIsInstance<android.widget.TextView>().first { it.text.toString().equals("20 websites", ignoreCase = true) }.performClick()
            loaded()
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); render(a.window.decorView, Canvas(b), w, h)
            a.window.decorView.all().filterIsInstance<android.widget.ScrollView>().first().let { it.scrollTo(0, it.getChildAt(0).height - it.height) }
            render(a.window.decorView, Canvas(b), w, h); save(b, "app-wide-sites.png"); a.finish()
        } finally { ctx.tuc.web = com.tuc6.core.web.UrlFetch(); log.clear() }
    }

    /** Led through it on the website itself: the arrow on the one next thing, the strip where the arrow is not. */
    @Test fun ledThroughAWebsite() {
        val shot = website()
        val c = Canvas(shot)
        val marks = MarkView(ctx).apply { lifetimeMs = 60_000; show(listOf(PlacedMark(MarkShape.ARROW, Rect(80f, 650f, 1070f, 130f), "Email", Certainty.CONFIRMED))) }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val bar = AgentBar(ctx, ctx.getSystemService(WindowManager::class.java)) {}
            .apply { guiding("JARVIS ▸ GUIDE ▸ 2", "I-type ang email ninyo rito, pagkatapos ay ang password at username. Kayo lang po ang dapat makaalam ng password.", paused = false, low = true) }
        val spec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        bar.view.measure(spec, View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        c.save(); c.translate(0f, h - 190f - bar.view.measuredHeight); renderWrap(bar.view, c); c.restore()
        save(shot, "hud-guide.png")
    }

    /** The chat head: resting over an app, with an answer waiting, dragged to the cross, and open. */
    @Test fun chatHead() {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        val app = ctx.tuc; val head = app.head; val log = app.chat
        fun priv(o: Any, n: String): Any? = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
        fun pass(ms: Long) = org.robolectric.shadows.ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        fun put(v: View, c: Canvas) {
            val at = v.layoutParams as WindowManager.LayoutParams
            val wide = if (at.width > 0) at.width else 900
            v.measure(View.MeasureSpec.makeMeasureSpec(wide, if (at.width > 0) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(if (at.height > 0) at.height else h, if (at.height > 0) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            val x = if (at.gravity and android.view.Gravity.RIGHT == android.view.Gravity.RIGHT) w - at.x - v.measuredWidth else at.x
            c.saveLayerAlpha(x.toFloat(), at.y.toFloat(), x + v.measuredWidth.toFloat(), at.y + v.measuredHeight.toFloat(), (255 * v.alpha).toInt())
            c.translate(x.toFloat(), at.y.toFloat()); v.draw(c); c.restore()
        }
        try {
            app.settings.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
            log.clear(); head.turn(true); pass(4000)
            val orb = { priv(head, "orb")!! }
            fun view() = (orb() as com.tuc6.app.head.HeadOrb).view
            save(home().also { put(view(), Canvas(it)) }, "head-rest.png")
            log.add(ChatLog.Who.TUC, "Tapos na po: naka-on na ang alarm ninyo sa 6:00 ng umaga."); pass(300)
            save(home().also { val c = Canvas(it); put(view(), c); put(priv(orb(), "balloon") as View, c) }, "head-answer.png")
            // Dragged down: the cross waits at the bottom.
            fun touch(a: Int, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); view().dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, a, x, y, 0)); pass(16) }
            touch(0, 1150f, 960f); for (i in 1..10) touch(2, 1150f - 40f * i, 960f + 100f * i)
            save(home().also { val c = Canvas(it); put(priv(orb(), "cross") as View, c); put(view(), c) }, "head-drag.png")
            touch(3, 750f, 1960f)
            log.clear()
            log.add(ChatLog.Who.USER, "ano ang gagawin ko dito?")
            log.add(ChatLog.Who.TUC, "Form po ito para gumawa ng account. I-type ang email ninyo sa **Email**, tapos pindutin ang **Continue**.\n\nGusto po ba ninyong ituro ko isa-isa?")
            head.expand(); pass(400); Thread.sleep(100)
            save(website().also { put((priv(head, "panel") as com.tuc6.app.head.HeadPanel).view, Canvas(it)) }, "head-chat.png")
            log.clear(); pass(200)
            save(website().also { put((priv(head, "panel") as com.tuc6.app.head.HeadPanel).view, Canvas(it)) }, "head-chat-empty.png")
        } finally { head.turn(false); log.clear(); org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false) }
    }

    private fun article(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(250, 250, 248))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(24, 24, 28); p.textSize = 84f; c.drawText("A year in the rice fields", 60f, 280f, p)
        p.textSize = 46f; p.color = Color.rgb(60, 60, 68)
        val paragraphs = listOf(
            listOf("The village wakes before the sun does. By five", "the kettles are on, and the dogs have already", "gone down to look at the water. Nobody hurries;", "the day is long enough for all of it.", "The old canal still feeds every field."),
            listOf("The farmers planted the first seedlings in June,", "when the rain had softened the ground. A row takes", "a family of four most of a morning, and there are", "sixty rows between the road and the river.", "By July the whole valley is green."),
            listOf("Then comes the waiting. The water has to stay at", "the height of a hand, so somebody walks the edges", "twice a day with a small spade, closing one gap", "and opening another.", "In October the colour turns."),
        )
        var y = 420f
        for (lines in paragraphs) { y += 40f; for (l in lines) { c.drawText(l, 60f, y + 20f, p); y += 66f }; y += 230f }
        return b
    }

    /** The phone's own ears for a soft voice, offered once in the chat; "Later" sends the offer away for good. */
    @Test fun earsForASoftVoice() {
        val log = ctx.tuc.chat; val s = ctx.tuc.settings; val before = s.brain
        s.brain = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, com.tuc6.core.llm.GeminiModels.BASE_URL, "AIza-preview", "gemini-3.8-flash")
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        s.wakeOn = true; s.earsLater = false; log.clear()
        log.add(ChatLog.Who.USER, "patayin ang wifi")
        log.add(ChatLog.Who.TUC, "⚡ Wi-Fi: off.")
        try {
            save(activityShot(), "app-soft.png")
            val a = Robolectric.buildActivity(ChatActivity::class.java).setup().get()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            fun offer() = ArrayList<View>().also { a.window.decorView.findViewsWithText(it, "speak softly", View.FIND_VIEWS_WITH_TEXT) }.filter { it.isShown || (it.parent as View).visibility == View.VISIBLE }
            org.junit.Assert.assertEquals(1, offer().size)
            val later = ArrayList<View>().also { a.window.decorView.findViewsWithText(it, "Later", View.FIND_VIEWS_WITH_TEXT) }.single()
            later.performClick()
            org.junit.Assert.assertTrue(s.earsLater)
            org.junit.Assert.assertTrue(offer().isEmpty())
            a.finish()
        } finally { s.brain = before; s.earsLater = false; log.clear() }
    }

    /** The new choices in Settings: who listens to an order, and how long an arrow stays. */
    @Test fun hearingAndArrowCards() {
        ctx.tuc.settings.learnName("laik", "Live")
        for ((words, name) in listOf("Gemini writes your words down" to "app-hearing.png", "in a quiet place" to "app-whisper.png", "How long an arrow stays" to "app-arrows.png", "TEACH IT YOUR VOICE" to "app-teach.png", "THE PHONE'S OWN EAR" to "app-ear.png", "NAMES IT LEARNED FROM YOU" to "app-names.png")) {
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            render(a.window.decorView, Canvas(b), w, h)
            val found = ArrayList<View>()
            a.window.decorView.findViewsWithText(found, words, View.FIND_VIEWS_WITH_TEXT)
            val note = found.single()
            val scroll = generateSequence(note.parent) { it.parent }.first { it is android.widget.ScrollView } as android.widget.ScrollView
            val r = android.graphics.Rect(); note.getDrawingRect(r); scroll.offsetDescendantRectToMyCoords(note, r)
            scroll.scrollTo(0, r.top - 900)
            render(a.window.decorView, Canvas(b), w, h)
            save(b, name)
            a.finish()
        }
    }

    /** Camera ONE BY ONE: every thing numbered, the second one locked on, with the caption and the tour bar. */
    @Test fun cameraTour() {
        val shot = desk()
        val c = Canvas(shot)
        val items = listOf(
            PlacedMark(MarkShape.ARROW, Rect(930f, 330f, 220f, 220f), "clock", Certainty.CONFIRMED),
            PlacedMark(MarkShape.ARROW, Rect(150f, 1180f, 260f, 330f), "cup", Certainty.CONFIRMED),
            PlacedMark(MarkShape.ARROW, Rect(470f, 900f, 640f, 520f), "laptop", Certainty.CONFIRMED),
            PlacedMark(MarkShape.ARROW, Rect(120f, 1720f, 520f, 330f), "notebook", Certainty.APPROXIMATE),
            PlacedMark(MarkShape.ARROW, Rect(820f, 1660f, 300f, 420f), "potted plant", Certainty.CONFIRMED),
        )
        val marks = MarkView(ctx).apply { showTour(items, 1, MarkView.Mapping.IDENTITY) }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val d = ctx.resources.displayMetrics.density
        val caption = com.tuc6.app.overlay.Hud.label(com.tuc6.app.overlay.HudTextView(ctx), sizeSp = 15f).apply {
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            background = com.tuc6.app.overlay.Hud.PanelDrawable(ctx)
            text = "ONE BY ONE ▸ 2/5\nCUP\nA white cup with coffee still in it; probably hot, so hold it carefully."
        }
        c.save(); c.translate(36f, 108f); render(caption, c, w - 72, (110 * d).toInt()); c.restore()
        val bar = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER
            background = com.tuc6.app.overlay.Hud.PanelDrawable(ctx)
            for (g in listOf(Glyph.BACK, Glyph.PAUSE, Glyph.NEXT, Glyph.SOUND, Glyph.STOP))
                addView(HudKit.dial(ctx, g, g.name, accent = if (g == Glyph.STOP) com.tuc6.app.overlay.Hud.AMBER else com.tuc6.app.overlay.Hud.CYAN) {}, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        }
        val bh = (64 * d).toInt()
        c.save(); c.translate(0f, (h - bh - 170).toFloat()); render(bar, c, w, bh); c.restore()
        save(shot, "hud-tour.png")
    }

    /** Every glyph, and the buttons, chips, dials and check boxes, on one sheet. */
    @Test fun controlsSheet() {
        val d = ctx.resources.displayMetrics.density
        val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.rgb(3, 9, 18))
        val cols = 6; val cell = w / cols.toFloat()
        val names = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.tuc6.app.overlay.Hud.TEXT_DIM; textSize = 24f; textAlign = Paint.Align.CENTER }
        Glyph.entries.forEachIndexed { i, g ->
            val cx = cell * (i % cols) + cell / 2; val cy = 110f + cell * 0.8f * (i / cols)
            com.tuc6.app.overlay.Glyphs.draw(c, g, cx, cy, 34 * d, com.tuc6.app.overlay.Hud.CYAN)
            c.drawText(g.name, cx, cy + 30 * d, names)
        }
        val col = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL; setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
            fun lp() = android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * d).toInt() }
            fun side() = android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() }
            addView(HudKit.button(ctx, "Give TUC full control", Glyph.BOLT, com.tuc6.app.overlay.Hud.AMBER) {}, lp())
            addView(HudKit.button(ctx, "Test the key", Glyph.KEY) {}, lp())
            addView(HudKit.button(ctx, "Allow contacts and calls ▸", Glyph.PERSON, solid = false) {}.apply { setTextColor(com.tuc6.app.overlay.Hud.TEXT_DIM) }, lp())
            addView(android.widget.LinearLayout(ctx).apply {
                addView(HudKit.chip(ctx, "Point on screen", Glyph.TARGET) {})
                addView(HudKit.chip(ctx, "Yes, do it", Glyph.CHECK) {}, side())
                addView(HudKit.chip(ctx, "Stop", Glyph.STOP, com.tuc6.app.overlay.Hud.AMBER) {}, side())
            }, lp())
            addView(android.widget.LinearLayout(ctx).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(HudKit.dial(ctx, Glyph.MIC, "mic") {}.apply { active = true })
                addView(HudKit.dial(ctx, Glyph.SEND, "send") {}, side())
                addView(HudKit.dial(ctx, Glyph.GEAR, "gear", hex = true) {}, side())
                addView(HudKit.dial(ctx, Glyph.PLUS, "new", hex = true) {}, side())
                addView(HudKit.check(android.widget.CheckBox(ctx)).apply { text = "Turn TUC back on"; isChecked = true; setTextColor(com.tuc6.app.overlay.Hud.TEXT) }, side())
            }, lp())
            addView(com.tuc6.app.overlay.Hud.label(com.tuc6.app.overlay.HudTextView(ctx), sizeSp = 15f).apply {
                text = "⚡ Dark mode: on.\n⚠ Really restart the phone?\n✓ ACCESSIBILITY · ✗ SHIZUKU · 🎙 \"JARVIS\"\n● READY · ⟳ THINKING… · ⛔ refused"
            }, lp())
        }
        val top = (110f + cell * 0.8f * ((Glyph.entries.size + cols - 1) / cols)).toInt()
        c.save(); c.translate(0f, top.toFloat()); render(col, c, w, h - top); c.restore()
        save(sheet, "hud-controls.png")
    }

    /** "Show me all the AI apps": five icons side by side, each numbered and named, nothing piled up. */
    @Test fun manyMarksOnHome() {
        val shot = home()
        val c = Canvas(shot)
        val names = listOf("Claude", "ChatGPT", "Gemini", "Wikipedia", "ElevenReader")
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(names.mapIndexed { i, n -> PlacedMark(MarkShape.ARROW, Rect(18f + i * 243f, 640f, 225f, 260f), n, Certainty.CONFIRMED) })
        }
        Thread.sleep(1600)
        render(marks, c, w, h)
        val d = ctx.resources.displayMetrics.density
        val caption = com.tuc6.app.overlay.Hud.label(com.tuc6.app.overlay.HudTextView(ctx), sizeSp = 15f).apply {
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            background = com.tuc6.app.overlay.Hud.PanelDrawable(ctx)
            text = "TUC ▸ 5 TARGET\nHere they all are: Claude, ChatGPT and Gemini, plus Wikipedia and ElevenReader.\n1 Claude · 2 ChatGPT · 3 Gemini · 4 Wikipedia · 5 ElevenReader"
        }
        c.save(); c.translate(36f, h - 620f); render(caption, c, w - 72, (150 * d).toInt()); c.restore()
        save(shot, "hud-many.png")
    }

    /** A dark home screen: a search bar and a row of five round app icons with their names. */
    private fun home(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(8, 8, 10))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(40, 42, 46); c.drawRoundRect(60f, 230f, w - 60f, 400f, 85f, 85f, p)
        val colors = listOf(Color.rgb(217, 119, 87), Color.WHITE, Color.rgb(120, 140, 250), Color.rgb(40, 40, 40), Color.rgb(20, 20, 20))
        val names = listOf("Claude", "ChatGPT", "Gemini", "Wikipedia", "ElevenRea…")
        p.textSize = 40f; p.textAlign = Paint.Align.CENTER
        for (i in 0 until 5) {
            val cx = 18f + i * 243f + 112f
            p.color = colors[i]; c.drawCircle(cx, 730f, 88f, p)
            p.color = Color.WHITE; c.drawText(names[i], cx, 880f, p)
        }
        return b
    }

    /** A dim desk seen through the camera: a clock, a mug, a laptop, a notebook and a plant. */
    private fun desk(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(58, 52, 48))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(96, 74, 58); c.drawRect(0f, 820f, w.toFloat(), h.toFloat(), p)
        p.color = Color.rgb(230, 228, 220); c.drawCircle(1040f, 440f, 105f, p)
        p.color = Color.rgb(40, 40, 40); p.strokeWidth = 10f; c.drawLine(1040f, 440f, 1040f, 370f, p); c.drawLine(1040f, 440f, 1090f, 460f, p)
        p.color = Color.rgb(28, 30, 34); c.drawRoundRect(500f, 900f, 1090f, 1290f, 18f, 18f, p)
        p.color = Color.rgb(70, 120, 170); c.drawRect(530f, 930f, 1060f, 1260f, p)
        p.color = Color.rgb(150, 150, 156); c.drawRect(470f, 1300f, 1110f, 1420f, p)
        p.color = Color.rgb(240, 240, 236); c.drawRoundRect(170f, 1220f, 380f, 1500f, 30f, 30f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 26f; c.drawCircle(400f, 1330f, 55f, p); p.style = Paint.Style.FILL
        p.color = Color.rgb(90, 50, 30); c.drawOval(190f, 1225f, 360f, 1265f, p)
        p.color = Color.rgb(200, 60, 50); c.drawRect(130f, 1730f, 630f, 2040f, p)
        p.color = Color.WHITE; p.textSize = 64f; c.drawText("NOTEBOOK", 200f, 1900f, p)
        p.color = Color.rgb(170, 100, 70); c.drawRect(870f, 1900f, 1070f, 2080f, p)
        p.color = Color.rgb(60, 140, 70); c.drawCircle(970f, 1800f, 130f, p); c.drawCircle(900f, 1720f, 80f, p); c.drawCircle(1050f, 1730f, 80f, p)
        return b
    }

    /** While the AI thinks: the sweep lights each control it passes. Then one target, locked, the rest dimmed. */
    @Test fun scanThenLock() {
        val scanShot = screen()
        val rows = (0 until 8).map { Rect(40f, 440f + it * 230f, 1150f, 160f) } + Rect(920f, 2510f, 180f, 70f) + Rect(1080f, 205f, 90f, 90f)
        MarkView(ctx).apply { scan(rows, MarkView.Mapping.IDENTITY) }.also { Thread.sleep(700); render(it, Canvas(scanShot), w, h) }
        save(scanShot, "hud-scan.png")
        val lockShot = screen()
        val marks = MarkView(ctx).apply {
            lifetimeMs = 60_000
            show(listOf(PlacedMark(MarkShape.ARROW, Rect(920f, 2510f, 180f, 70f), "Bluetooth: tap to turn on", Certainty.CONFIRMED)))
        }
        Thread.sleep(1600)
        render(marks, Canvas(lockShot), w, h)
        save(lockShot, "hud-lock.png")
    }

    private fun renderWrap(v: View, c: Canvas) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        v.layout(0, 0, w, v.measuredHeight)
        v.draw(c)
    }

    private fun render(v: View, c: Canvas, vw: Int, vh: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(vw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(vh, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, vw, vh)
        v.draw(c)
    }

    /** A plain light settings list, standing in for any app. */
    private fun screen(): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(246, 247, 250))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(30, 30, 36); p.textSize = 84f; c.drawText("Settings", 60f, 270f, p)
        p.color = Color.rgb(90, 90, 100); p.style = Paint.Style.STROKE; p.strokeWidth = 8f
        c.drawCircle(1120f, 245f, 30f, p); c.drawLine(1142f, 267f, 1165f, 290f, p); p.style = Paint.Style.FILL
        val rows = listOf("Network & internet" to "Wi-Fi, mobile, hotspot", "Connected devices" to "Bluetooth, pairing", "Apps" to "Recent apps, default apps",
            "Notifications" to "History, conversations", "Battery" to "82%", "Storage" to "54% used", "Sound & vibration" to "Volume, haptics", "Display" to "Dark theme, font size")
        rows.forEachIndexed { i, (t, sub) ->
            val y = 440f + i * 230f
            p.color = Color.rgb(214, 226, 255); c.drawCircle(130f, y + 60f, 50f, p)
            p.color = Color.rgb(30, 30, 36); p.textSize = 54f; c.drawText(t, 230f, y + 50f, p)
            p.color = Color.rgb(110, 110, 120); p.textSize = 40f; c.drawText(sub, 230f, y + 110f, p)
        }
        val bt = 440f + 1 * 230f + 360f
        p.color = Color.rgb(30, 30, 36); p.textSize = 54f
        c.drawText("Bluetooth", 230f, 2560f, p)
        p.color = Color.rgb(66, 110, 230); c.drawRoundRect(920f, 2510f, 1100f, 2580f, 35f, 35f, p)
        if (bt < 0) error("unreachable")
        return b
    }

    private fun save(b: Bitmap, name: String) {
        File(out, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("HUD preview: ${File(out, name).absolutePath}")
    }
}
