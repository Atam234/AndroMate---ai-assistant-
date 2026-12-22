package com.tuc6.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect as ARect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.tuc
import com.tuc6.core.llm.StudioPage

/**
 * "Sign in with Google", finished by TUC itself: while the sign-in waits for the Gemini key and
 * Google AI Studio is on the screen, TUC reads a key shown on the screen straight off it; otherwise
 * taps the copy button of a key on the list and goes back to TUC (Android lets only the app in front
 * read the clipboard); with no key yet, taps "Create API key" and then "Create key"; and points at
 * the button with the HUD arrow when it cannot press on ([StudioPage] decides).
 *
 * It works only while the user's own sign-in is waiting (at most 30 minutes), only on a page from
 * aistudio.google.com, and keeps nothing but a text shaped like a Gemini key. It never types.
 */
class KeyCatcher(private val svc: TucAccessibilityService) {
    private var lastLook = 0L
    private var lastTap = 0L
    private var taps = 0
    private var signIn = 0L
    private var pointed = 0L

    fun onEvent(event: AccessibilityEvent) {
        val s = svc.tuc.settings
        val since = s.googleSignInAt
        val now = System.currentTimeMillis()
        if (since == 0L || now - since > WAIT_MS) return
        if (since != signIn) { signIn = since; taps = 0; lastTap = 0; pointed = 0 } // a new sign-in starts fresh
        if (event.packageName?.toString() == svc.packageName || now - lastLook < LOOK_MS) return
        lastLook = now
        val root = svc.rootInActiveWindow ?: return
        val nodes = ArrayList<AccessibilityNodeInfo>(256).also { collect(root, it) }
        val items = nodes.map { StudioPage.Item(label(it), it.isEnabled) }
        when (val step = StudioPage.decide(items, mayTap = now - lastTap > TAP_MS && taps < MAX_TAPS)) {
            is StudioPage.Step.Take -> if (s.googleCaughtKey != step.key) { s.googleCaughtKey = step.key; backToTuc(0) }
            is StudioPage.Step.Tap -> if (tap(nodes[step.index])) {
                lastTap = now; taps++
                svc.status("TUC ▸ SIGN IN", step.why)
                if (step.why.startsWith("Copying")) backToTuc(BACK_MS)
            } else point(nodes, items, now)
            StudioPage.Step.Nothing -> if (StudioPage.isStudio(items) && now - lastTap > TAP_MS) point(nodes, items, now)
        }
    }

    /** What TUC cannot press gets the arrow. */
    private fun point(nodes: List<AccessibilityNodeInfo>, items: List<StudioPage.Item>, now: Long) {
        if (now - pointed < POINT_MS) return
        val i = StudioPage.pointTarget(items) ?: return
        val b = ARect().also { nodes[i].getBoundsInScreen(it) }
        if (b.isEmpty) return
        pointed = now
        svc.pointForSignIn(b, if (items[i].enabled) "Tap here to make your Gemini key" else "Pick a project above, then tap Create key")
    }

    /** ACTION_CLICK on the control (or the clickable box around it), else a touch on its middle. */
    private fun tap(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        repeat(4) {
            val node = c ?: return@repeat
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            c = node.parent
        }
        val b = ARect().also { n.getBoundsInScreen(it) }
        if (b.isEmpty) return false
        val path = Path().apply { moveTo(b.exactCenterX(), b.exactCenterY()) }
        return svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
    }

    /** TUC to the front, where it reads the key (from Settings.googleCaughtKey or the clipboard). */
    private fun backToTuc(delayMs: Long) {
        val from = svc.tuc.settings.googleFrom.ifBlank { ChatActivity::class.java.name }
        svc.later(delayMs) {
            runCatching {
                svc.startActivity(Intent().setClassName(svc, from).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }.onFailure { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        }
    }

    private fun label(n: AccessibilityNodeInfo) = listOfNotNull(n.text, n.contentDescription, n.hintText).joinToString(" ")

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (out.size >= MAX_NODES) return
        out += n
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out) }
    }

    private companion object {
        const val WAIT_MS = 30 * 60_000L
        const val LOOK_MS = 600L
        const val TAP_MS = 6000L
        const val MAX_TAPS = 4
        const val POINT_MS = 12_000L
        const val BACK_MS = 1200L
        const val MAX_NODES = 2500
    }
}
