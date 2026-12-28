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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

/**
 * The robot. When you tap Get exact prices it opens Rapido and Namma Yatri, enters the pickup and destination and reads the fares.
 * It does nothing otherwise, and it refuses to tap anything that books, requests or pays.
 */
class RideService : AccessibilityService() {
    companion object { @Volatile var instance: RideService? = null }

    private val main = Handler(Looper.getMainLooper())
    /** The only app the robot may touch right now. Taps, typing and swipes anywhere else are refused. */
    @Volatile private var target: String? = null
    private var overlay: TextView? = null

    /**
     * Banking apps (GPay, PhonePe…) refuse to work while any accessibility service is on, so the robot is only
     * switched on for a run: the app asks for it right before "Get exact prices" and it switches itself off after.
     */
    override fun onServiceConnected() {
        instance = this; History.init(this); Problems.init(this)
        val prefs = getSharedPreferences("rc", MODE_PRIVATE)
        val asked = prefs.getLong("exact_asked", 0L)
        prefs.edit().remove("exact_asked").apply()
        if (System.currentTimeMillis() - asked > 10 * 60_000L) { instance = null; disableSelf(); return }  // not asked for: stay off
        Store.onChange?.let { main.post(it) }
        // back to RideCompare, which starts the check
        startActivity(Intent(this, MainActivity::class.java).putExtra("rc_exact", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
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
                    if (r.status != "ok" && !r.status.startsWith("stopped")) Problems.note(app.name, r.status)
                    changed()
                }
            } finally {
                target = null
                Store.running = false; Store.progress = ""
                main.post { hideOverlay() }
                changed()
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                // switch off again so GPay and bank apps keep working
                main.postDelayed({ instance = null; disableSelf() }, 600)
            }
        }.start()
    }

    private fun runApp(app: RideApp, r: AppResult): String {
        val d = Store.dest ?: return "no destination"
        // A stray popup or a half-finished screen often trips the first go: start the app afresh and try once more.
        var result = ""
        for (attempt in 1..2) {
            if (Store.cancel) return "stopped"
            if (attempt == 2) { r.status = "trying again…"; changed() }
            if (!open(app)) return "didn't open"
            result = try { attempt(app, d) } catch (e: LeftApp) { return "stopped: ${app.name} closed or another app came up" }
            if (result == "ok" || result.startsWith("Rapido couldn't find your location")) break
        }
        if (result != "ok") return result
        r.fares += lastRead.map { it.copy(exact = true) }
        Store.route?.let { History.record(app.pkg, lastRead, it) }
        return "ok"
    }

    private var lastRead: List<Fare> = emptyList()

    private fun attempt(app: RideApp, d: Place): String {
        val steps = when (app.pkg) {
            RAPIDO_PKG -> rapido(app, d, Store.from)
            NY_PKG -> nammaYatri(app, d, Store.from)
            else -> "not supported"
        }
        if (steps != "ok") return steps
        lastRead = readFares(app)
        if (lastRead.isEmpty()) { dump(app, "fares"); return "no fares found" }
        return "ok"
    }

    // ------------------------------------------------------------------ Rapido
    // Home → "Where do you want to go?" → pickup box (pickup_text) and drop box (drop_text).
    // The boxes aren't real text fields, so text goes in through the keyboard connection.

    private fun rapido(app: RideApp, d: Place, from: Place?): String {
        val home = { find { label(it).contains("Where do you want to go", true) } }
        val boxes = { byId("drop_text") }
        if (!backUntil(app) { home() != null || boxes() != null }) { dump(app, "home"); return "couldn't find the search" }
        home()?.let { tap(it); waitUntil(6000) { boxes() != null } }
        if (boxes() == null) { dump(app, "search"); return "couldn't open the search" }

        if (from != null) {
            val pick = byId("pickup_text") ?: return "no pickup box"
            tap(pick); sleep(900)
            if (!type(pick, from.name)) { dump(app, "pickup-type"); return "couldn't type the pickup" }
            if (!pickSuggestion(from.name, below = pick)) { dump(app, "pickup"); return "couldn't pick the pickup" }
            // "Booking for someone else?" → no, it's for me
            if (waitUntil(3000) { byId("bfse_dismiss_btn") != null }) { byId("bfse_dismiss_btn")?.let { tap(it) }; sleep(1000) }
        }

        else {
            // started fresh, Rapido needs a moment to find where you are
            val located = { byId("pickup_text")?.let { label(it).startsWith("Pickup Location is", true) } == true }
            if (!waitUntil(15000) { located() }) { dump(app, "location"); return "Rapido couldn't find your location: is GPS on?" }
        }

        val drop = boxes() ?: return "no drop box"
        tap(drop); sleep(900)
        if (!type(drop, d.name)) { dump(app, "drop-type"); return "couldn't type the destination" }
        if (!pickSuggestion(d.name, below = drop)) { dump(app, "drop"); return "couldn't pick the destination" }
        return "ok"
    }

    // ------------------------------------------------------------------ Namma Yatri
    // Home → "Where are you going" → real text boxes ("Starting from?" and "Where are you going?") → maybe "Confirm Location".

    private fun nammaYatri(app: RideApp, d: Place, from: Place?): String {
        val home = { byId("home_where_are_you_going") }
        val destBox = { find { it.isEditable && label(it).contains("where are you going", true) } }
        if (!backUntil(app) { home() != null || destBox() != null }) { dump(app, "home"); return "couldn't find the search" }
        home()?.let { tap(it); waitUntil(6000) { destBox() != null } }
        if (destBox() == null) { dump(app, "search"); return "couldn't open the search" }

        if (from != null) {
            find { label(it).startsWith("Currently selected source", true) }?.let { tap(it) }
            val src = if (waitUntil(4000) { find { it.isEditable && label(it).contains("Starting from", true) } != null })
                find { it.isEditable && label(it).contains("Starting from", true) } else null
            if (src == null) { dump(app, "pickup-box"); return "no pickup box" }
            if (!type(src, from.name)) { dump(app, "pickup-type"); return "couldn't type the pickup" }
            if (!pickSuggestion(from.name, below = src)) { dump(app, "pickup"); return "couldn't pick the pickup" }
            waitUntil(4000) { destBox() != null }
        }

        val box = destBox() ?: return "no destination box"
        if (!type(box, d.name)) { dump(app, "drop-type"); return "couldn't type the destination" }
        if (!pickSuggestion(d.name, below = box)) { dump(app, "drop"); return "couldn't pick the destination" }
        // pickup far from where the phone is → "Confirm pick up location" (this only confirms the start point)
        if (waitUntil(5000) { byId("confirm_footer_src") != null || find { label(it).contains("Choose a ride", true) } != null }) {
            byId("confirm_footer_src")?.let { tap(it); sleep(1500) }
        }
        return "ok"
    }

    // ------------------------------------------------------------------ shared steps

    // never tap these, whatever happens ("Confirm Location" for a pickup point is fine; anything that books is not)
    private val BLOCK = Regex("""book|request|pay|order|schedule|confirm (ride|booking|auto|bike|cab)|confirm pickup(?! location)|choose uber|start ride|call driver|sos|emergency|cancel|bargain""", RegexOption.IGNORE_CASE)

    private val NOT_SUGGESTION = Regex("""current location|your location|on map|add (home|work|place|stop)|favourite|saved|recent|powered by|clear|^home$|^work$|^\d+(\.\d+)? ?k?m$|^item \d+ of""", RegexOption.IGNORE_CASE)

    /** Start the app fresh on its home screen (no leftover fare screens), and lock the robot to it. */
    private fun open(app: RideApp): Boolean {
        target = app.pkg
        val launch = packageManager.getLaunchIntentForPackage(app.pkg) ?: return false
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        if (!waitUntil(15000) { front() == app.pkg }) return false
        sleep(2500)
        return true
    }

    /** Thrown when the ride app isn't in front any more: the run for that app stops on the spot. */
    private class LeftApp : Exception()
    private fun ensureFront() { if (front() != target) { sleep(800); if (front() != target) throw LeftApp() } }

    /** Wait for the app's start screen, closing popups and ads. Presses back only while the ride app is in front. */
    private fun backUntil(app: RideApp, ready: () -> Boolean): Boolean {
        if (waitUntil(8000) { ready() }) return true
        repeat(3) {
            ensureFront()
            closePopups()
            if (waitUntil(2500) { ready() }) return true
            ensureFront()
            performGlobalAction(GLOBAL_ACTION_BACK); sleep(1300)
            if (front() != app.pkg) { if (!open(app)) throw LeftApp() }
            if (waitUntil(3000) { ready() }) return true
        }
        return ready()
    }

    /** Put text in a box: set it directly when it's a real text field, otherwise type through the keyboard connection. */
    private fun type(box: AccessibilityNodeInfo, text: String): Boolean {
        ensureFront()
        box.refresh()
        if (box.packageName?.toString() != target) return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (box.isEditable && box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { sleep(2500); return true }
        targetRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let {
            if (it.isEditable && it.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { sleep(2500); return true }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val ic = inputMethod?.currentInputConnection
            if (ic != null && front() == target) {
                ic.performContextMenuAction(android.R.id.selectAll)
                ic.commitText(text, 1, null)
                sleep(2500); return true
            }
        }
        return false
    }

    /** Tap the suggestion that best matches what was typed: exact name, then starts with it, then shares its first word. */
    private fun pickSuggestion(name: String, below: AccessibilityNodeInfo): Boolean {
        val br = Rect(); below.refresh(); below.getBoundsInScreen(br)
        val want = name.lowercase().trim()
        val word = want.split(" ", ",").firstOrNull { it.length >= 3 } ?: want
        fun score(t: String): Int { val s = t.lowercase().trim(); return when {
            s == want -> 4; s.startsWith(want) -> 3; want.startsWith(s) && s.length >= 4 -> 2; s.contains(word) -> 1; else -> 0 } }
        var best: AccessibilityNodeInfo? = null
        waitUntil(6000) {
            val texts = findAll { n ->
                val t = n.text?.toString() ?: return@findAll false
                val r = Rect(); n.getBoundsInScreen(r)
                n.isVisibleToUser && !n.isEditable && r.top > br.bottom + 20 && t.isNotBlank() && t.length < 90 && !NOT_SUGGESTION.containsMatchIn(t)
            }.sortedBy { val r = Rect(); it.getBoundsInScreen(r); r.top }
            best = texts.maxByOrNull { score(it.text.toString()) }?.takeIf { score(it.text.toString()) > 0 } ?: texts.firstOrNull()
            best != null
        }
        val pick = best ?: return false
        if (!tap(pick)) return false
        sleep(1800)
        return true
    }

    /** Wait for the fare list, then scroll through it, reading every option. */
    private fun readFares(app: RideApp): List<Fare> {
        val all = linkedMapOf<String, Fare>()
        fun add(list: List<Fare>) = list.forEach { f -> val k = f.type.lowercase(); if (all[k] == null || f.low < all[k]!!.low) all[k] = f }
        var last = emptyList<Fare>(); var steady = 0
        waitUntil(25000) {
            closeFarePopups()
            val f = extractFares(collectItems(targetRoot()), app)
            if (f.isNotEmpty() && f.map { it.type to it.low } == last.map { it.type to it.low }) steady++ else steady = 0
            last = f
            steady >= 1
        }
        add(last)
        if (all.isEmpty()) return emptyList()
        val dm = resources.displayMetrics
        // the list may start part-way down (cheapest options above): look up first, then down
        ensureFront()
        swipe(dm.widthPixels / 2f, dm.heightPixels * 0.55f, dm.widthPixels / 2f, dm.heightPixels * 0.85f)
        sleep(900)
        add(extractFares(collectItems(targetRoot()), app))
        repeat(3) {
            if (Store.cancel) return@repeat
            ensureFront()
            swipe(dm.widthPixels / 2f, dm.heightPixels * 0.78f, dm.widthPixels / 2f, dm.heightPixels * 0.45f)
            sleep(900)
            val before = all.size
            add(extractFares(collectItems(targetRoot()), app))
            if (all.size == before) return@repeat
        }
        return all.values.sortedBy { it.low }
    }

    private fun closeFarePopups() {
        find { Regex("""^(not now|skip|later|maybe later|no thanks|close|dismiss|got it|okay|ok)$""", RegexOption.IGNORE_CASE).matches(label(it).trim()) }
            ?.let { tap(it); sleep(700) }
    }

    private fun closePopups() = closeFarePopups()

    private fun byId(id: String) = find { it.viewIdResourceName?.endsWith("/$id") == true || it.viewIdResourceName == id }
    private fun front() = rootInActiveWindow?.packageName?.toString()
    /** The screen of the ride app being checked, or nothing if another app is in front. */
    private fun targetRoot() = rootInActiveWindow?.takeIf { it.packageName?.toString() == target }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (front() != target) return
        val p = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build(), null, null)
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
        val root = rootInActiveWindow
        if (root?.packageName?.toString() != target) return out
        walk(root, 0)
        return out
    }
    private fun find(test: (AccessibilityNodeInfo) -> Boolean) = nodes().firstOrNull { it.isVisibleToUser && test(it) }
    private fun findAll(test: (AccessibilityNodeInfo) -> Boolean) = nodes().filter(test)

    /** Tap a node (or the nearest tappable thing around it), unless it looks like booking or paying. */
    private fun tap(n: AccessibilityNodeInfo): Boolean {
        if (n.packageName?.toString() != target || front() != target) return false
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
            walk(targetRoot() ?: return, 0)
            Problems.save(app.name, step, sb.toString())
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
