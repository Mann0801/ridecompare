package app.ridecompare

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.io.File

/**
 * The robot. When you tap Compare it opens each ride app, enters the destination and reads the fares.
 * It does nothing otherwise, and it refuses to tap anything that books, requests or pays.
 */
class RideService : AccessibilityService() {
    companion object { @Volatile var instance: RideService? = null }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: TextView? = null

    override fun onServiceConnected() { instance = this; Store.onChange?.let { main.post(it) } }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { Store.cancel = true }

    // ------------------------------------------------------------------ the run

    fun start(apps: List<RideApp>) {
        if (Store.running) return
        Store.running = true; Store.cancel = false
        synchronized(Store.results) { Store.results.clear(); apps.forEach { Store.results += AppResult(it.name, it.pkg) } }
        changed(); showOverlay()
        Thread {
            try {
                apps.forEachIndexed { i, app ->
                    if (Store.cancel) return@forEachIndexed
                    Store.progress = "${app.name} · ${i + 1}/${apps.size}"; updateOverlay(); changed()
                    val r = Store.results[i]
                    r.status = "checking…"; changed()
                    r.status = try { runApp(app, r) } catch (e: Exception) { dump(app, "error"); "error: ${e.message}" }
                    changed()
                }
            } finally {
                Store.running = false; Store.progress = ""
                main.post { hideOverlay() }
                changed()
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }.start()
    }

    private fun runApp(app: RideApp, r: AppResult): String {
        val d = Store.dest ?: return "no destination"
        val launch = packageManager.getLaunchIntentForPackage(app.pkg) ?: return "not installed"

        // 1. open it, straight on the fare screen if the app supports links
        val link = app.link?.invoke(d, Store.pickup)
        var linked = false
        if (link != null) linked = try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: Exception) { false }
        if (!linked) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (!waitUntil(12000) { rootInActiveWindow?.packageName == app.pkg }) return "didn't open"
        sleep(2000)
        if (Store.cancel) return "stopped"

        if (linked) {
            val f = waitFares(app, 15000)
            if (f.isNotEmpty()) { r.fares += f; return "ok" }
        }

        // 2. otherwise type the destination like a person would
        if (!toSearch(app)) { dump(app, "search"); return "couldn't find the destination box" }
        if (!typeDestination(app, d)) { dump(app, "type"); return "couldn't pick the destination" }
        val f = waitFares(app, 25000)
        if (f.isEmpty()) { dump(app, "fares"); return "no fares found" }
        r.fares += f
        return "ok"
    }

    // ------------------------------------------------------------------ steps

    private val WHERE = Regex(
        """where to|where are you going|where would you like|search (for )?(a )?(destination|drop|place)|enter (your )?(destination|drop)|drop location|search drop|where do you want""",
        RegexOption.IGNORE_CASE
    )
    private val CONFIRM = Regex("""^(confirm( drop| destination| location| drop location)?|done|continue|proceed|select)$""", RegexOption.IGNORE_CASE)
    // never tap these, whatever happens
    private val BLOCK = Regex("""book|request|pay|order|schedule|confirm (ride|booking|auto|bike|cab|pickup)|start ride|call driver|sos|emergency|cancel""", RegexOption.IGNORE_CASE)
    private val NOT_SUGGESTION = Regex("""current location|your location|set (location )?on map|locate on map|choose on map|select on map|add (home|work|place)|saved|recent|search|powered by|clear|^home$|^work$""", RegexOption.IGNORE_CASE)

    /** Get to a screen with a "where to" box, backing out of an old fare screen if needed. */
    private fun toSearch(app: RideApp): Boolean {
        repeat(4) {
            if (find { WHERE.containsMatchIn(label(it)) } != null || find { it.isEditable && it.isVisibleToUser } != null) return true
            closePopups()
            if (find { WHERE.containsMatchIn(label(it)) } != null) return true
            performGlobalAction(GLOBAL_ACTION_BACK); sleep(1200)
            if (rootInActiveWindow?.packageName != app.pkg) {
                packageManager.getLaunchIntentForPackage(app.pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                waitUntil(8000) { rootInActiveWindow?.packageName == app.pkg }; sleep(1500)
            }
        }
        return find { WHERE.containsMatchIn(label(it)) } != null
    }

    private fun typeDestination(app: RideApp, d: Place): Boolean {
        val entry = find { WHERE.containsMatchIn(label(it)) }
        if (entry != null && !entry.isEditable) { tap(entry); sleep(1500) }
        val edits = findAll { it.isEditable && it.isVisibleToUser }
        val edit = edits.firstOrNull { WHERE.containsMatchIn(label(it)) || Regex("drop|destination|where", RegexOption.IGNORE_CASE).containsMatchIn(label(it)) }
            ?: edits.firstOrNull { it.isFocused } ?: edits.lastOrNull() ?: return false
        tap(edit); sleep(400)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, d.name) }
        if (!edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        sleep(2800)

        val er = Rect(); edit.getBoundsInScreen(er)
        val word = d.name.lowercase().split(" ", ",").firstOrNull { it.length >= 3 } ?: d.name.lowercase()
        val texts = findAll { n ->
            val t = n.text?.toString() ?: return@findAll false
            val r = Rect(); n.getBoundsInScreen(r)
            n.isVisibleToUser && !n.isEditable && r.top > er.bottom - 5 && t.isNotBlank() && !NOT_SUGGESTION.containsMatchIn(t)
        }.sortedBy { val r = Rect(); it.getBoundsInScreen(r); r.top }
        val pick = texts.firstOrNull { it.text.toString().lowercase().contains(word) } ?: texts.firstOrNull() ?: return false
        if (!tap(pick)) return false
        sleep(2000)
        return true
    }

