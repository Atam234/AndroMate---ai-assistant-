package com.tuc6.app.voice

import com.tuc6.core.hear.Sound

/**
 * How the last order was said. A whisper has no b, d or g in it, so names are then compared by other
 * sounds. It changes only how TUC *listens*: Jarvis always answers in his normal, full voice.
 */
object HowSaid {
    @Volatile var now = Sound.How.VOICE
        private set

    fun said(whispered: Boolean) { now = if (whispered) Sound.How.WHISPER else Sound.How.VOICE }
}
