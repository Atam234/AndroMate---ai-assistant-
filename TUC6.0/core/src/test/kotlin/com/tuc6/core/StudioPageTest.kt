package com.tuc6.core

import com.tuc6.core.llm.StudioPage
import com.tuc6.core.llm.StudioPage.Item
import com.tuc6.core.llm.StudioPage.Step
import kotlin.test.Test
import kotlin.test.assertEquals

class StudioPageTest {
    private val bar = Item("aistudio.google.com")

    /** The key list as the user's phone showed it: two keys with copy, spend, usage and menu buttons. */
    private val list = listOf(
        Item("API keys | Google AI Studio"), bar, Item("API Keys"), Item("Create API key"), Item("All projects"),
        Item("…ORRg"), Item("Gemini API Key"), Item("content_copy"), Item("Billing"), Item("Usage"),
        Item("Project"), Item("Default Gemini Project"), Item("Copy project ID"),
        Item("…0FAg"), Item("Default Gemini API Key"), Item("Copy API key"),
    )

    @Test fun onTheListItCopiesAKey() {
        assertEquals(Step.Tap(7, "Copying your Gemini key…"), StudioPage.decide(list, mayTap = true))
        assertEquals(Step.Nothing, StudioPage.decide(list, mayTap = false))
    }

    @Test fun aKeyOnTheScreenIsTakenAsIs() {
        val key = "AIza" + "SyA1b2C3d4E5f6G7h8I9j0K-L_mNoPqRsTu"
        assertEquals(Step.Take(key), StudioPage.decide(list + Item(key), mayTap = false))
    }

    @Test fun withNoKeyItMakesOne() {
        val empty = listOf(bar, Item("API Keys"), Item("Create API key"), Item("No API keys yet"))
        assertEquals(Step.Tap(2, "Making your Gemini key…"), StudioPage.decide(empty, mayTap = true))
        val dialog = empty + listOf(Item("Create a new key"), Item("Name your key"), Item("Cancel"), Item("Create key"))
        assertEquals(Step.Tap(7, "Making your Gemini key…"), StudioPage.decide(dialog, mayTap = true))
        // A dialog that wants a project first: "Create key" is greyed out, so TUC points at it instead.
        val waiting = empty + listOf(Item("Choose an imported project"), Item("Create key", enabled = false))
        assertEquals(Step.Nothing, StudioPage.decide(waiting, mayTap = true))
        assertEquals(5, StudioPage.pointTarget(waiting))
    }

    @Test fun nothingOutsideAiStudio() {
        assertEquals(Step.Nothing, StudioPage.decide(listOf(Item("Copy link"), Item("Create API key")), mayTap = true))
        assertEquals(Step.Nothing, StudioPage.decide(listOf(bar, Item("Copy link"), Item("Copy project ID")), mayTap = true))
    }
}
