package com.tuc6.app.head

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.tuc6.app.R
import com.tuc6.app.TucApp
import com.tuc6.app.access.TucAccessibilityService
import com.tuc6.app.agent.Privileged
import com.tuc6.app.brain.GeminiSetup
import com.tuc6.app.camera.CameraActivity
import com.tuc6.app.chat.ChatActivity
import com.tuc6.app.chat.ChatLog
import com.tuc6.app.wake.WakeService
import com.tuc6.core.agent.ShellCommands
import com.tuc6.core.model.Rect

/**
 * The chat head: a small bubble that floats over other apps, off until it is turned on. A tap opens
 * the conversation in a panel over the app in front, holding it speaks to Jarvis, dragging it onto
 * the cross turns it off. It floats by TUC's own right to draw over apps while TUC is on in
 * Accessibility, else by Android's "Display over other apps".
 *
 * It is never in the way: gone while TUC taps or scrolls for you, during Live, in TUC's own pictures
 * of the screen, on the lock screen and over TUC's own chat and camera; and it moves off whatever an
 * arrow points at. Everything here runs on the main thread, and no error in it may end the app:
 * Android would turn TUC off in Accessibility.
 */
class Head(private val app: TucApp) : ChatLog.Listener, ChatLog.Place, Application.ActivityLifecycleCallbacks {
    /** What it floats by. [owner]: the service whose windows these are, or null for the app's own. */
    class Host(val ctx: Context, val wm: WindowManager, val type: Int, val owner: Any?)

    private val s get() = app.settings
    private val log get() = app.chat
    private val main = Handler(Looper.getMainLooper())
    private var host: Host? = null
    private var orb: HeadOrb? = null
    private var panel: HeadPanel? = null
    private var following = false
    /** TUC's own screens that are up, which the bubble does not lie over. */
    private val fronts = HashSet<Activity>()
    private var away = 0
    private var targets: List<Rect> = emptyList()
    /** An answer came that nobody has seen in the chat yet. */
    var unread = false
        private set

    val on: Boolean get() = s.headOn
    /** On, but Android does not let it float yet. */
    val lacks: Boolean get() = on && !granting && TucAccessibilityService.instance == null && !Settings.canDrawOverlays(app)
    /** Shizuku or root is just allowing it. */
    @Volatile private var granting = false
    /** The kind of window it floats in now. */
    val windowType: Int? get() = host?.type

    // ---- on and off --------------------------------------------------------------------------------------

    /** Turns it on or off and says how that went. When it [lacks] the permission, the caller opens [permission]. */
    fun turn(on: Boolean): String {
        s.headOn = on
        if (!on) unread = false
        if (lacks && Privileged.ready()) {
            // With Shizuku or root nobody needs to look for the switch.
            granting = true
            Thread {
                val end = System.currentTimeMillis() + 2_000
                if (Privileged.tryRun(ShellCommands.allowOverlay(app.packageName))) while (!Settings.canDrawOverlays(app) && System.currentTimeMillis() < end) Thread.sleep(100)
                granting = false
                refresh()
                if (lacks) safely { app.startActivity(permission()) }
            }.start()
            return ON
        }
        refresh()
        return when {
            !on -> "The chat bubble is off."
            lacks -> "To let the bubble float over your apps, turn on \"Display over other apps\" for TUC6.0."
            else -> ON
        }
    }

    /** The page of Android's settings where floating is allowed. */
    fun permission(): Intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Brings the screen in line with what is wanted and allowed now. Safe to call any time, from any thread. */
    fun refresh() = safely {
        val svc = TucAccessibilityService.instance
        val can = on && (svc != null || Settings.canDrawOverlays(app))
        // TUC was turned on or off in Accessibility: what floats by the old right goes, and comes back by the new one.
        if (host != null && (!can || host?.owner !== svc)) { down(); host = null }
        follow(can)
        watch(on && !can)
        if (!can) return@safely
        val h = host ?: floatBy(svc).also { host = it }
        val hidden = locked() || fronts.isNotEmpty()
        if (hidden && panel != null) shut()
        // Working by itself, TUC taps and swipes: what lies on the screen would catch that. Live has its own strip.
        val busy = log.state == ChatLog.State.ACTING || log.state == ChatLog.State.LIVE || log.live
        if (!hidden && !busy && panel == null) {
            val o = orb ?: HeadOrb(h, this).also { orb = it; it.up(room(h.wm), s.headSpot) }
            o.show(log.state, log.level, unread)
            o.keepClear(targets)
            o.away(away > 0)
        } else { orb?.gone(); orb = null }
    }

