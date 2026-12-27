package com.tuc6.core.agent

/**
 * TUC's own sentences in everyday Tagalog, for whoever speaks Tagalog to it. (What the AI says is
 * already in the right language; labels on buttons stay English.) A sentence that is not in the book
 * stays as it is.
 *
 * In a sentence `{x}` stands for a name or anything else that is kept, `{dir}` for a direction,
 * `{do}` for what TUC is doing, `{on}` for on or off, `{time}` for a time, `{s}` for another sentence and `{date}` for a date.
 */
object Tagalog {
    private val BOOK = listOf(
        // calling, listening
        "Yes?" to "Opo?", "Yes, sir?" to "Opo, ano po iyon?", "Go ahead." to "Sige po, makikinig ako.", "On it." to "Sige po, gagawin ko na.",
        "What can I do?" to "Ano po ang gagawin ko?", "Speak after the chime…" to "Magsalita po pagkatapos ng tunog…",
        "I did not hear you." to "Hindi ko po kayo narinig.", "Call again: \"{x}\"." to "Tawagin ulit ako: \"{x}\".",
        "Say it again after the chime." to "Ulitin po pagkatapos ng tunog.",
        "Open TUC6.0 to chat, or say \"{x}\"." to "Buksan ang TUC6.0 para mag-chat, o sabihin ang \"{x}\".",
        // which one was meant; TUC's own parts
        "I heard \"{x}\"." to "Ang dinig ko po ay \"{x}\".", "Which one do you mean?" to "Alin po rito?", "Which one: {x}?" to "Alin po rito: {x}?",
        "OK, tell me again what to open." to "Sige po, sabihin ulit kung ano ang bubuksan.",
        "Live is on: just talk." to "Naka-on na ang Live: magsalita lang po.", "Live is already on: just talk." to "Naka-on na po ang Live: magsalita lang.", "Live is off." to "Naka-off na ang Live.",
        "Live sees your screen, so TUC must be on in Accessibility first." to "Nakikita ng Live ang screen mo, kaya kailangan munang i-on ang TUC sa Accessibility.", "Tap \"Turn on\"." to "Pindutin ang \"Turn on\".",
        "Sign in with Google first (⚙ Settings ▸ 1): Live talks with Gemini." to "Mag-sign in muna sa Google (⚙ Settings ▸ 1): Gemini ang kausap sa Live.",
        "Live needs the microphone." to "Kailangan ng Live ang mikropono.", "Tap the microphone button here once to allow it." to "Pindutin nang isang beses ang mic dito para payagan.",
        "The chat bubble is on: tap it to chat, hold it to talk." to "Naka-on na ang bubble: pindutin para mag-chat, pindutin nang matagal para magsalita.",
        "The chat bubble is off." to "Naka-off na ang bubble.",
        "To let the bubble float over your apps, turn on \"Display over other apps\" for TUC6.0." to "Para lumutang ang bubble sa ibabaw ng mga app mo, i-on ang \"Display over other apps\" para sa TUC6.0.",
        // done at once
        "Opened the camera." to "Binuksan ko na ang camera.", "Opened {x}." to "Binuksan ko na ang {x}.", "Closed the background apps." to "Isinara ko na ang mga app sa likod.",
        "Closed {x}." to "Isinara ko na ang {x}.", "There is no \"{x}\" app on this phone." to "Walang \"{x}\" na app sa phone na ito.", "There is no \"{x}\" app." to "Walang \"{x}\" na app.",
        "I will not close {x}: the phone needs it." to "Hindi ko isasara ang {x}: kailangan ito ng phone.",
        "I opened the app info for {x}; tap Force stop." to "Binuksan ko ang app info ng {x}; pindutin ang Force stop.",
        "I opened the {x} settings; tap the switch." to "Binuksan ko ang settings ng {x}; pindutin ang switch.",
        "(With Shizuku, I flip it myself.)" to "(Kung may Shizuku, ako na ang pipindot.)", "(With Shizuku, I close it at once.)" to "(Kung may Shizuku, isasara ko agad.)",
        "(With Shizuku, I close them at once.)" to "(Kung may Shizuku, isasara ko agad lahat.)", "(With Shizuku, I clear it at once.)" to "(Kung may Shizuku, lilinisin ko agad.)",
        "(With Shizuku, I turn it on myself.)" to "(Kung may Shizuku, ako na ang mag-o-on.)",
        "Closing every app at once needs Shizuku or root." to "Kailangan ko ng Shizuku o root para maisara lahat ng app nang sabay.",
        "Here are the open apps; tap \"Clear all\"." to "Ito ang mga bukas na app; pindutin ang \"Clear all\".",
        "I opened Storage; the cache can be cleared there." to "Binuksan ko ang Storage; doon puwedeng linisin ang cache.",
        "The phone did not allow clearing the cache." to "Hindi pumayag ang phone na linisin ang cache.", "Cleared the app caches: {x} GB freed." to "Nalinis ko na ang cache ng mga app: {x} GB ang nabawi.",
        "Really restart the phone?" to "Ire-restart ko ba talaga ang phone?", "Really power off the phone?" to "Papatayin ko ba talaga ang phone?",
        "OK, the phone is restarting." to "Sige, nagre-restart na ang phone.", "OK, the phone is powering off." to "Sige, namamatay na ang phone.",
        "Here is the power menu; tap {x}." to "Ito ang power menu; pindutin ang {x}.",
        "This needs Shizuku, root or TUC on in Accessibility." to "Kailangan nito ng Shizuku, root, o naka-on na TUC sa Accessibility.",
        "This needs TUC on in Accessibility, or Shizuku." to "Kailangan nito na naka-on ang TUC sa Accessibility, o Shizuku.",
        "To do this I need TUC on in Accessibility, or Shizuku (or root)." to "Para magawa ito, kailangang naka-on ang TUC sa Accessibility, o may Shizuku (o root).",
        "Open ⚙ Settings." to "Buksan ang ⚙ Settings.",
        "First allow TUC to read notifications: pick TUC6.0 and turn it on." to "Payagan muna ang TUC na magbasa ng notifications: piliin ang TUC6.0 at i-on.",
        "First allow TUC to use contacts: {x}." to "Payagan muna ang TUC na gamitin ang contacts: {x}.",
        "No new notifications." to "Walang bagong notification.", "{x} notification:" to "{x} notification:", "{x} notifications:" to "{x} na notification:", "Cleared the notifications." to "Nalinis ko na ang mga notification.",
        "This phone has no flashlight." to "Walang flashlight ang phone na ito.", "Flashlight on." to "Naka-on na ang flashlight.", "Flashlight off." to "Naka-off na ang flashlight.",
        "I could not turn the flashlight {on} (the camera may be using it)." to "Hindi ko ma-{on} ang flashlight (baka ginagamit ito ng camera).",
        "Muted." to "Naka-mute na.", "Volume: {x}." to "Volume: {x}.", "Playing." to "Pinapatugtog na.", "Paused." to "Naka-pause na.", "Next." to "Sunod na.", "Previous." to "Bumalik sa nauna.",
        "Brightness: {x}." to "Liwanag: {x}.", "I opened Display settings; slide the brightness there." to "Binuksan ko ang Display settings; doon i-slide ang liwanag.",
        "{x}: on." to "Naka-on na ang {x}.", "{x}: off." to "Naka-off na ang {x}.",
        "Home." to "Nasa Home na.", "Back." to "Bumalik na.", "Here are the open apps." to "Ito ang mga bukas na app.", "Here are the notifications." to "Ito ang mga notification.",
        "Here are the quick settings." to "Ito ang quick settings.", "Screenshot taken." to "Nakuha na ang screenshot.", "Locked." to "Naka-lock na.", "The phone did not allow it." to "Hindi pumayag ang phone.",
        "The phone did not allow it: {x}" to "Hindi pumayag ang phone: {x}",
        "Battery at {x}, charging." to "Nasa {x} ang battery, nagcha-charge.", "Battery at {x}." to "Nasa {x} ang battery.",
        "It is {time}." to "{time} na.", "Today is {date}." to "Ngayon ay {date}.",
        "Alarm set for {x}." to "Naka-set na ang alarm sa {x}.", "Timer started: {x} minute." to "Nagsimula na ang timer: {x} minuto.", "Timer started: {x} minutes." to "Nagsimula na ang timer: {x} minuto.",
        "Timer started: {x} second." to "Nagsimula na ang timer: {x} segundo.", "Timer started: {x} seconds." to "Nagsimula na ang timer: {x} segundo.",
        "I found no \"{x}\" in your contacts." to "Wala akong nakitang \"{x}\" sa contacts mo.", "Call {x}?" to "Tatawagan ko ba si {x}?", "Calling {x}…" to "Tinatawagan si {x}…",
        "Tap the call button to call {x}." to "Pindutin ang call button para tawagan si {x}.",
        "The text to {x} is written." to "Naisulat ko na ang text kay {x}.", "The WhatsApp message to {x} is written." to "Naisulat ko na ang WhatsApp message kay {x}.", "Tap send if it is right." to "Pindutin ang send kung tama.",
        "Searching YouTube: {x}." to "Hinahanap sa YouTube: {x}.", "Searching: {x}." to "Hinahanap: {x}.", "Here are directions to {x}." to "Ito ang daan papunta sa {x}.",
        "No app on this phone can do that." to "Walang app sa phone na ito na kayang gawin iyan.", "I could not do it: {x}" to "Hindi ko nagawa: {x}", "OK, I did not do it." to "Sige, hindi ko ginawa.",
        // stopping, scrolling
        "Nothing is running." to "Wala naman akong ginagawa.", "I was not doing anything." to "Wala naman akong ginagawa.", "Stopped for a new order." to "Itinigil ko para sa bagong utos.", "Stopped." to "Tumigil na.", "Stopped working on what was asked." to "Itinigil ko na.", "Stopped {do}." to "Itinigil ko na ang {do}.",
        "Now scrolling {dir}{x}." to "Sige, pag-scroll {dir} na.", "Now {do}." to "Sige, {do} na.", "Scrolled {dir}." to "Nag-scroll {dir}.",
        "This is already the top." to "Nasa pinakataas na.", "This is the top." to "Nasa pinakataas na.", "There is nothing more below." to "Wala nang kasunod sa ibaba.", "This is the end." to "Dulo na ito.",
        "It does not go further {dir}." to "Hindi na ito umuusad {dir}.", "I scrolled {dir} to the end and did not find \"{x}\"." to "Nag-scroll ako {dir} hanggang dulo pero hindi ko nakita ang \"{x}\".",
        "I stopped scrolling: you touched the screen." to "Tumigil ako sa pag-scroll: hinawakan mo ang screen.", "To scroll I need TUC on in Accessibility, or Shizuku." to "Para mag-scroll, kailangang naka-on ang TUC sa Accessibility, o may Shizuku.",
        "The phone did not let me scroll: {x}" to "Hindi pumayag ang phone na mag-scroll ako: {x}",
        // pointing
        "Arrows cleared." to "Inalis ko na ang mga arrow.", "Here it is." to "Ito po.", "There it is." to "Ayan na po.", "Here is {x}." to "Ito ang {x}.", "Looking at the screen…" to "Tinitingnan ang screen…",
        "↗ tap to point again." to "↗ pindutin para ituro ulit.", "Not it?" to "Hindi ito?", "Say \"look closer\"." to "Sabihin ang \"tingnan mong mabuti\".",
        "(Say \"one by one\" and I point at each in turn.)" to "(Sabihin ang \"isa-isahin mo\" at ituturo ko ang bawat isa.)",
        "I found nothing to go through on this screen." to "Wala akong makitang iisa-isahin sa screen na ito.", "Going through the screen…" to "Iniisa-isa ang nasa screen…",
        "That is all {x} I saw." to "Iyan ang lahat ng {x} na nakita ko.", "That is all {x}." to "Iyan na ang lahat, {x}.",
        "To point on the screen, TUC must be on in Accessibility." to "Para makapagturo sa screen, kailangang naka-on ang TUC sa Accessibility.",
        // camera
        "Turn the camera the way the arrow points." to "Iikot ang camera sa itinuturo ng arrow.", "I lost sight of it." to "Nawala ito sa paningin ko.", "Point the camera back at it and I pick it up again." to "Itutok ulit ang camera at hahanapin ko ulit.",
        "No picture from the camera yet." to "Wala pang larawan mula sa camera.", "Turn the camera slowly." to "Dahan-dahang iikot ang camera.", "I will point as soon as I see it." to "Ituturo ko agad kapag nakita ko.",
        "Looking at everything in front of you…" to "Tinitingnan ang lahat ng nasa harap mo…", "I recognise nothing here." to "Wala akong nakikilala rito.", "Move closer or add light, then try again." to "Lumapit o dagdagan ang ilaw, saka subukan ulit.",
        "I see no text." to "Wala akong nakikitang sulat.", "Move closer, hold still, or add light." to "Lumapit, huwag gumalaw, o dagdagan ang ilaw.", "Taking a sharp picture…" to "Kumukuha ng malinaw na litrato…",
        "Ask about any of them to point again." to "Magtanong tungkol sa alinman para ituro ulit.", "Just talk." to "Magsalita lang.", "Point the camera and ask." to "Itutok ang camera at magtanong.",
        "Tap ☰ ONE BY ONE to start again." to "Pindutin ang ONE BY ONE para magsimula ulit.", "Camera permission is needed." to "Kailangan ng pahintulot sa camera.",
        // reading
        "Reading the screen…" to "Binabasa ang screen…", "I see no text to read on this screen." to "Wala akong mabasang sulat sa screen na ito.", "That is all of it." to "Iyan na ang lahat.",
        "Say \"read this\" to start again." to "Sabihin ang \"basahin mo ito\" para magsimula ulit.", "I have not answered anything yet." to "Wala pa akong naisasagot.",
        "Say or type \"continue\", \"again\" or \"stop\"." to "Sabihin o i-type ang \"tuloy\", \"ulit\" o \"stop\".",
        "To read other apps aloud, TUC must be on in Accessibility." to "Para mabasa ko ang ibang app, kailangang naka-on ang TUC sa Accessibility.",
        "To read something in front of you, open the camera here and tap \"Read\"." to "Para basahin ang nasa harap mo, buksan ang camera rito at pindutin ang \"Read\".",
        // working
        "Working…" to "Ginagawa na…", "Working through {x}…" to "Ginagawa gamit ang {x}…", "Done." to "Tapos na.", "(Answer here and I carry on.)" to "(Sumagot dito at itutuloy ko.)",
        "Confirm: {s}" to "Kumpirmahin: {s}", "Please confirm: {s}" to "Pakikumpirma po: {s}", "I am about to: {s}" to "Gagawin ko na ito: {s}",
        "I need you here." to "Kailangan ko kayo rito.", "I could not understand the AI's reply." to "Hindi ko naintindihan ang sagot ng AI.", "I could not understand the AI's reply: {x}" to "Hindi ko naintindihan ang sagot ng AI: {x}",
        "I keep repeating \"{x}\"; please take over here." to "Paulit-ulit na ako sa \"{x}\"; kayo na po muna rito.", "I will not do this: {s}." to "Hindi ko ito gagawin: {s}.",
        "I scrolled {dir} {x} times and did not find it." to "{x} beses na akong nag-scroll {dir} pero hindi ko nakita.", "Is it somewhere else?" to "Nasa ibang lugar kaya ito?",
        "I reached {x} steps and it is not done yet." to "Naka-{x} hakbang na ako at hindi pa tapos.", "Tell me if I should carry on." to "Sabihin kung itutuloy ko.",
        // being led through a website or an app
        "Looking at the screen…" to "Tinitingnan ang screen…", "Now this: **{x}**." to "Ngayon ito: **{x}**.", "It is done." to "Tapos na po.",
        "I cannot see this screen, so I cannot lead you here." to "Hindi ko makita ang screen na ito, kaya hindi ko kayo magagabayan dito.",
        "I have looked many times and it is not done yet." to "Maraming beses na akong tumingin pero hindi pa ito tapos.", "Say what you see, or ask me again." to "Sabihin kung ano ang nakikita ninyo, o magtanong ulit.",
        "I am still here when you want to go on." to "Nandito lang ako kapag gusto ninyong ituloy.", "Say \"guide me\"." to "Sabihin ang \"gabayan mo ako\".",
        "I found the steps." to "Nahanap ko na ang mga hakbang.", "Shall I open {x} and lead you through them?" to "Bubuksan ko po ba ang {x} at gagabayan kayo?",
        "The pictures are here." to "Nandito ang mga larawan.", "Tap Play lesson and I explain them one by one." to "Pindutin ang Play lesson at isa-isa kong ipapaliwanag.",
        "The lesson with its pictures is in the chat." to "Nasa chat ang turo, kasama ang mga larawan.",
        "The steps are in the chat." to "Nasa chat ang mga hakbang.", "The steps are here." to "Nandito ang mga hakbang.", "Say \"guide me\" and I lead you through them." to "Sabihin ang \"gabayan mo ako\" at isa-isa ko itong ituturo.",
        "To lead you on the screen, TUC must be on in Accessibility." to "Para magabayan kayo sa screen, kailangang naka-on ang TUC sa Accessibility.",
        "To lead you I need my brain first: sign in with Google in ⚙ Settings." to "Para magabayan kayo, kailangan ko muna ng utak: mag-sign in gamit ang Google sa ⚙ Settings.",
        // the web
        "Writing…" to "Isinusulat ang sagot…", "Writing it from {x} websites…" to "Isinusulat ang sagot mula sa {x} website…", "Reading {x} websites: {x}…" to "Binabasa ang {x} website: {x}…",
        "Websites read: {x} of {x}…" to "Nabasa ko na ang {x} sa {x} website…",
        // his memory
        "I will remember that: {x}." to "Tatandaan ko po: {x}.", "No longer: {x}." to "Hindi na: {x}.", "I know that already: {x}." to "Alam ko na po iyan: {x}.",
        "My memory is off." to "Naka-off ang memory ko.", "Turn it on here." to "I-on ito rito.", "My memory is full." to "Puno na ang memory ko.", "Forget something first." to "Magbura muna ng iba.",
        "I never keep passwords, codes or card numbers." to "Hindi ko po itinatago ang mga password, code o numero ng card.", "Please keep them in a password manager." to "Sa password manager po ilagay ang mga iyon.",
        "What should I remember?" to "Ano po ang tatandaan ko?", "This is what I remember about you:" to "Ito po ang natatandaan ko tungkol sa iyo:",
        "I remember nothing about you yet." to "Wala pa akong natatandaan tungkol sa iyo.", "Tell me, for example: \"{x}\"." to "Sabihin mo sa akin, halimbawa: \"{x}\".",
        "Forgotten: {x}." to "Kinalimutan ko na: {x}.", "I remember nothing about \"{x}\"." to "Wala akong natatandaan tungkol sa \"{x}\".", "I remember nothing about you." to "Wala akong natatandaan tungkol sa iyo.",
        "Forget all {x} of these: {x}?" to "Kakalimutan ko ba ang {x} na ito: {x}?", "Forget everything I remember about you?" to "Kakalimutan ko ba lahat ng natatandaan ko tungkol sa iyo?",
        "OK, I remember nothing about you any more." to "Sige po, wala na akong natatandaan tungkol sa iyo.", "OK, I keep it." to "Sige po, hindi ko buburahin.",
        "What should I forget?" to "Ano po ang kakalimutan ko?", "Name it, or take it out here." to "Sabihin kung alin, o alisin ito rito.",
        "OK, I will speak louder from now on." to "Sige po, lalakasan ko na ang boses ko mula ngayon.", "OK, I will speak at the normal loudness." to "Sige po, normal na ang lakas ng boses ko.",
        "OK, I will speak more slowly from now on." to "Sige po, babagalan ko na ang pagsasalita ko.", "OK, I will speak faster from now on." to "Sige po, bibilisan ko na ang pagsasalita ko.", "OK, I will speak at the normal speed." to "Sige po, normal na ang bilis ng pagsasalita ko.",
        "Searching the web…" to "Naghahanap sa web…", "Reading {x}…" to "Binabasa ang {x}…", "Looking at {x} pictures…" to "Tinitingnan ang {x} larawan…", "This is what I found:" to "Ito ang nahanap ko:", "I found nothing on that just now." to "Wala akong nahanap tungkol diyan ngayon.", "I found no fitting picture just now." to "Wala akong nahanap na tugmang larawan ngayon.", "Open it in Google to see more." to "Buksan ito sa Google para makakita pa ng iba.", "Check the internet, or open it in Google." to "Tingnan ang internet, o buksan ito sa Google.",
        // the conversations
        "OK, a new chat." to "Sige po, bagong usapan.", "I still know what we talked about." to "Alam ko pa rin po ang pinag-usapan natin.", "Here are our chats." to "Ito po ang mga usapan natin.",
        "I found no earlier chat about \"{x}\"." to "Wala akong nahanap na dating usapan tungkol sa \"{x}\".", "I found no chat from that time." to "Wala akong nahanap na usapan natin noon.", "There is no earlier chat yet." to "Wala pa tayong dating usapan.",
        "Here it is: {x}." to "Ito po: {x}.", "Let us go on." to "Ituloy natin.", "Delete all our chats from this phone?" to "Buburahin ko po ba ang lahat ng usapan natin sa phone na ito?",
        "Delete this chat from this phone?" to "Buburahin ko po ba ang usapang ito sa phone?", "Deleted." to "Nabura na po.",
        // when the AI cannot answer
        "Gemini's free quota is used up on every model TUC can use." to "Ubos na ang libreng limit ng Gemini sa lahat ng model na kaya ng TUC.", "Wait a minute and try again." to "Maghintay ng isang minuto at subukan ulit.",
        "Try again now." to "Subukan ulit ngayon.", "Try again in {x} seconds." to "Subukan ulit pagkalipas ng {x} segundo.", "It starts again at {x}." to "Babalik ito ng {x}.", "Try again in a few seconds." to "Subukan ulit pagkalipas ng ilang segundo.",
        "TUC is not signed in to its AI, or the key stopped working." to "Hindi naka-sign in ang TUC sa AI, o hindi na gumagana ang key.", "In TUC6.0 ⚙ tap \"Sign in with Google\"." to "Sa TUC6.0 ⚙, pindutin ang \"Sign in with Google\".",
        "The model{x} is gone or not known." to "Wala na o hindi kilala ang model{x}.", "In TUC6.0 ⚙ tap \"Sign in with Google\" again to get the newest Gemini, or change it under Advanced." to "Sa TUC6.0 ⚙, pindutin ulit ang \"Sign in with Google\" para makuha ang pinakabagong Gemini, o palitan ito sa Advanced.",
        "The AI server is busy right now." to "Busy ang server ng AI ngayon.", "No internet, or the AI server cannot be reached." to "Walang internet, o hindi maabot ang server ng AI.",
        "The AI took too long to answer." to "Masyadong matagal sumagot ang AI.", "Try again, or pick a faster model." to "Subukan ulit, o pumili ng mas mabilis na model.",
        "The AI declined this question." to "Tinanggihan ng AI ang tanong na ito.", "Try asking it another way." to "Subukang itanong sa ibang paraan.", "The AI gave no answer ({x})." to "Walang naisagot ang AI ({x}).", "Try again." to "Subukan ulit.",
        "Something went wrong with the AI: {x}" to "Nagkaproblema sa AI: {x}",
    )

