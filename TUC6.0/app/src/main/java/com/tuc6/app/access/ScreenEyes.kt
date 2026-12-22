package com.tuc6.app.access

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect as ARect
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.tuc6.core.agent.Direction
import com.tuc6.core.model.Rect
import com.tuc6.core.model.UiElement
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Seeing the screen without asking for screen recording: the accessibility tree (Android's UI
 * Automation, what Nus and TutorialOverlay read on Windows and bigarrow's AXWalker on macOS)
 * and the accessibility screenshot.
 */
object ScreenEyes {
    private const val MAX_NODES = 600

    /** Every node with a name, in screen pixels, numbered from 1. Interactive windows first-to-last. */
    fun elements(service: AccessibilityService): Pair<List<UiElement>, String> {
        val out = mutableListOf<UiElement>()
        var pkg = ""
        val roots = service.windows.mapNotNull { it.root }.ifEmpty { listOfNotNull(service.rootInActiveWindow) }
        for (root in roots) {
            if (pkg.isEmpty() && root.packageName?.toString() != service.packageName) pkg = root.packageName?.toString().orEmpty()
            if (root.packageName?.toString() == service.packageName) continue // our own bubble
            walk(root, out)
        }
        return out to pkg
    }

    /** The text of the app in front only (no keyboard, no bars): for reading it aloud. */
    fun page(service: AccessibilityService): List<UiElement> {
        val root = front(service) ?: return emptyList()
        return mutableListOf<UiElement>().also { walk(root, it) }
    }

    private fun front(service: AccessibilityService): AccessibilityNodeInfo? =
        service.rootInActiveWindow?.takeIf { it.packageName?.toString() != service.packageName }
            ?: service.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root }.firstOrNull { it.packageName?.toString() != service.packageName }

    /** The app in front. Touching one of TUC's own strips over an app does not put TUC in front. */
    fun frontApp(service: AccessibilityService): String {
        val active = service.rootInActiveWindow?.packageName?.toString()
        if (active != null && active != service.packageName) return active
        return service.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .firstNotNullOfOrNull { it.root?.packageName?.toString() }.orEmpty()
    }

    fun canScroll(service: AccessibilityService): Boolean = scroller(service, Direction.DOWN) != null

    /** One page further down, by the app's own scrolling (nothing is touched). False at the end. */
    fun scrollDown(service: AccessibilityService): Boolean {
        val (node, action) = scroller(service, Direction.DOWN) ?: return false
        return node.performAction(action)
    }

    /**
     * The biggest list or page of the app in front that can still go [d], and what to ask it. One
     * that also goes sideways is a row of tabs: turning it up or down would leave the page.
     */
    fun scroller(service: AccessibilityService, d: Direction): Pair<AccessibilityNodeInfo, Int>? {
        val plain = when (d) {
            Direction.DOWN -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
            Direction.UP -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP
            Direction.LEFT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
            Direction.RIGHT -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
        }
        val along = if (d == Direction.DOWN || d == Direction.RIGHT) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD
        val across = d == Direction.LEFT || d == Direction.RIGHT
        val sideways = setOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT, AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT)
        val upright = setOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN, AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP)
        var best: Pair<AccessibilityNodeInfo, Int>? = null
        var area = 0L
        var seen = 0
        fun look(n: AccessibilityNodeInfo) {
            if (++seen > MAX_NODES * 4 || !n.isVisibleToUser) return
            val can = n.actionList
            val kind = n.className?.toString().orEmpty()
            val flat = "Pager" in kind || "Horizontal" in kind || "SeekBar" in kind || can.any { it in sideways }
            val action = when {
                plain in can -> plain.id
                // "Forward" and "backward" do not say which way: a page goes down with them, a row of tabs goes right.
                along in can && can.none { it in upright } && "SeekBar" !in kind && flat == across -> along.id
                else -> null
            }
            if (action != null) {
                val r = ARect().also { n.getBoundsInScreen(it) }
                val a = r.width().toLong() * r.height()
                if (a > area) { area = a; best = n to action }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::look)
        }
        front(service)?.let(::look)
        return best
    }

    private fun walk(node: AccessibilityNodeInfo, out: MutableList<UiElement>) {
        if (out.size >= MAX_NODES || !node.isVisibleToUser) return
        val label = listOf(node.text, node.contentDescription, node.hintText, node.paneTitle)
            .firstOrNull { !it.isNullOrBlank() }?.toString()?.trim().orEmpty()
        val r = ARect().also { node.getBoundsInScreen(it) }
        if (label.isNotEmpty() && r.width() > 2 && r.height() > 2) {
            out += UiElement(
                id = out.size + 1,
                text = label,
                role = node.className?.toString()?.substringAfterLast('.') ?: "View",
                bounds = Rect(r.left.toFloat(), r.top.toFloat(), r.width().toFloat(), r.height().toFloat()),
                clickable = node.isClickable || node.parent?.isClickable == true,
                editable = node.isEditable,
                password = node.isPassword,
                packageName = node.packageName?.toString().orEmpty(),
            )
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, out) }
    }

    /** A software copy of the whole display (our own overlays should be hidden first). */
    suspend fun screenshot(service: AccessibilityService): Bitmap = try { shoot(service) } catch (e: TooSoon) {
        kotlinx.coroutines.delay(400) // Android allows about three a second
        shoot(service)
    }

    private class TooSoon : IllegalStateException("screenshots too close together")

    private suspend fun shoot(service: AccessibilityService): Bitmap = suspendCancellableCoroutine { cont ->
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                // Android calls this on the main thread: an error thrown here would end the whole service.
                val soft = runCatching {
                    result.hardwareBuffer.use { buffer ->
                        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        hw?.copy(Bitmap.Config.ARGB_8888, false).also { hw?.recycle() }
                    }
                }
                val picture = soft.getOrNull()
                if (picture != null) cont.resume(picture) else cont.resumeWithException(IllegalStateException("empty screenshot", soft.exceptionOrNull()))
            }
            override fun onFailure(errorCode: Int) {
                cont.resumeWithException(if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) TooSoon() else IllegalStateException("screenshot failed ($errorCode)"))
            }
        })
    }
}