    /** Wait for the fare list and read it. Taps "confirm drop"-type buttons if the app stops to ask. */
    private fun waitFares(app: RideApp, ms: Long): List<Fare> {
        val end = System.currentTimeMillis() + ms
        var last = emptyList<Fare>(); var steady = 0; var confirms = 0
        while (System.currentTimeMillis() < end && !Store.cancel) {
            val f = extractFares(collectItems(rootInActiveWindow), app)
            if (f.isNotEmpty() && f.map { it.type to it.low } == last.map { it.type to it.low }) { if (++steady >= 2) return f } else steady = 0
            last = f
            if (f.isEmpty() && confirms < 2) {
                find { CONFIRM.matches(label(it).trim()) && it.isVisibleToUser }?.let { tap(it); confirms++; sleep(1500) }
            }
            sleep(900)
        }
        return last
    }

    private fun closePopups() {
        find { Regex("""^(not now|skip|later|maybe later|no thanks|close|dismiss|got it|ok)$""", RegexOption.IGNORE_CASE).matches(label(it).trim()) }
            ?.let { tap(it); sleep(800) }
    }

    // ------------------------------------------------------------------ helpers

    private fun label(n: AccessibilityNodeInfo) =
        listOfNotNull(n.text, n.hintText, n.contentDescription).joinToString(" ").trim()

    private fun nodes(): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60 || out.size > 3000) return
            out += n; for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(rootInActiveWindow, 0)
        return out
    }
    private fun find(test: (AccessibilityNodeInfo) -> Boolean) = nodes().firstOrNull { it.isVisibleToUser && test(it) }
    private fun findAll(test: (AccessibilityNodeInfo) -> Boolean) = nodes().filter(test)

    /** Tap a node (or the nearest tappable thing around it), unless it looks like booking or paying. */
    private fun tap(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        val target = c ?: n
        if (BLOCK.containsMatchIn(label(target)) || BLOCK.containsMatchIn(label(n))) return false
        if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect(); n.getBoundsInScreen(r)
        val p = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null)
    }

    private fun waitUntil(ms: Long, test: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !Store.cancel) { if (test()) return true; sleep(300) }
        return false
    }
    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    private fun changed() { Store.onChange?.let { main.post(it) } }

    /** Saves what the screen looked like when a step failed, so the steps can be tuned for that app. */
    private fun dump(app: RideApp, step: String) {
        try {
            val sb = StringBuilder()
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 60) return
                val r = Rect(); n.getBoundsInScreen(r)
                sb.append("  ".repeat(depth)).append(n.className?.toString()?.substringAfterLast('.'))
                    .append(" id=").append(n.viewIdResourceName?.substringAfter('/'))
                    .append(" text=").append(n.text).append(" desc=").append(n.contentDescription).append(" hint=").append(n.hintText)
                    .append(if (n.isClickable) " CLICK" else "").append(if (n.isEditable) " EDIT" else "")
                    .append(if (n.isVisibleToUser) "" else " hidden").append(' ').append(r.toShortString()).append('\n')
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            walk(rootInActiveWindow, 0)
            File(filesDir, "dumps").apply { mkdirs() }.resolve("${app.name.replace(" ", "")}-$step.txt").writeText(sb.toString())
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ the little "comparing…" pill

    private fun showOverlay() = main.post {
        if (overlay != null) return@post
        val dp = resources.displayMetrics.density
        val v = TextView(this).apply {
            setTextColor(Color.parseColor("#111214")); textSize = 14f
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { setColor(Color.parseColor("#8FD18F")); cornerRadius = 40 * dp }
            setOnClickListener { Store.cancel = true; text = "Stopping…" }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (36 * dp).toInt() }
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(v, lp)
        overlay = v; updateOverlay()
    }
    private fun updateOverlay() = main.post { overlay?.text = "Comparing · ${Store.progress}   ✕" }
    private fun hideOverlay() {
        overlay?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }; overlay = null
    }
}