    /** Only inside another sentence (`{s}`): what is about to be done, or why not. */
    private val PARTS = listOf(
        "tap \"{x}\"" to "pipindutin ang \"{x}\"", "make a call (\"{x}\")" to "tatawag (\"{x}\")", "open {x}" to "bubuksan ang {x}", "{x} OFF: TUC may lose its internet" to "{x} OFF: baka mawalan ng internet ang TUC", "{x} ON: TUC may lose its internet" to "{x} ON: baka mawalan ng internet ang TUC",
        "this field is for a password, PIN or one-time code; please type it yourself" to "para sa password, PIN o OTP ito; kayo na po ang mag-type", "this looks like a password or a card number; please type it yourself" to "mukhang password o card number ito; kayo na po ang mag-type",
    )

    private val DOING = listOf(
        "scrolling {dir} without stopping" to "tuloy-tuloy na pag-scroll {dir}", "scrolling {dir} to the top" to "pag-scroll {dir} hanggang itaas", "scrolling {dir} to the end" to "pag-scroll {dir} hanggang dulo",
        "scrolling {dir} to find {x}" to "pag-scroll {dir} para hanapin ang {x}", "scrolling {dir}" to "pag-scroll {dir}", "carrying out the order \"{x}\"" to "paggawa ng utos na \"{x}\"", "carrying out an order" to "paggawa ng utos",
        "getting the pictures ready" to "paghahanda ng mga larawan", "reading aloud" to "pagbabasa", "pointing at things one by one" to "pagtuturo nang isa-isa", "guiding you" to "paggabay", "working on what was asked" to "ginagawa ko",
    )
    private val DIRECTION = mapOf("up" to "pataas", "down" to "pababa", "left" to "pakaliwa", "right" to "pakanan")
    private val DATE = mapOf(
        "Sunday" to "Linggo", "Monday" to "Lunes", "Tuesday" to "Martes", "Wednesday" to "Miyerkules", "Thursday" to "Huwebes", "Friday" to "Biyernes", "Saturday" to "Sabado",
        "January" to "Enero", "February" to "Pebrero", "March" to "Marso", "April" to "Abril", "May" to "Mayo", "June" to "Hunyo", "July" to "Hulyo", "August" to "Agosto",
        "September" to "Setyembre", "October" to "Oktubre", "November" to "Nobyembre", "December" to "Disyembre",
    )