    /** Waits for the switch in Android's settings: the bubble comes up as soon as it is allowed, wherever you are then. */
    private fun watch(want: Boolean) {
        val ops = app.getSystemService(AppOpsManager::class.java)
        if (want && allowed == null) allowed = AppOpsManager.OnOpChangedListener { _, _ -> refresh(); main.postDelayed({ refresh() }, 600) }
            .also { ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, app.packageName, it) }
        else if (!want) { allowed?.let { ops.stopWatchingMode(it) }; allowed = null }
    }
    private var allowed: AppOpsManager.OnOpChangedListener? = null

    private fun floatBy(svc: TucAccessibilityService?): Host {
        val type = if (svc != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val base: Context = svc ?: runCatching {
            app.createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)).createWindowContext(type, null)
        }.getOrDefault(app)
        return Host(ContextThemeWrapper(base, R.style.Theme_TUC), base.getSystemService(WindowManager::class.java), type, svc)
    }

    private fun locked() = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked || !app.getSystemService(PowerManager::class.java).isInteractive

    private fun down() { shut(); orb?.gone(); orb = null }

    // ---- the panel -----------------------------------------------------------------------------------------

    /** Opens the conversation over the app in front. False when the bubble is off or cannot be here. */
    fun expand(): Boolean {
        var done = false
        safely(now = true) {
            refresh()
            val h = host ?: return@safely
            if (locked() || fronts.isNotEmpty()) return@safely
            if (panel == null) {
                orb?.gone(); orb = null
                unread = false
                val p = HeadPanel(h, this)
                p.open(room(h.wm), s.headSpot.right)
                panel = p
                log.attach(this)
                GeminiSetup.warm(s)
            }
            done = true
        }
        return done
    }

    val isOpen: Boolean get() = panel != null

    /** Back to the bubble. */
    fun collapse() = safely { shut(); refresh() }

    private fun shut() { val p = panel ?: return; panel = null; log.detach(this); p.close() }

    /** The same conversation on the app's own screen. */
    fun toScreen() = safely { shut(); app.startActivity(ChatActivity.intent(app)) }

    override val floating get() = true
    override fun stepAside() = collapse()

    /** The bubble was held, or the panel's microphone tapped. */
    fun talk() = safely {
        val hears = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // Without Accessibility an app in the background hears nothing, unless its listening notification is up.
        if (hears && (TucAccessibilityService.instance != null || WakeService.running)) app.jarvis.listen()
        else { log.talkFirst = true; toScreen() }
    }

    /** Dragged to a new place. */
    internal fun movedTo(spot: com.tuc6.core.snap.HeadSpot) { s.headSpot = spot }

    /** The size of the screen or its direction changed. */
    fun turned() = safely {
        val h = host ?: return@safely
        val r = room(h.wm)
        orb?.place(r); panel?.place(r)
    }

    // ---- staying out of the way --------------------------------------------------------------------------------

    /** Not in the picture TUC takes of the screen. Each true is followed by a false. */
    fun away(hide: Boolean) { away = (away + if (hide) 1 else -1).coerceAtLeast(0); safely { orb?.away(away > 0) } }

    /** What is pointed at now (screen pixels); empty for nothing. */
    fun keepClear(targets: List<Rect>) { if (targets != this.targets) { this.targets = targets; safely { orb?.keepClear(targets) } } }

    override fun onActivityStarted(a: Activity) { if (a is ChatActivity || a is CameraActivity) fronts += a; refresh() }
    override fun onActivityStopped(a: Activity) { if (fronts.remove(a)) refresh() }
    override fun onActivityDestroyed(a: Activity) { if (fronts.remove(a)) refresh() }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

    /** Locking the phone puts it away at once, and Home folds the panel. */
    private val phone = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) safely { down() } else if (i?.action == HOME_PRESSED) { if (panel != null) collapse() } else refresh()
        }
    }

    // ---- the conversation ------------------------------------------------------------------------------------------

    private fun follow(want: Boolean) {
        if (want == following) return
        following = want
        if (!want) { log.unlisten(this); runCatching { app.unregisterReceiver(phone) }; return }
        log.listen(this)
        val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT); addAction(HOME_PRESSED) }
        ContextCompat.registerReceiver(app, phone, f, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private var known: Pair<ChatLog.State, Boolean>? = null

    override fun onState() {
        val now = log.state to log.live
        if (now != known) { known = now; refresh() } else safely { orb?.show(log.state, log.level, unread) } // only louder or softer
        safely { panel?.onState() }
        // Without Accessibility there is no caption on the screen: the bubble says what it hears.
        if (host?.owner == null && log.state == ChatLog.State.LISTENING) safely { orb?.say(log.heard.ifBlank { "Listening…" }) }
    }

    override fun onChat(m: ChatLog.Msg?) {
        safely { panel?.onChat(m) }
        if (m == null || m.who != ChatLog.Who.TUC || log.isOpen || m.text.startsWith("⟳")) return
        if (!unread) { unread = true; refresh() }
        if (host?.owner == null) safely { orb?.say(m.plain) }
    }

    // ---- small things --------------------------------------------------------------------------------------------------

    /** On the main thread, now when already there. An error is kept for the settings page and goes no further. */
    private fun safely(now: Boolean = false, block: () -> Unit) {
        val run = Runnable { runCatching(block).onFailure { Log.e("TUC-head", "chat head", it); app.recordError(it) } }
        if (now || Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    companion object {
        private const val ON = "The chat bubble is on: tap it to chat, hold it to talk."
        @Suppress("DEPRECATION")
        private const val HOME_PRESSED = Intent.ACTION_CLOSE_SYSTEM_DIALOGS

        /** The screen without the bars at its edges. */
        internal fun room(wm: WindowManager): Rect {
            val m = wm.maximumWindowMetrics
            val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val all = m.bounds.takeIf { !it.isEmpty } ?: android.content.res.Resources.getSystem().displayMetrics.let { android.graphics.Rect(0, 0, it.widthPixels, it.heightPixels) }
            return Rect(i.left.toFloat(), i.top.toFloat(), (all.width() - i.left - i.right).toFloat(), (all.height() - i.top - i.bottom).toFloat())
        }

        /** A window placed by its top left corner on the whole screen, bars included. */
        @SuppressLint("RtlHardcoded")
        internal fun window(type: Int, w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h, type,
            flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
    }
}
