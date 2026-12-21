package com.tuc6.core

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.QuickCommand.Change
import com.tuc6.core.agent.QuickCommand.GlobalAction
import com.tuc6.core.agent.QuickCommand.MediaKey
import com.tuc6.core.agent.Toggle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickCommandTest {
    private fun q(s: String) = QuickCommand.parse(s)

    @Test fun switchesAndTheFlashlight() {
        assertEquals(QuickCommand.Torch(true), q("I-on mo po ang flashlight"))
        assertEquals(QuickCommand.Torch(true), q("pakibuksan ang ilaw ng cellphone"))
        assertEquals(QuickCommand.Torch(false), q("patayin ang flashlight."))
        assertEquals(QuickCommand.Switch(Toggle.WIFI, true), q("i-on ang wifi"))
        assertEquals(QuickCommand.Switch(Toggle.BLUETOOTH, false), q("Turn off Bluetooth"))
        assertEquals(QuickCommand.Switch(Toggle.MOBILE_DATA, true), q("buksan mo ang mobile data"))
        assertEquals(QuickCommand.Switch(Toggle.AIRPLANE, true), q("i-on ang airplane mode"))
    }

    @Test fun soundMusicAndScreen() {
        assertEquals(QuickCommand.Volume(Change.UP), q("lakasan mo ang volume"))
        assertEquals(QuickCommand.Volume(Change.DOWN), q("hinaan ang tunog"))
        assertEquals(QuickCommand.Volume(Change.MUTE), q("i-mute"))
        assertEquals(QuickCommand.Volume(Change.SET, 40), q("volume 40%"))
        assertEquals(QuickCommand.Media(MediaKey.PAUSE), q("i-pause ang music"))
        assertEquals(QuickCommand.Media(MediaKey.PLAY), q("ituloy ang kanta"))
        assertEquals(QuickCommand.Media(MediaKey.NEXT), q("next song"))
        assertEquals(QuickCommand.Media(MediaKey.NEXT), q("susunod na kanta"))
        assertEquals(QuickCommand.Brightness(Change.DOWN), q("dilimin ang screen"))
        assertEquals(QuickCommand.Brightness(Change.SET, 30), q("brightness 30"))
    }

    @Test fun phoneButtonsAndFacts() {
        assertEquals(QuickCommand.Global(GlobalAction.HOME), q("bumalik sa home"))
        assertEquals(QuickCommand.Global(GlobalAction.BACK), q("back"))
        assertEquals(QuickCommand.Global(GlobalAction.SCREENSHOT), q("i-screenshot mo"))
        assertEquals(QuickCommand.Global(GlobalAction.NOTIFICATIONS), q("buksan ang notifications"))
        assertEquals(QuickCommand.Global(GlobalAction.LOCK), q("i-lock ang phone"))
        assertEquals(QuickCommand.Battery, q("ilang porsyento na ang baterya ko?"))
        assertEquals(QuickCommand.Time, q("Anong oras na?"))
        assertEquals(QuickCommand.Date, q("anong petsa ngayon"))
    }

    @Test fun alarmsAndTimers() {
        assertEquals(QuickCommand.Alarm(6, 30), q("gisingin mo ako ng 6:30 ng umaga"))
        assertEquals(QuickCommand.Alarm(19, 0), q("alarm 7 pm"))
        assertEquals(QuickCommand.Alarm(5, 45), q("mag-alarm ng 5:45am"))
        assertEquals(QuickCommand.Alarm(13, 0), q("alarm sa 1 ng hapon"))
        assertEquals(QuickCommand.Timer(300), q("timer 5 minuto"))
        assertEquals(QuickCommand.Timer(30), q("set a timer for 30 seconds"))
        assertNull(q("alarm 25:00"))
    }

    @Test fun peopleAppsAndSearches() {
        assertEquals(QuickCommand.Call("mama"), q("Tawagan mo si Mama"))
        assertEquals(QuickCommand.Call("ate grace"), q("call ate grace"))
        assertEquals(QuickCommand.Text("mama", "Pauwi na po ako, at may dala ako"), q("I-text si Mama: Pauwi na po ako, at may dala ako"))
        assertEquals(QuickCommand.Text("ben", "late ako"), q("text Ben na late ako"))
        assertEquals(QuickCommand.WhatsApp("ana", "Hello!"), q("i-whatsapp si Ana: Hello!"))
        assertEquals(QuickCommand.OpenApp("youtube"), q("Buksan ang YouTube"))
        assertEquals(QuickCommand.OpenApp("google maps"), q("open google maps app"))
        assertEquals(QuickCommand.YouTube("lofi hip hop"), q("i-play ang lofi hip hop sa youtube"))
        assertEquals(QuickCommand.WebSearch("adobo recipe"), q("hanapin sa google ang adobo recipe"))
        assertEquals(QuickCommand.WebSearch("presyo ng bigas"), q("i-search ang presyo ng bigas"))
        assertEquals(QuickCommand.Navigate("sm megamall"), q("paano pumunta sa SM Megamall"))
        assertEquals(QuickCommand.Navigate("jollibee"), q("ituro ang daan papunta sa Jollibee"))
        assertEquals(QuickCommand.Photo, q("kumuha ng litrato"))
    }

    @Test fun questionsAndLongOrdersAreNotQuick() {
        assertNull(q("paano i-on ang wifi?"))
        assertNull(q("saan ang flashlight"))
        assertNull(q("ituro ang Play Store"))
        assertNull(q("ipakita ang Bluetooth"))
        assertNull(q("buksan ang Settings at ituro ang Wi-Fi"))
        assertNull(q("buksan ang YouTube tapos hanapin ang lofi"))
        assertNull(q("hanapin ang Wi-Fi")) // on the screen, not the web
        assertNull(q("i-play ang lofi")) // which app? the agent decides
        assertNull(q("buksan ang link"))
        assertNull(q("anong oras ang meeting ko bukas"))
        assertEquals(QuickCommand.Switch(Toggle.BATTERY_SAVER, true), q("i-on ang battery saver"))
        assertNull(q(""))
    }
}

class ContactMatchTest {
    private val book = listOf(
        com.tuc6.core.agent.ContactMatch.Entry("Mommy Ganda", "0917 123 4567"),
        com.tuc6.core.agent.ContactMatch.Entry("Ben Santos", "+63 918 765 4321"),
        com.tuc6.core.agent.ContactMatch.Entry("Benjie Cruz", "09185550000"),
        com.tuc6.core.agent.ContactMatch.Entry("Ate Grace", "0920 000 1111"),
        com.tuc6.core.agent.ContactMatch.Entry("Ma'am Reyes", "1"),
    )

    @Test fun findsPeopleByNameAndFamilyWord() {
        val m = com.tuc6.core.agent.ContactMatch
        assertEquals("Mommy Ganda", m.best("mama", book)?.name)
        assertEquals("Ben Santos", m.best("ben", book)?.name)
        assertEquals("Benjie Cruz", m.best("benjie", book)?.name)
        assertEquals("Ate Grace", m.best("ate grace", book)?.name)
        assertEquals("Ate Grace", m.best("grace", book)?.name)
        assertNull(m.best("pedro", book))
    }

    @Test fun whatsappNumbers() {
        val m = com.tuc6.core.agent.ContactMatch
        assertEquals("639171234567", m.international("0917 123 4567"))
        assertEquals("639187654321", m.international("+63 918 765 4321"))
        assertEquals("639185550000", m.international("9185550000"))
        assertEquals("447700900123", m.international("0044 7700 900123"))
    }
}
