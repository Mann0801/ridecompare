package app.ridecompare

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val BG = Color.parseColor("#111214")
    private val CARD = Color.parseColor("#1C1D21")
    private val TEXT = Color.parseColor("#E8E8E8")
    private val SUB = Color.parseColor("#8E9096")
    private val GREEN = Color.parseColor("#8FD18F")
    private val main = Handler(Looper.getMainLooper())
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private lateinit var root: LinearLayout
    private lateinit var robotCard: LinearLayout
    private lateinit var input: EditText
    private lateinit var suggestions: LinearLayout
    private lateinit var shortcuts: LinearLayout
    private var pendingSave: String? = null   // "home" or "work" while you're picking one
    private lateinit var chips: LinearLayout
    private lateinit var compare: TextView
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private val enabled = mutableSetOf<String>()
    private var searchSeq = 0
    private val prefs by lazy { getSharedPreferences("rc", MODE_PRIVATE) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = BG; window.navigationBarColor = BG
        enabled += prefs.getStringSet("apps", RIDE_APPS.map { it.pkg }.toSet())!!

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(22), px(18), px(18)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(root) }
        setContentView(scroll)

        root.addView(text("RideCompare", 26f, TEXT, bold = true))
        root.addView(text("Cheapest ride across Uber, Ola, Rapido and Namma Yatri", 13f, SUB).apply { setPadding(0, px(2), 0, px(16)) })

        robotCard = card().apply {
            addView(text("Turn on the robot", 16f, TEXT, bold = true))
            addView(text("It opens each app, types your destination and reads the fares. It only runs when you tap Compare and never books anything.", 13f, SUB).apply { setPadding(0, px(4), 0, px(12)) })
            addView(button("Open settings", filled = true) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        }
        root.addView(robotCard)

        input = EditText(this).apply {
            hint = "Where to?"; setHintTextColor(SUB); setTextColor(TEXT); textSize = 17f; isSingleLine = true
            background = round(CARD, 18); setPadding(px(16), px(14), px(16), px(14))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable?) { onTyped(e?.toString() ?: "") }
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            })
        }
        root.addView(input, lp(top = 4))
        shortcuts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(shortcuts, lp(top = 10))
        suggestions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(suggestions)

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, lp(top = 12))

        compare = button("Compare", filled = true) { startCompare() }
        root.addView(compare, lp(top = 14))
        status = text("", 13f, SUB).apply { setPadding(px(4), px(10), px(4), 0) }
        root.addView(status)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results, lp(top = 6))

        Store.onChange = { render() }
        askLocation()
        showRecent()
        handleIntent(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handleIntent(i) }

    /** A place shared from Google Maps (or a geo: link): find it and compare straight away. */
    private fun handleIntent(i: Intent?) {
        if (i == null || i.getBooleanExtra("rc_done", false)) return
        val shared = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT)).distinct().joinToString("\n")
            Intent.ACTION_VIEW -> i.dataString?.takeIf { it.startsWith("geo:") }
            else -> null
        } ?: return
        i.putExtra("rc_done", true)
        status.text = "Finding the place…"
        Thread {
            val p = try { if (shared.startsWith("geo:")) Places.fromGeo(shared, Store.pickup) else Places.fromShare(shared, Store.pickup) } catch (_: Exception) { null }
            main.post {
                if (p == null) { status.text = ""; toast("Couldn't work out that place. Try searching for it.") }
                else { choose(p); main.postDelayed({ startCompare() }, 400) }
            }
        }.start()
    }

    override fun onResume() { super.onResume(); refreshLocation(); render() }

    // ------------------------------------------------------------------ destination

    private fun onTyped(q: String) {
        if (Store.dest != null && q == Store.dest!!.name) return
        Store.dest = null
        val seq = ++searchSeq
        if (q.trim().length < 3) { showRecent(); render(); return }
        main.postDelayed({
            if (seq != searchSeq) return@postDelayed
            Thread {
                val list = try { Places.search(q.trim(), Store.pickup) } catch (_: Exception) { null }
                main.post { if (seq == searchSeq) showSuggestions(list) }
            }.start()
        }, 350)
        render()
    }

    private fun showSuggestions(list: List<Place>?) {
        suggestions.removeAllViews()
        if (list == null) { suggestions.addView(text("Can't search right now: no internet?", 13f, SUB).apply { setPadding(px(6), px(10), 0, 0) }); return }
        list.forEach { p -> suggestions.addView(placeRow(p)) }
    }

    private fun showRecent() {
        suggestions.removeAllViews()
        val recent = loadRecent()
        if (recent.isEmpty()) return
        suggestions.addView(text("RECENT", 11f, SUB, bold = true).apply { setPadding(px(6), px(14), 0, px(2)); letterSpacing = 0.08f })
        recent.forEach { suggestions.addView(placeRow(it)) }
    }

    private fun placeRow(p: Place) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(6), px(10), px(6), px(10))
        addView(text(p.name, 15f, TEXT))
        if (p.detail.isNotEmpty()) addView(text(p.detail, 12f, SUB).apply { maxLines = 1 })
        setOnClickListener { choose(p) }
    }

    private fun choose(p: Place) {
        pendingSave?.let { key ->
            savePlace(key, p); pendingSave = null
            toast("Saved as ${key.replaceFirstChar { it.uppercase() }}")
        }
        Store.dest = p
        searchSeq++
        input.setText(p.name); input.setSelection(p.name.length)
        suggestions.removeAllViews()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        saveRecent(p); render()
    }

    // ------------------------------------------------------------------ Home and Work

    private fun savePlace(key: String, p: Place) =
        prefs.edit().putString("place_$key", JSONObject().put("n", p.name).put("d", p.detail).put("lat", p.lat).put("lon", p.lon).toString()).apply()

    private fun loadPlace(key: String): Place? = prefs.getString("place_$key", null)?.let {
        try { JSONObject(it).let { o -> Place(o.getString("n"), o.getString("d"), o.getDouble("lat"), o.getDouble("lon")) } } catch (_: Exception) { null }
    }

    private fun renderShortcuts() {
        shortcuts.removeAllViews()
        listOf("home" to "🏠 Home", "work" to "💼 Work").forEach { (key, label) ->
            val saved = loadPlace(key)
            val picking = pendingSave == key
            shortcuts.addView(TextView(this).apply {
                text = when { picking -> "Pick ${label.substringAfter(' ').lowercase()} below…"; saved != null -> label; else -> "＋ ${label.substringAfter(' ')}" }
                textSize = 14f; setTextColor(if (saved != null || picking) TEXT else SUB)
                background = round(CARD, 40).apply { if (picking) setStroke(px(1), GREEN) }
                setPadding(px(14), px(9), px(14), px(9))
                setOnClickListener {
                    if (saved != null) { choose(saved); startCompare() }
                    else {
                        pendingSave = if (picking) null else key
                        if (pendingSave != null) { input.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0) }
                        render()
                    }
                }
                setOnLongClickListener {
                    if (saved == null) return@setOnLongClickListener false
                    prefs.edit().remove("place_$key").apply(); toast("${label.substringAfter(' ')} removed: tap it to set it again"); render(); true
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
        }
    }

    private fun loadRecent(): List<Place> = try {
        val a = JSONArray(prefs.getString("recent", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Place(o.getString("n"), o.getString("d"), o.getDouble("lat"), o.getDouble("lon")) } }
    } catch (_: Exception) { emptyList() }

    private fun saveRecent(p: Place) {
        val list = (listOf(p) + loadRecent().filter { it.name != p.name }).take(5)
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("n", it.name).put("d", it.detail).put("lat", it.lat).put("lon", it.lon)) }
        prefs.edit().putString("recent", a.toString()).apply()
    }

    // ------------------------------------------------------------------ location (pickup = where you are)

    private fun askLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, g: IntArray) { refreshLocation() }

    private fun refreshLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { lm.isProviderEnabled(it) }
        providers.firstNotNullOfOrNull { lm.getLastKnownLocation(it) }?.let { Store.pickup = doubleArrayOf(it.latitude, it.longitude) }
        providers.firstOrNull()?.let { pr ->
            lm.getCurrentLocation(pr, null, mainExecutor) { l -> if (l != null) Store.pickup = doubleArrayOf(l.latitude, l.longitude) }
        }
    }

    // ------------------------------------------------------------------ compare

    private fun installed(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

    private fun startCompare() {
        val svc = RideService.instance
        if (svc == null) { toast("Turn on the robot first"); return }
        if (Store.dest == null) { toast("Pick a destination from the list"); return }
        val apps = RIDE_APPS.filter { it.pkg in enabled && installed(it.pkg) }
        if (apps.isEmpty()) { toast("None of the ride apps are installed"); return }
        refreshLocation()
        svc.start(apps)
    }

    private fun render() {
        robotCard.visibility = if (RideService.instance == null) View.VISIBLE else View.GONE
        renderShortcuts()

        chips.removeAllViews()
        RIDE_APPS.forEach { a ->
            val ok = installed(a.pkg); val on = a.pkg in enabled && ok
            chips.addView(TextView(this).apply {
                text = if (ok) a.name else "${a.name} · not installed"; textSize = 13f
                setTextColor(if (on) BG else SUB)
                background = round(if (on) a.color else CARD, 40)
                setPadding(px(14), px(8), px(14), px(8))
                setOnClickListener {
                    if (!ok) return@setOnClickListener
                    if (!enabled.remove(a.pkg)) enabled += a.pkg
                    prefs.edit().putStringSet("apps", enabled.toSet()).apply(); render()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
        }

        compare.text = if (Store.running) "Comparing · ${Store.progress}" else "Compare"
        compare.alpha = if (Store.running || Store.dest == null) 0.5f else 1f

        val res = synchronized(Store.results) { Store.results.toList() }
        val fares = res.flatMap { it.fares }.sortedBy { it.low }
        results.removeAllViews()
        if (fares.isNotEmpty()) {
            val best = fares.first()
            status.text = "Cheapest: ${best.app} ${best.type} at ₹${best.low}"
            fares.forEach { results.addView(fareRow(it, it === best)) }
        } else status.text = if (Store.running) "Opening the apps… keep the phone unlocked" else ""
        res.filter { it.status != "ok" && it.status != "waiting" && it.status != "checking…" }.forEach {
            results.addView(text("${it.app}: ${it.status}", 12f, SUB).apply { setPadding(px(4), px(8), 0, 0) })
        }
    }

    private fun fareRow(f: Fare, best: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = round(CARD, 16).apply { if (best) setStroke(px(2), GREEN) }
        setPadding(px(14), px(12), px(14), px(12))
        val color = RIDE_APPS.firstOrNull { it.pkg == f.pkg }?.color ?: SUB
        addView(View(context).apply { background = round(color, 10) }, LinearLayout.LayoutParams(px(10), px(10)).apply { marginEnd = px(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(f.type, 15f, TEXT, bold = true))
            addView(text(listOf(f.app, f.eta).filter { it.isNotEmpty() }.joinToString(" · "), 12f, SUB))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(if (f.high > f.low) "₹${f.low}–${f.high}" else "₹${f.low}", 18f, if (best) GREEN else TEXT, bold = true))
        setOnClickListener { packageManager.getLaunchIntentForPackage(f.pkg)?.let { startActivity(it) } }
    }.also { it.layoutParams = lp(top = 8) }

    // ------------------------------------------------------------------ tiny view helpers

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * dp }
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = round(CARD, 18); setPadding(px(16), px(16), px(16), px(16))
        layoutParams = lp(top = 0, bottom = 14)
    }
    private fun button(label: String, filled: Boolean, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 16f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) BG else TEXT); background = round(if (filled) GREEN else CARD, 40)
        setPadding(px(16), px(14), px(16), px(14)); setOnClickListener { click() }
    }
    private fun lp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top); bottomMargin = px(bottom) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
