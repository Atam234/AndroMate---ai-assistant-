package com.tuc6.app.access

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect as ARect
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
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
                val buffer = result.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                hw?.recycle(); buffer.close()
                if (soft != null) cont.resume(soft) else cont.resumeWithException(IllegalStateException("empty screenshot"))
            }
            override fun onFailure(errorCode: Int) {
                cont.resumeWithException(if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) TooSoon() else IllegalStateException("screenshot failed ($errorCode)"))
            }
        })
    }
}
