package com.tuc6.core

import com.tuc6.core.agent.QuickCommand
import com.tuc6.core.agent.QuickCommand.Notifications
import com.tuc6.core.agent.Router
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.agent.Toggle
import com.tuc6.core.agent.UiDump
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SystemTest {
    private fun q(s: String) = QuickCommand.parse(s)

    @Test fun theWholePhoneByName() {
        assertEquals(QuickCommand.Switch(Toggle.DARK_MODE, true), q("i-on ang dark mode"))
        assertEquals(QuickCommand.Switch(Toggle.BATTERY_SAVER, true), q("i-on mo po ang battery saver"))
        assertEquals(QuickCommand.Switch(Toggle.NFC, false), q("patayin ang NFC"))
        assertEquals(QuickCommand.ForceStop("facebook"), q("isara ang Facebook"))
        assertEquals(QuickCommand.ForceStop("tiktok"), q("force stop TikTok"))
        assertEquals(QuickCommand.CloseAll, q("isara lahat ng apps"))
        assertEquals(QuickCommand.CloseAll, q("linisin ang RAM"))
        assertEquals(QuickCommand.ClearCache, q("linisin ang cache"))
        assertEquals(QuickCommand.Power(true), q("i-restart ang phone"))
        assertEquals(QuickCommand.Power(false), q("patayin ang cellphone"))
        assertEquals(Notifications(false), q("basahin ang mga notification ko"))
        assertEquals(Notifications(false), q("May bagong message ba?"))
        assertEquals(Notifications(true), q("linisin ang notifications"))
    }

    @Test fun thingsThatAreNotAppsAreNotForceStopped() {
        assertEquals(QuickCommand.Torch(false), q("patayin ang flashlight"))
        assertEquals(QuickCommand.Switch(Toggle.WIFI, false), q("isara ang wifi"))
        assertNull(q("patayin ang ilaw sa sala"))
        assertEquals(QuickCommand.Media(QuickCommand.MediaKey.PAUSE), q("itigil ang music"))
    }

    @Test fun theChatInTheAppAnswersInWordsUnlessPointingIsWanted() {
        val apps = setOf("play store", "bluetooth", "wi-fi")
        val onPhone = { s: String -> s.lowercase() in apps }
        assertEquals(Router.Mode.CHAT, Router.inApp("Ano ang capital ng Japan?", onPhone))
        assertEquals(Router.Mode.CHAT, Router.inApp("magandang umaga Jarvis", onPhone))
        assertEquals(Router.Mode.TEACH, Router.inApp("paano magluto ng adobo", onPhone))
        assertEquals(Router.Mode.CHAT, Router.inApp("saan ang pinakamalapit na ospital?", onPhone))
        assertEquals(Router.Mode.POINT, Router.inApp("ituro ang Play Store", onPhone))
        assertEquals(Router.Mode.POINT, Router.inApp("Saan ang Bluetooth?", onPhone))
        assertEquals(Router.Mode.POINT, Router.inApp("ano ito sa screen?", onPhone))
        assertEquals(Router.Mode.DO, Router.inApp("buksan ang YouTube at hanapin ang lofi", onPhone))
        assertEquals(Router.Mode.TEACH, Router.inApp("turuan mo ako mag-screenshot", onPhone))
    }

    /** The English examples and buttons in the chat do what they say. */
    @Test fun theChatsEnglishExamplesWork() {
        assertEquals(QuickCommand.Torch(true), QuickCommand.parse("Turn on the flashlight"))
        assertEquals(Notifications(false), QuickCommand.parse("Read my notifications"))
        assertEquals(QuickCommand.Switch(Toggle.DARK_MODE, true), QuickCommand.parse("Turn on dark mode"))
        assertEquals(QuickCommand.CloseAll, QuickCommand.parse("Close all apps"))
        assertEquals(QuickCommand.Call("mom"), QuickCommand.parse("Call Mom")) // contacts match without case
        val yt = QuickCommand.parse("Open YouTube and search lofi")
        assert(yt == QuickCommand.YouTube("lofi") || (yt == null && Router.inApp("Open YouTube and search lofi") { false } == Router.Mode.DO)) { "$yt" }
        assertNull(QuickCommand.parse("Show me the Play Store"))
        assertEquals(Router.Mode.POINT, Router.inApp("Show me the Play Store") { true })
        assertNull(QuickCommand.parse("What should I cook for dinner tonight?"))
        assertEquals(Router.Mode.CHAT, Router.inApp("What should I cook for dinner tonight?") { false })
        assertEquals(Router.Mode.TEACH, Router.inApp("teach me how to turn on hotspot") { true })
        assert(com.tuc6.core.tour.TourIntent.asksForTour("go through the screen one by one"))
        assertEquals(com.tuc6.core.tour.TourIntent.Command.PREVIOUS, com.tuc6.core.tour.TourIntent.command("back"))
        assertEquals(com.tuc6.core.tour.TourIntent.Command.REPEAT, com.tuc6.core.tour.TourIntent.command("again"))
    }

    @Test fun typingThroughTheShellIsQuotedAndAsciiOnly() {
        assertEquals("input text 'lofi%ship%shop'", ShellCommands.text("lofi hip hop"))
        assertEquals("input text 'it'\\''s%s\$HOME;%srm'", ShellCommands.text("it's \$HOME; rm"))
        assertNull(ShellCommands.text("ñ"))
        assertFailsWith<IllegalArgumentException> { ShellCommands.forceStop("com.x; reboot") }
        assertEquals("am force-stop com.zhiliaoapp.musically", ShellCommands.forceStop("com.zhiliaoapp.musically"))
    }

    @Test fun aUiDumpGivesNamedControlsInScreenPixels() {
        val xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">
            <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.android.settings" content-desc="" clickable="false" password="false" bounds="[0,0][1080,2400]">
            <node index="1" text="Wi-Fi &amp; network" class="android.widget.TextView" package="com.android.settings" content-desc="" clickable="true" password="false" bounds="[48,300][700,380]" />
            <node index="2" text="" class="android.widget.ImageButton" package="com.android.settings" content-desc="Search settings" clickable="true" password="false" bounds="[950,150][1050,250]" />
            <node index="3" text="" class="android.widget.EditText" package="com.android.settings" content-desc="" hint="PIN" password="true" clickable="true" bounds="[48,500][1000,600]" />
            </node></hierarchy>"""
        val (els, pkg) = UiDump.parse(xml, skipPackage = "com.tuc6.app")
        assertEquals("com.android.settings", pkg)
        assertEquals(listOf("Wi-Fi & network", "Search settings", "PIN"), els.map { it.text })
        assertEquals(652f, els[0].bounds.w)
        assertEquals(true, els[2].password && els[2].editable)
    }
}
