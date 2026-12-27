package com.tuc6.core

import com.tuc6.core.agent.TucBrain
import com.tuc6.core.web.LookUp
import com.tuc6.core.agent.Direction
import com.tuc6.core.agent.Mind
import com.tuc6.core.agent.Motion
import com.tuc6.core.agent.Now
import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.YesNo
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import com.tuc6.core.snap.Drift
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MindTest {
    @Test fun everythingTheModelIsToldThePhoneCanDoIsUnderstood() {
        val not = Mind.CAN.filter { QuickCommand.parse(it) == null }
        assertTrue(not.isEmpty(), "told to the model but not understood: $not")
        assertEquals(QuickCommand.Scroll(Motion(Direction.UP)), QuickCommand.parse("scroll up"))
    }

    @Test fun repliesBecomeWishes() {
        val two = assertIs<Mind.Wish.Do>(Mind.parse("""{"kind":"do","orders":["turn on wifi","open YouTube"]}""", "x"))
        assertEquals(2, two.orders.size)
        assertEquals(Mind.Wish.Stop, Mind.parse("""{"kind":"do","orders":["stop"]}""", "x"))
        assertEquals(Mind.Wish.Stop, Mind.parse("""{"kind":"stop"}""", "x"))
        assertEquals(Mind.Wish.Show("Bluetooth"), Mind.parse("```json\n{\"kind\":\"show\",\"thing\":\"Bluetooth\"}\n```", "x"))
        assertIs<Mind.Wish.Work>(Mind.parse("""{"kind":"work","goal":"open Shopee and look for a phone case"}""", "x"))
        // Work the phone can do by itself needs no steps.
        assertIs<Mind.Wish.Do>(Mind.parse("""{"kind":"work","goal":"scroll up"}""", "x"))
        // One order it does not know: all of it is work.
        assertIs<Mind.Wish.Work>(Mind.parse("""{"kind":"do","orders":["open YouTube","dance on the table"]}""", "x"))
        for (bad in listOf("", "I think so", "{}", """{"kind":"do","orders":[]}""", """{"kind":"show"}""", """{"kind":"sing"}""")) assertNull(Mind.parse(bad, "x"), bad)
    }

    @Test fun theUsersOwnWordsCountForMore() {
        val down = Mind.Wish.Do(listOf(QuickCommand.Scroll(Motion(Direction.DOWN))), listOf("scroll down"))
        val fixed = assertIs<Mind.Wish.Do>(Mind.check(down, "yung screen paki pataas nga"))
        assertEquals(Direction.UP, (fixed.orders[0] as QuickCommand.Scroll).motion.direction)
        // "Hindi pababa": the word named is the one not wanted.
        assertEquals(down, Mind.check(down, "hindi pataas"))
        // Being asked where something is never opens or taps it.
        assertIs<Mind.Wish.See>(Mind.check(Mind.Wish.Work("tap the Play Store"), "ituro mo ang play store"))
        assertIs<Mind.Wish.See>(Mind.check(Mind.Wish.Do(listOf(assertNotNull(QuickCommand.parse("open YouTube"))), listOf("open YouTube")), "nasaan ang youtube"))
    }

    @Test fun thePromptSaysWhatIsGoingOn() {
        val now = Now("scrolling down without stopping", "com.facebook.katana", com.tuc6.core.talk.Past.of("open facebook" to "Opened Facebook."))
        val p = Mind.system("Tagalog", listOf("Facebook", "Bad\nName"), "Battery: 40%.") + Mind.turn("yung isa pa", now)
        for (w in listOf("scrolling down without stopping", "com.facebook.katana", "open facebook", "Opened Facebook.", "Bad Name", "yung isa pa", "in Tagalog", "Battery: 40%")) assertTrue(w in p, w)
        assertTrue("whisper" in Mind.system("English", emptyList(), whispered = true))
        // The fault of 7.3: the model was told to write down which order to type, and nothing was done.
        assertFalse("which order to type" in p || "which order to type" in com.tuc6.core.grounding.Prompts.chat("Tagalog", ""))
    }

    @Test fun itEitherActsOrAnswers() {
        assertEquals(Mind.Reply.Say("Mabuti naman ako! Ikaw?"), Mind.read("Mabuti naman ako! Ikaw?", "kumusta?"))
        val act = assertIs<Mind.Reply.Act>(Mind.read("""{"kind":"do","orders":["brightness up"]}""", "ang dilim"))
        assertEquals("brightness up", assertIs<Mind.Wish.Do>(act.wish).words.single())
        // With a word before it, or in a code block, it is still something to do.
        for (r in listOf("Sige po!\n{\"kind\":\"look_up\",\"query\":\"presyo ng iPhone 18\",\"news\":false}", "```json\n{\"kind\":\"look_up\",\"query\":\"presyo ng iPhone 18\"}\n```"))
            assertEquals(LookUp("presyo ng iPhone 18"), assertIs<Mind.Wish.Find>(assertIs<Mind.Reply.Act>(Mind.read(r, "magkano ang iphone 18")).wish).what)
        assertEquals(Mind.Reply.Say("Alin po?"), Mind.read("""{"kind":"ask","say":"Alin po?"}""", "yung isa"))
        assertNull(Mind.read("""{"kind":""", "x"))
        assertNull(Mind.read("", "x"))
    }

    @Test fun onlyWordsAreShownWhileTheyAreWritten() {
        for (t in listOf("", "  ", "{", "{\"kind\"", "```json", "[")) assertNull(Mind.words(t), t)
        assertEquals("Ang Paris", Mind.words("Ang Paris"))
        assertEquals("Sige po!", Mind.words("Sige po!\n{\"kind\":\"do\""))
    }

    /** Word for word from the user's screenshot. */
    @Test fun aPromiseIsKept() {
        val said = "Mag research ka nga sa google ng mga balitang AI"
        val wrote = "I'll search Google for AI news right now.\n\nopen Google and search AI news"
        assertEquals(LookUp("AI", news = true), assertIs<Mind.Wish.Find>(assertIs<Mind.Reply.Act>(Mind.read(wrote, said)).wish).what)
        assertEquals("open YouTube", assertIs<Mind.Wish.Do>(assertIs<Mind.Reply.Act>(Mind.read("Sige, bubuksan ko.\n\nopen YouTube", "buksan mo nga ang yutub")).wish).words.single())
        assertIs<Mind.Wish.Work>(assertIs<Mind.Reply.Act>(Mind.read("Sige po, isesearch ko na sa Shopee ang pulang sapatos.", "i-search mo sa shopee ang pulang sapatos")).wish)
        // Real answers stay answers, also when they speak of opening things or were asked for in order words.
        assertIs<Mind.Reply.Say>(Mind.read("Pindutin ang Settings, tapos Display.", "paano magpalit ng wallpaper"))
        assertIs<Mind.Reply.Say>(Mind.read("Mahal kong Ana,\n\nSalamat sa lahat ng ginawa mo.\n\nNagmamahal,\nBen", "isulat mo ako ng sulat para kay Ana"))
        assertIs<Mind.Reply.Say>(Mind.read("Sandali lang ang buhay, kaya mahalin mo ito.", "ano ang payo mo"))
    }

    @Test fun howMuchToLookUp() {
        fun find(reply: String, said: String) = assertIs<Mind.Wish.Find>(Mind.parse(reply, said)).what
        assertEquals(LookUp("best beaches Philippines", more = listOf("magandang beach", "top beach Philippines"), sites = 20), find("""{"kind":"look_up","query":"best beaches Philippines","more":["magandang beach","top beach Philippines"],"sites":20}""", "saan maganda mag-beach, tingnan mo sa 20 website"))
        assertEquals(LookUp("dollar to peso", quick = true), find("""{"kind":"look_up","query":"dollar to peso","quick":true}""", "magkano ang dolyar"))
        // "Mag-research ka" is never a quick look, and what they said about how many counts.
        assertEquals(LookUp("solar panel price", sites = 12), find("""{"kind":"look_up","query":"solar panel price","quick":true,"sites":3}""", "mag-research ka ng solar panel gamit ang 12 website"))
        for (w in listOf("\"quick\":true", "\"more\":[", "\"shots\":15")) assertTrue(w in Mind.system("Tagalog", emptyList()), w)
    }

    @Test fun whatToLookUp() {
        for ((said, want) in listOf(
            "Mag research ka nga sa google ng mga balitang AI" to LookUp("AI", true), "ano ang balita ngayon" to LookUp("", true),
            "Jarvis, mag-research ka tungkol sa black holes" to LookUp("black holes"), "i-research mo ang kasaysayan ng Maynila" to LookUp("kasaysayan ng Maynila"),
            "latest news about Gilas" to LookUp("Gilas", true), "give me the headlines" to LookUp("", true), "may balita ba sa bagyo" to LookUp("bagyo", true),
            "saliksikin mo ang presyo ng bigas" to LookUp("presyo ng bigas"),
        )) assertEquals(want, LookUp.of(said), said)
        for (no in listOf("buksan ang news app", "basahin mo ang balita", "nasaan ang balita", "i-search mo sa youtube ang lofi", "kumusta ka", "i-post mo ang balita sa facebook", "maganda ang balita niya", "")) assertNull(LookUp.of(no), no)
    }

    @Test fun oneRecordingIsHeardAndAnsweredInOneCall() {
        var calls = 0; var sent = ""
        val cfg = com.tuc6.core.llm.ProviderConfig(com.tuc6.core.llm.ProviderKind.GEMINI, "https://x.test/v1beta", "k", "gemini-x")
        fun brain(reply: String) = TucBrain(com.tuc6.core.llm.LlmClient(cfg, { url, _, body -> calls++; sent = body; (if ("alt=sse" in url) "data: " else "") + """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(reply)}}]},"finishReason":"STOP"}]}""" }), language = "Tagalog")
        val (heard, reply) = brain("HEARD: ang dilim naman\n{\"kind\":\"do\",\"orders\":[\"brightness up\"]}").replyTo(ByteArray(8), "ang tilim naman", Now(app = "com.x"), how = com.tuc6.core.hear.Sound.How.WHISPER)
        assertEquals("ang dilim naman", heard)
        assertIs<Mind.Wish.Do>(assertIs<Mind.Reply.Act>(reply).wish)
        assertTrue(calls == 1 && "ang tilim naman" in sent && "audio/wav" in sent && "whisper" in sent)
        assertEquals("puksan" to Mind.Reply.Say("Alin po?"), brain("Alin po?").replyTo(ByteArray(8), "puksan", Now()))
        assertEquals("" to null, brain("HEARD: (nothing)").replyTo(ByteArray(8), "", Now()))
        assertEquals("kumusta" to Mind.Reply.Say("Mabuti po!"), brain("HEARD: kumusta\nMabuti po!").replyTo(ByteArray(8), "", Now()))
    }

    @Test fun yesAndNo() {
        for (y in listOf("oo", "Oo.", "sige na", "yes", "Yes, do it!", "gawin mo na po")) assertEquals(true, YesNo.of(y), y)
        for (n in listOf("hindi", "Huwag po", "no", "don't", "stop", "tama na")) assertEquals(false, YesNo.of(n), n)
        for (x in listOf("oo pero mamaya", "yes the other one", "ano yan", "sige buksan ang youtube", "")) assertNull(YesNo.of(x), x)
    }

    private fun el(id: Int, text: String, y: Float, x: Float = 0f) = UiElement(id, text, "TextView", Rect(x, y, x + 100, y + 40))

    @Test fun driftSaysWhichWayThePageWent() {
        val before = listOf(el(1, "Search bar", 0f), el(2, "Ana", 400f), el(3, "Ben", 600f), el(4, "Cora", 800f))
        fun by(d: Float) = listOf(el(1, "Search bar", 0f), el(2, "Ana", 400f + d), el(3, "Ben", 600f + d), el(9, "Dan", 900f))
        assertEquals(Direction.DOWN, Drift.of(before, by(-300f)))
        assertEquals(Direction.UP, Drift.of(before, by(300f)))
        assertNull(Drift.of(before, by(0f)))
        assertTrue(Drift.moved(before, by(-300f)))
        assertFalse(Drift.moved(before, before.map { if (it.id == 1) it.copy(text = "10:42") else it })) // only a clock
        assertNull(Drift.of(before, listOf(el(1, "Search bar", 0f), el(7, "Zed", 10f))))
    }
}
