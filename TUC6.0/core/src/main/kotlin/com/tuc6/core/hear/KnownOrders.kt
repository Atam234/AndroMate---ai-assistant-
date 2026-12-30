package com.tuc6.core.hear

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.snap.TextMatch

/**
 * The short orders people give a phone all day, in Tagalog and English, held against what the ears
 * made of a soft or whispered voice. "Matainamaibai" is no word in any language, but among all orders
 * TUC knows only one sounds like it: "patayin ang wifi". A person who listens hard does the same:
 * they do not write letters down, they ask which of the likely things it was.
 *
 * Only orders that do no harm are carried out on such a likeness; nothing is ever called, sent, bought
 * or erased this way. Closing an app is known too, so that it is not taken for opening one, but it
 * has to be heard properly.
 */
object KnownOrders {
    /**
     * [text]: the order as TUC reads it. [score]: 0..1, how alike it sounds. [lead]: how far before the
     * next order that would do something else. [sure]: alike enough, and like nothing else, to do it without asking.
     */
    class Guess(val text: String, val score: Float, val lead: Float, val sure: Boolean)

    private class Order(val text: String, sounds: List<String>, val does: QuickCommand?) {
        val keys = (sounds + text).map { Sound.key(it) }.distinct()
        /** One short word sounds like many others: it has to be heard nearly right. */
        val need = when (keys.maxOf { it.length }) { in 0..6 -> 0.88f; 7 -> 0.8f; else -> 0.7f }
        val ahead = if (does is QuickCommand.OpenApp) 0.08f else 0.05f
    }

    /** "order = how it sounds, when that is not how it is spelled". */
    private val FIXED = """
        scroll down = iskrol dawn; scroll up = iskrol ap; mag-scroll ka pababa = magiskrol ka pababa; mag-scroll ka pataas = magiskrol ka pataas; i-scroll mo pababa = iskrol mo pababa; i-scroll mo pataas = iskrol mo pataas; pababa; pataas
        stop = istap; tigil; tumigil ka; tama na; itigil mo
        go back = gobak; back = bak; bumalik ka; balik; go home = go hom; pumunta sa home = pumunta sa hom
        turn on the flashlight = tarn on da plaslayt; turn off the flashlight = tarn op da plaslayt; i-on ang flashlight = i on ang plaslayt; i-off ang flashlight = i op ang plaslayt; buksan ang flashlight = buksan ang plaslayt; patayin ang flashlight = patayin ang plaslayt
        turn on wifi = tarn on waypay; turn off wifi = tarn op waypay; i-on ang wifi = i on ang waypay; i-off ang wifi = i op ang waypay; buksan ang wifi = buksan ang waypay; patayin ang wifi = patayin ang waypay
        turn on bluetooth = tarn on blutut; turn off bluetooth = tarn op blutut; i-on ang bluetooth = i on ang blutut; i-off ang bluetooth = i op ang blutut; buksan ang bluetooth = buksan ang blutut; patayin ang bluetooth = patayin ang blutut
        volume up = bolyum ap; volume down = bolyum dawn; lakasan ang volume = lakasan ang bolyum; hinaan ang volume = hinaan ang bolyum; lakasan mo; hinaan mo; mute = myut
        take a screenshot = teyk a skrinsyat; mag-screenshot ka = magiskrinsyat ka
        what time is it = wat taym is it; anong oras na
        pause = pos; next = nekst; susunod; play music = pley myusik
        lock the screen = lak da skrin; i-lock ang phone = ilak ang pon
        buksan ang live = buksan ang layb; open live = open layb; mag-live tayo = maglayb tayo; stop live = istap layb; patayin ang live = patayin ang layb
    """.trimIndent().lines().flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() }.map { e ->
        val (text, sound) = (e.split(" = ") + "").let { it[0] to it[1] }
        Order(text, listOf(sound).filter { it.isNotEmpty() }, QuickCommand.parse(text))
    }

    private val WITH_APP = listOf("buksan ang ", "open ", "isara ang ", "close ")

    @Volatile private var apps: Pair<List<String>, List<Order>> = emptyList<String>() to emptyList()
    private fun orders(names: Hearing.Names): List<Order> {
        val had = apps
        if (had.first == names.apps) return had.second + FIXED
        val made = (names.apps + "Settings").distinctBy { TextMatch.normalize(it) }.filter { Sound.key(it).length >= 3 }.flatMap { a -> WITH_APP.map { o -> Order(o + a, emptyList(), QuickCommand.parse(o + a)) } }
        apps = names.apps to made
        return made + FIXED
    }

    /**
     * The order that sounds most like any of [heard], what each ear wrote of the same few words; null when there is none.
     * The ear that heard it best counts: one of them does not know the language.
     */
    fun nearest(heard: List<String>, names: Hearing.Names, how: Sound.How = Sound.How.VOICE): Guess? {
        val keys = heard.map { Sound.key(it) }.filter { it.length >= 2 }
        if (keys.isEmpty()) return null
        val ranked = orders(names).map { o -> o to keys.maxOf { k -> o.keys.maxOf { Sound.alike(k, it, how) } } }.sortedByDescending { it.second }
        val (best, s) = ranked.first()
        val rival = ranked.firstOrNull { it.first.does != best.does }?.second ?: 0f
        return Guess(best.text, s, s - rival, best.does !is QuickCommand.ForceStop && s >= best.need && s - rival >= best.ahead)
    }
}