    private class Line(english: String, private val tagalog: String) {
        val names = SLOT.findAll(english).map { it.groupValues[1] }.toList()
        /** What the sentence begins with, so that few of them have to be tried. */
        val start = english.substringBefore('{').takeWhile { it != ' ' }.lowercase().takeIf { !english.startsWith("{") && ('{' !in english || ' ' in english.substringBefore('{')) }
        private val shape = Regex(SLOT.split(english).map { Regex.escape(it) }.reduceIndexed { i, a, b -> a + when (names[i - 1]) { "dir" -> "(up|down|left|right)"; "on" -> "(on|off)"; "time" -> "(\\d{1,2}:\\d\\d [AP]M)"; else -> "(.*?)" } + b }, RegexOption.DOT_MATCHES_ALL)

        fun of(s: String): String? {
            val m = shape.matchEntire(s) ?: return null
            // A name may come at another place in the Tagalog sentence, but the same kinds keep their order.
            val got = names.zip(m.groupValues.drop(1)).groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() }
            return SLOT.replace(tagalog) { slot ->
                val v = got[slot.groupValues[1]]?.removeFirstOrNull().orEmpty()
                when (slot.groupValues[1]) {
                    "dir" -> DIRECTION[v] ?: v
                    "do" -> pick(DOINGS, v) ?: v
                    "s" -> pick(LINES, v) ?: pick(PIECES, v) ?: v
                    "date" -> DATE.entries.fold(v) { t, (en, tl) -> t.replace(Regex("\\b$en\\b"), tl) }
                    else -> v
                }
            }
        }
    }

    private val SLOT = Regex("\\{(\\w+)\\}")
    private val LINES by lazy { BOOK.map { Line(it.first, it.second) }.groupBy { it.start } }
    private val PIECES by lazy { PARTS.map { Line(it.first, it.second) }.groupBy { it.start } }
    private val DOINGS by lazy { DOING.map { Line(it.first, it.second) }.groupBy { it.start } }
    /** Signs before a sentence ("⚡ ", "⚠ ", "▶ ") stay where they are. */
    private val SIGN = Regex("^(?:[⚡⚠⟳✓?▶❚⏭⏮⛔📘]+\\s+)+")
    private val SENTENCE_END = Regex("(?<=[.!?…)])\\s+")

    private fun pick(book: Map<String?, List<Line>>, s: String): String? {
        val first = s.takeWhile { it != ' ' }.lowercase()
        return (book[first].orEmpty().asSequence() + book[null].orEmpty().asSequence()).mapNotNull { it.of(s) }.firstOrNull()
    }

    /** [text] with every sentence of TUC's own in Tagalog. */
    fun of(text: String): String = if (text.isBlank()) text else whole(text) ?: text.split('\n').joinToString("\n") { line -> whole(line) ?: sentences(line) }

    private fun whole(s: String): String? {
        val sign = SIGN.find(s)?.value.orEmpty()
        val rest = s.substring(sign.length)
        // Not two sentences taken for one long name ("Opened A. Closed B.").
        if ('\n' in rest || SENTENCE_END.containsMatchIn(rest)) return null
        return pick(LINES, rest)?.let { sign + it }
    }

    private fun sentences(line: String): String {
        val parts = line.split(SENTENCE_END)
        if (parts.size < 2) return line
        val gaps = SENTENCE_END.findAll(line).map { it.value }.toList()
        return buildString { parts.forEachIndexed { i, p -> append(whole(p) ?: p); if (i < gaps.size) append(gaps[i]) } }
    }

    /** For the test: every sentence of the book, with something in its places. */
    internal fun examples(): List<String> = BOOK.map { (en, _) -> en.replace("{dir}", "up").replace("{on}", "on").replace("{do}", "reading aloud").replace("{date}", "Monday, May 4, 2026").replace("{s}", "Done.").replace("{time}", "4:05 PM").replace("{x}", "3") }
}
