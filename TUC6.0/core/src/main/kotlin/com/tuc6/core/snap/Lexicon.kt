package com.tuc6.core.snap

/**
 * Tagalog and English names for the same thing. People ask in Tagalog ("nasaan ang orasan?")
 * while screens and the on-device detector speak English ("Clock", "clock"), so a question is
 * also tried in the other language. The detector's 80 COCO classes all have a Tagalog name here,
 * which is what TUC says when it goes through the camera view one by one without an AI.
 */
object Lexicon {
    /** COCO class (as EfficientDet names it) to the word a Filipino would say. */
    val COCO_TL: Map<String, String> = mapOf(
        "person" to "tao", "bicycle" to "bisikleta", "car" to "kotse", "motorcycle" to "motorsiklo", "airplane" to "eroplano",
        "bus" to "bus", "train" to "tren", "truck" to "trak", "boat" to "bangka", "traffic light" to "ilaw-trapiko",
        "fire hydrant" to "hydrant ng bumbero", "stop sign" to "karatulang stop", "parking meter" to "parking meter", "bench" to "bangko",
        "bird" to "ibon", "cat" to "pusa", "dog" to "aso", "horse" to "kabayo", "sheep" to "tupa", "cow" to "baka",
        "elephant" to "elepante", "bear" to "oso", "zebra" to "zebra", "giraffe" to "dyirap", "backpack" to "backpack",
        "umbrella" to "payong", "handbag" to "handbag", "tie" to "kurbata", "suitcase" to "maleta", "frisbee" to "frisbee",
        "skis" to "ski", "snowboard" to "snowboard", "sports ball" to "bola", "kite" to "saranggola", "baseball bat" to "bat ng baseball",
        "baseball glove" to "guwantes ng baseball", "skateboard" to "skateboard", "surfboard" to "surfboard", "tennis racket" to "raketa",
        "bottle" to "bote", "wine glass" to "kopita", "cup" to "tasa", "fork" to "tinidor", "knife" to "kutsilyo", "spoon" to "kutsara",
        "bowl" to "mangkok", "banana" to "saging", "apple" to "mansanas", "sandwich" to "sandwich", "orange" to "dalandan",
        "broccoli" to "broccoli", "carrot" to "karot", "hot dog" to "hotdog", "pizza" to "pizza", "donut" to "donut", "cake" to "keyk",
        "chair" to "upuan", "couch" to "sopa", "potted plant" to "halaman sa paso", "bed" to "kama", "dining table" to "mesa",
        "toilet" to "inidoro", "tv" to "telebisyon", "laptop" to "laptop", "mouse" to "mouse", "remote" to "remote",
        "keyboard" to "keyboard", "cell phone" to "cellphone", "microwave" to "microwave", "oven" to "oven", "toaster" to "toaster",
        "sink" to "lababo", "refrigerator" to "refrigerator", "book" to "libro", "clock" to "orasan", "vase" to "plorera",
        "scissors" to "gunting", "teddy bear" to "teddy bear", "hair drier" to "blower", "toothbrush" to "sipilyo",
    )

    /** Tagalog (and Taglish) words people say, to what screens and the detector call them. */
    private val TL_EN: Map<String, List<String>> = mapOf(
        "kamera" to listOf("camera"), "litrato" to listOf("photos", "gallery", "photo"), "larawan" to listOf("photos", "gallery", "picture"),
        "mensahe" to listOf("messages", "message"), "text" to listOf("messages"), "tawag" to listOf("phone", "call"), "telepono" to listOf("phone", "cell phone"),
        "kontak" to listOf("contacts"), "orasan" to listOf("clock"), "alarma" to listOf("alarm"), "kalendaryo" to listOf("calendar"),
        "musika" to listOf("music"), "tugtog" to listOf("music"), "mapa" to listOf("maps"), "panahon" to listOf("weather"),
        "kalkulador" to listOf("calculator"), "setting" to listOf("settings"), "mga setting" to listOf("settings"), "settings" to listOf("settings"),
        "ilaw" to listOf("flashlight", "torch", "light"), "liwanag" to listOf("brightness"), "tunog" to listOf("sound", "volume"),
        "lakas ng tunog" to listOf("volume"), "baterya" to listOf("battery"), "abiso" to listOf("notifications"), "notipikasyon" to listOf("notifications"),
        "hanap" to listOf("search"), "paghahanap" to listOf("search"), "bumalik" to listOf("back"), "likod" to listOf("back"),
        "ipadala" to listOf("send"), "padala" to listOf("send"), "burahin" to listOf("delete"), "i save" to listOf("save"), "itago" to listOf("save"),
        "kanselahin" to listOf("cancel"), "susunod" to listOf("next"), "tapos" to listOf("done"), "tindahan" to listOf("store", "play store"),
        "susi" to listOf("key", "keys"), "salamin" to listOf("glasses", "mirror"), "pitaka" to listOf("wallet"), "wallet" to listOf("wallet"),
        "cellphone" to listOf("cell phone"), "selpon" to listOf("cell phone"), "cp" to listOf("cell phone"), "tv" to listOf("tv"),
        "sasakyan" to listOf("car"), "bag" to listOf("backpack", "handbag"), "aklat" to listOf("book"), "baso" to listOf("cup", "wine glass"),
        "halaman" to listOf("potted plant"), "ref" to listOf("refrigerator"), "pridyider" to listOf("refrigerator"),
    )

    private val EN_TL: Map<String, String> = COCO_TL

    /** The Tagalog name of a detector class, or the class itself. */
    fun tagalog(cocoLabel: String): String = EN_TL[cocoLabel.lowercase().trim()] ?: cocoLabel

    /** [phrase] and what it is called in the other language, the phrase itself first. */
    fun alternatives(phrase: String): List<String> {
        val p = TextMatch.normalize(phrase)
        if (p.isEmpty()) return emptyList()
        val out = linkedSetOf(p)
        TL_EN[p]?.let(out::addAll)
        COCO_TL.entries.firstOrNull { it.value == p }?.let { out += it.key }
        // "ang mga susi ko": try the content words alone too.
        val words = p.split(' ').filter { it !in FILLER }
        if (words.isNotEmpty() && words.size < p.split(' ').size) {
            val core = words.joinToString(" ")
            out += core
            TL_EN[core]?.let(out::addAll)
            COCO_TL.entries.firstOrNull { it.value == core }?.let { out += it.key }
        }
        return out.toList()
    }

    private val FILLER = setOf("ang", "mga", "ng", "ko", "mo", "aking", "akin", "yung", "iyong", "the", "my", "a", "an", "po", "si", "sa")
}
