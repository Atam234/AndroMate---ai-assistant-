package com.tuc6.core.llm

/**
 * What TUC does on a Google AI Studio page while "Sign in with Google" waits for the key, decided
 * from the page's controls alone (so it is tested without a phone). Only an AI Studio page counts.
 */
object StudioPage {
    data class Item(val label: String, val enabled: Boolean = true)

    sealed interface Step {
        /** The key is on the screen: take it. */
        data class Take(val key: String) : Step
        /** Tap this control: a key's copy button, "Create API key" or the dialog's "Create key". */
        data class Tap(val index: Int, val why: String) : Step
        /** Not on AI Studio, or nothing to do (yet). */
        data object Nothing : Step
    }

    fun isStudio(items: List<Item>) = items.any { "aistudio.google.com" in it.label || "google ai studio" in it.label.lowercase() }

    /** [mayTap] false: only a key on the screen is taken (TUC tapped a moment ago). */
    fun decide(items: List<Item>, mayTap: Boolean): Step {
        if (!isStudio(items)) return Step.Nothing
        items.firstNotNullOfOrNull { GeminiModels.findKey(it.label) }?.let { return Step.Take(it) }
        if (!mayTap) return Step.Nothing
        items.indexOfFirst { isCopy(it.label) }.takeIf { it >= 0 }?.let { return Step.Tap(it, "Copying your Gemini key…") }
        createButton(items)?.let { return Step.Tap(it, "Making your Gemini key…") }
        return Step.Nothing
    }

    /**
     * "Create key" in the dialog when it can be pressed, else "Create API key" on the page. Null while
     * the dialog's "Create key" is greyed out (it wants a choice from the user first).
     */
    fun createButton(items: List<Item>): Int? {
        val dialog = items.indexOfFirst { it.label.trim().equals("Create key", ignoreCase = true) }
        if (dialog >= 0) return dialog.takeIf { items[it].enabled }
        return items.indexOfFirst { it.label.trim().equals("Create API key", ignoreCase = true) }.takeIf { it >= 0 }
    }

    /** Where the arrow goes when TUC cannot press on: the dialog's button, else the page's. */
    fun pointTarget(items: List<Item>): Int? =
        items.indexOfFirst { it.label.trim().equals("Create key", ignoreCase = true) }.takeIf { it >= 0 }
            ?: items.indexOfFirst { it.label.trim().equals("Create API key", ignoreCase = true) }.takeIf { it >= 0 }

    /** A key's copy button ("Copy API key", or the copy icon's own name), not "copy link" or a project id. */
    private fun isCopy(label: String): Boolean {
        val l = label.lowercase()
        return "copy" in l && listOf("link", "project", "code", "url", "curl", "copyright").none { it in l }
    }
}
