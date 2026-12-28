package app.ridecompare

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val BG = Color.parseColor("#0F1012")
    private val CARD = Color.parseColor("#1A1B1F")
    private val CARD2 = Color.parseColor("#232429")
    private val LINE = Color.parseColor("#2C2D33")
    private val TEXT = Color.parseColor("#ECECEE")
    private val SUB = Color.parseColor("#8B8D94")
    private val ACCENT = Color.parseColor("#F5C542")   // used where no app colour applies

    /** Mix an app colour into the card colour: `amount` 0 = card, 1 = the colour itself. */
    private fun tint(c: Int, amount: Float) = ArgbEvaluator().evaluate(amount, CARD, c) as Int
    private fun appColor(pkg: String) = RIDE_APPS.firstOrNull { it.pkg == pkg }?.color ?: ACCENT
    private val main = Handler(Looper.getMainLooper())
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val ease = DecelerateInterpolator(2f)
    private val MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val BOLD = Typeface.create("sans-serif", Typeface.BOLD)

    private lateinit var scroll: ScrollView
    private lateinit var root: LinearLayout
    private lateinit var robotCard: LinearLayout
    private lateinit var input: EditText
    private lateinit var fromInput: EditText
    private var editingFrom = false            // which box the suggestions are for
    private var quiet = false                  // true while the app itself sets a box's text
    private lateinit var suggestions: LinearLayout
    private lateinit var shortcuts: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private lateinit var compare: TextView
    private lateinit var bottomBar: FrameLayout

    private var pendingSave: String? = null   // "home" or "work" while you're picking one
    private val enabled = mutableSetOf<String>()
    private var searchSeq = 0
    private var estimateSeq = 0
    private var wantExact = false
    private var category = "All"
    private var shownKey = ""                 // what the results list currently shows, so it only animates on real changes
    private val prefs by lazy { getSharedPreferences("rc", MODE_PRIVATE) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        History.init(this); Problems.init(this); Places.app = applicationContext
        window.statusBarColor = BG; window.navigationBarColor = BG
        enabled += prefs.getStringSet("apps", RIDE_APPS.map { it.pkg }.toSet())!!.filter { p -> RIDE_APPS.any { it.pkg == p } }
        if (enabled.isEmpty()) enabled += RIDE_APPS.map { it.pkg }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(20), px(28), px(20), px(28))
            layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING); setDuration(220) }
        }
        scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; clipToPadding = true; addView(root) }
        bottomBar = FrameLayout(this).apply {
            setBackgroundColor(BG); setPadding(px(20), px(10), px(20), px(14)); visibility = View.GONE
            elevation = px(8).toFloat()
        }
        val frame = FrameLayout(this).apply {
            setBackgroundColor(BG)
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(frame)
        frame.setOnApplyWindowInsetsListener { _, ins ->
            val top = ins.systemWindowInsetTop; val bottom = ins.systemWindowInsetBottom
            scroll.setPadding(0, top, 0, 0)
            bottomBar.setPadding(px(20), px(10), px(20), px(14) + bottom)
            root.setPadding(px(20), px(20), px(20), px(96) + bottom)
            ins
        }

        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply { setImageResource(R.drawable.logo) }, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
            addView(text("Rides", 30f, TEXT, BOLD).apply { letterSpacing = -0.02f })
        })
        root.addView(text("Uber · Rapido · Namma Yatri", 13f, SUB).apply { setPadding(0, px(2), 0, px(18)) })

        // pickup → destination, like a ride app
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = round(CARD, 22); setPadding(px(16), px(14), px(14), px(14))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, px(7), px(14), px(7))
                addView(View(context).apply { background = oval(BG).apply { setStroke(px(2), TEXT) } }, LinearLayout.LayoutParams(px(10), px(10)))
                addView(View(context).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(px(2), px(32)).apply { topMargin = px(4); bottomMargin = px(4) })
                addView(View(context).apply { background = round(TEXT, 2) }, LinearLayout.LayoutParams(px(8), px(8)))
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                fromInput = EditText(context).apply {
                    hint = "Pickup"; setHintTextColor(SUB); textSize = 15f; isSingleLine = true
                    typeface = MEDIUM; background = null; setPadding(0, px(2), 0, px(12))
                    setOnFocusChangeListener { _, has ->
                        if (has) { editingFrom = true; if (Store.from == null) setQuiet(this, ""); showPickupOptions() }
                        else showFrom()
                        render()
                    }
                    addTextChangedListener(watcher { onTypedFrom(it) })
                }
                addView(withClear(fromInput))
                addView(View(context).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, 1))
                input = EditText(context).apply {
                    hint = "Where to?"; setHintTextColor(SUB); setTextColor(TEXT); textSize = 17f; isSingleLine = true
                    typeface = MEDIUM; background = null; setPadding(0, px(12), 0, px(2))
                    setOnFocusChangeListener { _, has -> if (has) { editingFrom = false; if (text.isEmpty()) showRecent() }; render() }
                    addTextChangedListener(watcher { onTyped(it) })
                }
                addView(withClear(input))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })

        shortcuts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(shortcuts, lp(top = 12))
        suggestions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(suggestions, lp(top = 4))

        robotCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(CARD, 22); setPadding(px(18), px(18), px(18), px(18))
            addView(text("Switch on RideCompare for this check", 16f, TEXT, BOLD))
            addView(text("It opens each app, types your destination and reads the real fare, then switches itself off again so GPay and bank apps keep working. It never books anything.", 13f, SUB).apply { setPadding(0, px(6), 0, px(14)); setLineSpacing(0f, 1.15f) })
            addView(pill("Switch on", TEXT, BG) { askForRobot() })
        }
        root.addView(robotCard, lp(top = 14))

        status = text("", 13f, SUB).apply { setPadding(px(2), px(18), px(2), 0) }
        root.addView(status)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results, lp(top = 4))

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        compare = pill("Get exact prices", TEXT, BG) { wantExact = true; startCompare() }.apply { textSize = 16f; setPadding(px(18), px(15), px(18), px(15)) }

        Store.onChange = { render() }
        showFrom()
        askLocation()
        showRecent()
        handleIntent(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i); setIntent(i)
        // the robot was just switched on for a check: run it
        if (i.getBooleanExtra("rc_exact", false)) { wantExact = true; scroll.postDelayed({ if (RideService.instance != null && !Store.running) startCompare() }, 500); return }
        handleIntent(i)
    }
    override fun onResume() { super.onResume(); refreshLocation(); render() }


    /** A place shared from Google Maps (or a geo: link): find it and show the fares straight away. */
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
            val p = try { if (shared.startsWith("geo:")) Places.fromGeo(shared, Store.origin()) else Places.fromShare(shared, Store.origin()) } catch (_: Exception) { null }
            main.post {
                if (p == null) { status.text = ""; toast("Couldn't work out that place. Try searching for it.") }
                else { editingFrom = false; choose(p) }
            }
        }.start()
    }

    // ------------------------------------------------------------------ destination

    private fun onTyped(q: String) {
        if (quiet || (Store.dest != null && q == Store.dest!!.name)) return
        Store.dest = null; Store.route = null; Store.estimates = emptyList(); Store.estimateError = ""
        synchronized(Store.results) { if (!Store.running) Store.results.clear() }
        val seq = ++searchSeq
        if (q.trim().length < 2) { showRecent(); render(); return }
        showSuggestions(emptyList(), q = q.trim(), loading = true)
        main.postDelayed({
            if (seq != searchSeq) return@postDelayed
            Thread {
                val list = try { Places.search(q.trim(), Store.pickup) } catch (_: Exception) { null }
                main.post { if (seq == searchSeq && !editingFrom) showSuggestions(list, q = q.trim()) }
            }.start()
        }, 250)
        render()
    }

    // ------------------------------------------------------------------ pickup

    private fun onTypedFrom(q: String) {
        if (quiet) return
        val seq = ++searchSeq
        if (q.trim().length < 2) { showPickupOptions(); return }
        showSuggestions(emptyList(), withCurrent = true, q = q.trim(), loading = true)
        main.postDelayed({
            if (seq != searchSeq) return@postDelayed
            Thread {
                val list = try { Places.search(q.trim(), Store.pickup) } catch (_: Exception) { null }
                main.post { if (seq == searchSeq && editingFrom) showSuggestions(list, withCurrent = true, q = q.trim()) }
            }.start()
        }, 250)
    }

    /** Pickup box focused: "Current location" first, then recent places. */
    private fun showPickupOptions() {
        suggestions.removeAllViews()
        suggestions.addView(currentRow())
        val recent = loadRecent()
        if (recent.isNotEmpty()) {
            suggestions.addView(recentHeader { showPickupOptions() })
            recent.forEach { suggestions.addView(placeRow(it, "↺")) }
        }
    }

    private fun currentRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(px(4), px(10), px(4), px(10)); background = ripple(Color.TRANSPARENT, 14)
        addView(FrameLayout(context).apply {
            background = oval(CARD)
            addView(View(context).apply { background = oval(Color.TRANSPARENT).apply { setStroke(px(2), TEXT) } }, FrameLayout.LayoutParams(px(12), px(12), Gravity.CENTER))
        }, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(14) })
        addView(text("Current location", 15f, TEXT, MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
        if (Store.from == null) addView(text("✓", 15f, SUB))
        setOnClickListener { setFrom(null) }
    }

    private fun setFrom(p: Place?) {
        Store.from = p
        suggestions.removeAllViews()
        fromInput.clearFocus(); showFrom()
        val ime = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (Store.dest == null) { input.requestFocus(); ime.showSoftInput(input, 0) }
        else {
            ime.hideSoftInputFromWindow(fromInput.windowToken, 0)
            synchronized(Store.results) { if (!Store.running) Store.results.clear() }
            estimate()
        }
    }

    /** Show the chosen pickup, or "Current location" in grey. */
    private fun showFrom() {
        val p = Store.from
        setQuiet(fromInput, p?.name ?: "Current location")
        fromInput.setTextColor(if (p == null) SUB else TEXT)
    }

    /** "RECENT" with a Clear all button on the right. */
    private fun recentHeader(after: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(4), px(8), 0, 0)
        addView(label("RECENT"), LinearLayout.LayoutParams(0, -2, 1f))
        addView(text("Clear all", 13f, SUB, MEDIUM).apply {
            setPadding(px(12), px(8), px(4), px(8))
            setOnClickListener { prefs.edit().remove("recent").apply(); after(); toast("Recent places cleared") }
            press(this)
        })
    }

    /** A box with an × that empties it. Pickup goes back to Current location; destination starts a new search. */
    private fun withClear(e: EditText) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(e, LinearLayout.LayoutParams(0, -2, 1f))
        val x = text("✕", 12f, SUB, BOLD).apply {
            gravity = Gravity.CENTER; background = oval(CARD2); visibility = View.GONE
            contentDescription = if (e === fromInput) "Use current location" else "Clear destination"
            setOnClickListener {
                if (e === fromInput) { setFrom(null); return@setOnClickListener }
                e.setText(""); e.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(e, 0)
            }
            press(this)
        }
        addView(x, LinearLayout.LayoutParams(px(26), px(26)).apply { marginStart = px(8) })
        val sync = { x.visibility = if (e.text.isNotEmpty() && !(e === fromInput && Store.from == null && !e.hasFocus())) View.VISIBLE else View.GONE }
        e.addTextChangedListener(watcher { sync() })
        e.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> sync() }
    }

    private fun setQuiet(e: EditText, s: String) { quiet = true; e.setText(s); quiet = false; e.setTextColor(TEXT) }

    private fun watcher(f: (String) -> Unit) = object : TextWatcher {
        override fun afterTextChanged(e: Editable?) { f(e?.toString() ?: "") }
        override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
    }

    /** Home, Work and recent places whose name or area matches what's typed. */
    private fun savedMatches(q: String): List<Place> {
        val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val saved = listOfNotNull(loadPlace("home")?.copy(kind = "home"), loadPlace("work")?.copy(kind = "work")) + loadRecent()
        return saved.filter { p -> val t = (p.name + " " + p.detail).lowercase(); words.all { t.contains(it) } }
            .distinctBy { it.name.lowercase() }.take(3)
    }

    private fun showSuggestions(list: List<Place>?, withCurrent: Boolean = false, q: String = "", loading: Boolean = false) {
        val wasEmpty = suggestions.childCount == 0
        suggestions.removeAllViews()
        if (withCurrent) suggestions.addView(currentRow())
        val mine = if (q.isEmpty()) emptyList() else savedMatches(q)
        mine.forEach { suggestions.addView(placeRow(it, if (it.kind == "home" || it.kind == "work") ICON[it.kind]!! else "↺")) }
        val found = list.orEmpty().filter { r -> mine.none { it.name.equals(r.name, true) && Places.km(doubleArrayOf(it.lat, it.lon), r.lat, r.lon) < 0.4 } }
        found.forEach { p -> suggestions.addView(placeRow(p, ICON[p.kind] ?: "•")) }
        val note = when {
            loading -> "Searching…"
            list == null -> "Can't search right now: no internet?"
            found.isEmpty() && mine.isEmpty() -> "No places found. Try a nearby landmark or the area name."
            else -> null
        }
        note?.let { suggestions.addView(text(it, 13f, SUB).apply { setPadding(px(4), px(12), 0, px(4)) }) }
        // animate only the first time the list appears, not on every keystroke
        if (wasEmpty || !loading && list != null) for (i in 0 until suggestions.childCount) enter(suggestions.getChildAt(i), i, 14)
    }

    private fun showRecent() {
        suggestions.removeAllViews()
        val recent = loadRecent()
        if (recent.isEmpty()) return
        suggestions.addView(recentHeader { showRecent() })
        recent.forEach { suggestions.addView(placeRow(it, "↺")) }
    }

    private val ICON = mapOf("food" to "🍴", "shop" to "🛍", "study" to "🎓", "transit" to "🚇", "health" to "✚", "home" to "⌂", "work" to "▣", "area" to "◎")

    private fun placeRow(p: Place, icon: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(px(4), px(10), px(4), px(10)); background = ripple(Color.TRANSPARENT, 14)
        addView(text(icon, 15f, SUB).apply { gravity = Gravity.CENTER; background = oval(CARD) }, LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(14) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(p.name, 15f, TEXT, MEDIUM).apply { maxLines = 1 })
            if (p.detail.isNotEmpty()) addView(text(p.detail, 12f, SUB).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, px(1), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        p.km?.let { addView(text(if (it < 10) "%.1f km".format(it) else "${it.toInt()} km", 12f, SUB).apply { setPadding(px(10), 0, 0, 0) }) }
        setOnClickListener { choose(p) }
    }

    private fun choose(picked: Place) {
        val p = picked.copy(km = null, kind = "")
        pendingSave?.let { key ->
            savePlace(key, p); pendingSave = null
            toast("Saved as ${key.replaceFirstChar { it.uppercase() }}")
        }
        if (editingFrom && fromInput.hasFocus()) { saveRecent(p); setFrom(p); return }
        Store.dest = p
        searchSeq++
        setQuiet(input, p.name); input.setSelection(p.name.length); input.clearFocus()
        suggestions.removeAllViews()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        saveRecent(p)
        synchronized(Store.results) { if (!Store.running) Store.results.clear() }
        estimate()
    }

    private fun toTop() = scroll.post { scroll.smoothScrollTo(0, 0) }

    // ------------------------------------------------------------------ instant estimates

    private fun estimate() {
        val dest = Store.dest ?: return
        val from = Store.origin()
        val seq = ++estimateSeq
        Store.route = null; Store.estimates = emptyList(); Store.estimateError = ""
        if (from == null) { Store.estimateError = "Waiting for your location…"; render(); return }
        Store.estimating = true; render()
        Thread {
            val r = try { Estimate.route(from, dest) } catch (_: Exception) { null }
            main.post {
                if (seq != estimateSeq) return@post
                Store.estimating = false
                if (r == null) Store.estimateError = "Couldn't get the route: no internet?"
                else { Store.route = r; Store.estimates = Estimate.fares(r, enabled, learned = History.learned()) }
                render(); toTop()
            }
        }.start()
    }

    // ------------------------------------------------------------------ Home and Work

    private fun savePlace(key: String, p: Place) =
        prefs.edit().putString("place_$key", JSONObject().put("n", p.name).put("d", p.detail).put("lat", p.lat).put("lon", p.lon).toString()).apply()

    private fun loadPlace(key: String): Place? = prefs.getString("place_$key", null)?.let {
        try { JSONObject(it).let { o -> Place(o.getString("n"), o.getString("d"), o.getDouble("lat"), o.getDouble("lon")) } } catch (_: Exception) { null }
    }

    private fun renderShortcuts() {
        shortcuts.removeAllViews()
        listOf("home" to "Home", "work" to "Work").forEach { (key, name) ->
            val saved = loadPlace(key)
            val picking = pendingSave == key
            shortcuts.addView(TextView(this).apply {
                text = when { picking -> "Pick ${name.lowercase()} below…"; saved != null -> name; else -> "+ $name" }
                textSize = 14f; typeface = MEDIUM; setTextColor(if (saved != null || picking) TEXT else SUB)
                background = ripple(CARD, 40).also { if (picking) ((it.getDrawable(0)) as GradientDrawable).setStroke(px(1), TEXT) }
                setPadding(px(16), px(9), px(16), px(9))
                press(this)
                setOnClickListener {
                    if (saved != null) choose(saved)
                    else {
                        pendingSave = if (picking) null else key
                        if (pendingSave != null) { input.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0) }
                        render()
                    }
                }
                setOnLongClickListener {
                    if (saved == null) return@setOnLongClickListener false
                    prefs.edit().remove("place_$key").apply(); toast("$name removed: tap it to set it again"); render(); true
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
            lm.getCurrentLocation(pr, null, mainExecutor) { l ->
                if (l == null) return@getCurrentLocation
                val first = Store.pickup == null
                Store.pickup = doubleArrayOf(l.latitude, l.longitude)
                if (first && Store.dest != null && Store.route == null) estimate()
            }
        }
    }

    // ------------------------------------------------------------------ exact prices (robot)

    private fun installed(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

    /** Opens the switch for RideCompare's robot. It turns itself off after the check (bank apps block while it's on). */
    private fun askForRobot() {
        prefs.edit().putLong("exact_asked", System.currentTimeMillis()).apply()
        val me = android.content.ComponentName(this, RideService::class.java)
        val direct = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, me.flattenToString())
        try { startActivity(direct) } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", me.flattenToString())
                .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", me.flattenToString()) }))
        }
        toast("Switch on RideCompare: it comes back here and checks")
    }

    private fun startCompare() {
        val svc = RideService.instance
        if (Store.dest == null) { toast("Pick a destination first"); return }
        if (svc == null) { askForRobot(); render(); return }
        val apps = RIDE_APPS.filter { it.robot && it.pkg in enabled && installed(it.pkg) }
        if (apps.isEmpty()) { toast("Exact prices work for Rapido and Namma Yatri: turn one on"); return }
        refreshLocation()
        svc.start(apps)
    }

    // ------------------------------------------------------------------ results

    private fun kind(type: String) = when {
        Regex("bike|moto|scooty", RegexOption.IGNORE_CASE).containsMatchIn(type) -> "Bike"
        type.contains("auto", true) -> "Auto"
        else -> "Cab"
    }

    private fun render() {
        val showRobot = wantExact && RideService.instance == null
        if (showRobot != (robotCard.visibility == View.VISIBLE)) robotCard.visibility = if (showRobot) View.VISIBLE else View.GONE
        renderShortcuts()

        val res = synchronized(Store.results) { Store.results.toList() }
        val exact = res.flatMap { it.fares }.sortedBy { it.low }
        val exactMode = exact.isNotEmpty() || Store.running || res.isNotEmpty()
        // apps the robot can't read (Uber) keep their estimate next to the exact prices
        val fares = if (exactMode) (exact + Store.estimates.filter { e -> RIDE_APPS.any { it.pkg == e.pkg && !it.robot } }).sortedBy { it.low } else Store.estimates
        val r = Store.route

        status.text = when {
            Store.dest == null -> ""
            exactMode && Store.running -> "Checking ${Store.progress}… keep the phone unlocked"
            exactMode && exact.isEmpty() -> "Couldn't read exact prices"
            exactMode -> "Exact prices from Rapido and Namma Yatri · Uber is an estimate, tap it to see Uber's price"
            Store.estimating -> ""
            Store.estimateError.isNotEmpty() -> Store.estimateError
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE

        val wantBar = Store.dest != null && !exactMode && !Store.running && fares.isNotEmpty() && !input.hasFocus() && !fromInput.hasFocus()
        if (wantBar && compare.parent == null) bottomBar.addView(compare, FrameLayout.LayoutParams(-1, -2))
        if (wantBar != (bottomBar.visibility == View.VISIBLE)) {
            if (wantBar) { bottomBar.visibility = View.VISIBLE; bottomBar.translationY = px(80).toFloat(); bottomBar.animate().translationY(0f).setDuration(260).setInterpolator(ease).start() }
            else bottomBar.visibility = View.GONE
        }
        val key = listOf(Store.dest?.name, r?.km, exactMode, Store.estimating, fares.size, fares.firstOrNull()?.low, category, enabled.sorted(), res.map { it.status }).joinToString("|")
        if (key == shownKey) return
        val animate = shownKey.substringBefore('|') != key.substringBefore('|') || !exactMode
        shownKey = key
        results.removeAllViews()

        if (Store.dest == null) return
        if (Store.estimating && !exactMode) { repeat(4) { results.addView(skeleton(it == 0)) }; return }
        if (fares.isEmpty() && !exactMode) {
            if (r != null) results.addView(text("Turn on at least one app", 14f, SUB).apply { setPadding(px(4), px(16), 0, 0) })
            return
        }

        val views = mutableListOf<View>()
        if (fares.isNotEmpty()) {
            val best = fares.first()
            views += hero(best, r, best.exact)
            if (!exactMode) {
                chips.removeAllViews()
                listOf("All", "Bike", "Auto", "Cab").filter { c -> c == "All" || fares.any { kind(it.type) == c } }.forEach { c ->
                    chips.addView(tab(c, c == category) { category = c; render() })
                }
                (chips.parent as? ViewGroup)?.removeView(chips)
                views += HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips); overScrollMode = View.OVER_SCROLL_NEVER }
                views += HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(label("APPS").apply { setPadding(px(4), 0, px(4), 0) })
                        RIDE_APPS.forEach { a -> addView(appToggle(a)) }
                    })
                }
            }
            val shown = if (category == "All" || exactMode) fares else fares.filter { kind(it.type) == category }
            val cheapestOf = shown.groupBy { kind(it.type) }.mapValues { it.value.first() }
            if (!exactMode) views += label("ESTIMATED FARES").apply { setPadding(px(4), px(8), 0, 0) }
            shown.forEach { f -> views += fareRow(f, f === best, f !== best && cheapestOf[kind(f.type)] === f, !f.exact, f.low - best.low) }
        }
        res.filter { it.status !in listOf("ok", "waiting", "checking…", "trying again…") }.forEach { views += problemRow(it) }
        if (!Store.running) {
            if (exactMode) {
                views += pill("Back to estimates", CARD2, TEXT) {
                    synchronized(Store.results) { Store.results.clear() }
                    Store.route?.let { Store.estimates = Estimate.fares(it, enabled, learned = History.learned()) }
                    render()
                }
            } else {
                val learnedApps = fares.filter { it.learnedFrom > 0 }.map { it.app }.distinct()
                views += text(
                    if (learnedApps.isEmpty()) "Estimates from each app's rate card. Surge, tolls and offers aren't included. Each \"Get exact prices\" teaches them your real fares."
                    else "${learnedApps.joinToString(" and ")} estimates learned from your ${History.checks()} real price checks; the rest use rate cards. Surge and offers aren't included.",
                    12f, SUB).apply {
                    gravity = Gravity.CENTER; setPadding(px(12), px(10), px(12), 0); setLineSpacing(0f, 1.15f)
                    if (learnedApps.isNotEmpty()) setOnLongClickListener { forgetHistory(); true }
                }
            }
        }
        views.forEachIndexed { i, v ->
            results.addView(v, (v.layoutParams as? LinearLayout.LayoutParams) ?: lp(top = if (i == 0) 6 else 10))
            if (animate) enter(v, i, 26)
        }
    }

    /** The cheapest option, big. */
    private fun hero(f: Fare, r: Route?, exact: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(20), px(18), px(20), px(18))
        val c = appColor(f.pkg)
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(tint(c, 0.28f), tint(c, 0.06f))).apply { cornerRadius = 24 * dp; setStroke(px(1), tint(c, 0.4f)) }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(label("CHEAPEST").apply { setTextColor(c) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (r != null) addView(text("%.1f km · %d min".format(r.km, r.min), 12f, SUB, MEDIUM))
        })
        val price = text("", 40f, TEXT, BOLD).apply { letterSpacing = -0.02f; fontFeatureSettings = "tnum"; setPadding(0, px(6), 0, 0) }
        addView(price)
        countUp(price, f, exact)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(6), 0, 0)
            addView(badge(f.pkg, 22), LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
            addView(text(if (f.type.startsWith(f.app)) f.type else "${f.app} · ${f.type}", 15f, TEXT, MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("Open  ›", 14f, c, MEDIUM))
        })
        setOnClickListener { openApp(f.pkg) }
        press(this)
    }

    private fun countUp(v: TextView, f: Fare, exact: Boolean) {
        val prefix = if (exact) "" else "≈ "
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650; interpolator = ease
            addUpdateListener {
                val t = it.animatedValue as Float
                val lo = (f.low * t).toInt(); val hi = (f.high * t).toInt()
                v.text = if (f.high > f.low) "$prefix₹$lo–$hi" else "$prefix₹$lo"
            }
            start()
        }
    }

    private fun fareRow(f: Fare, best: Boolean, bestOfKind: Boolean, estimate: Boolean, more: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = ripple(CARD, 18).also { if (best) (it.getDrawable(0) as GradientDrawable).setStroke(px(1), tint(appColor(f.pkg), 0.45f)) }
        setPadding(px(14), px(14), px(16), px(14))
        addView(badge(f.pkg, 38), LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(14) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(f.type, 15f, TEXT, MEDIUM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            val k = kind(f.type).takeIf { !f.type.contains(it, true) && !(it == "Bike" && f.type.contains("Moto|Scooty".toRegex())) } ?: ""
            val learned = if (f.learnedFrom > 0) "from your trips" else ""
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(3), 0, 0)
                if (best || bestOfKind) addView(text(if (best) "Cheapest" else "Best ${kind(f.type).lowercase()}", 10f, appColor(f.pkg), MEDIUM).apply {
                    isSingleLine = true; background = round(tint(appColor(f.pkg), 0.18f), 20); setPadding(px(7), px(1), px(7), px(2))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(7) })
                addView(text(listOf(f.app, k, f.eta, learned).filter { it.isNotEmpty() }.joinToString(" · "), 12f, SUB).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val price = if (f.high > f.low) "₹${f.low}–${f.high}" else "₹${f.low}"
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(text(price, 16f, if (best) appColor(f.pkg) else TEXT, BOLD).apply { fontFeatureSettings = "tnum"; isSingleLine = true })
            if (!best && more > 0) addView(text("+₹$more", 11f, SUB, MEDIUM).apply { fontFeatureSettings = "tnum"; setPadding(0, px(1), 0, 0) })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(10) })
        setOnClickListener { openApp(f.pkg) }
        press(this)
    }

    /** An app the robot couldn't read: what happened, and a report to send so its steps can be fixed. */
    private fun problemRow(r: AppResult) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = round(CARD, 18); setPadding(px(14), px(12), px(10), px(12))
        addView(badge(r.pkg, 30), LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("${r.app} didn't work", 14f, TEXT, MEDIUM))
            addView(text(r.status.replaceFirstChar { it.uppercase() }, 12f, SUB).apply { setPadding(0, px(2), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val p = Problems.latest(r.app)
        if (p != null && !r.status.startsWith("stopped")) addView(text("Send report", 13f, TEXT, MEDIUM).apply {
            background = ripple(CARD2, 40); setPadding(px(12), px(7), px(12), px(7))
            setOnClickListener { sendReport(p) }
            press(this)
        })
    }

    private fun sendReport(p: Problems.Problem) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "RideCompare: ${p.app} problem")
            .putExtra(Intent.EXTRA_TEXT, Problems.report(this, p))
        startActivity(Intent.createChooser(send, "Send the ${p.app} report"))
    }

    private fun forgetHistory() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Forget your fare history?")
            .setMessage("Estimates go back to the rate cards. Your ${History.checks()} saved price checks are deleted.")
            .setPositiveButton("Forget") { _, _ ->
                History.clear()
                Store.route?.let { Store.estimates = Estimate.fares(it, enabled) }
                shownKey = ""; render(); toast("Fare history cleared")
            }
            .setNegativeButton("Keep", null).show()
    }

    /** Placeholder card that pulses while the route loads. */
    private fun skeleton(big: Boolean) = View(this).apply {
        background = round(CARD, if (big) 24 else 18)
        layoutParams = lp(top = if (big) 6 else 10).apply { height = px(if (big) 128 else 66) }
        ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.45f).apply {
            duration = 700; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
        }
    }

    private fun tab(name: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
        text = name; textSize = 13f; typeface = MEDIUM; isSingleLine = true
        setTextColor(if (on) BG else SUB)
        background = ripple(if (on) TEXT else CARD, 40)
        setPadding(px(15), px(8), px(15), px(8))
        setOnClickListener { click() }
        press(this)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(6) }
    }

    /** App filter: a small coloured dot that fades in or out. */
    private fun appToggle(a: RideApp) = TextView(this).apply {
        val on = a.pkg in enabled
        text = a.name; textSize = 13f; typeface = MEDIUM; gravity = Gravity.CENTER_VERTICAL; isSingleLine = true
        setTextColor(if (on) TEXT else SUB)
        val bg = GradientDrawable().apply { cornerRadius = 40 * dp; setColor(Color.TRANSPARENT); setStroke(px(1), if (on) a.color else LINE) }
        background = bg
        val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) a.color else LINE); setSize(px(7), px(7)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null); compoundDrawablePadding = px(7)
        alpha = if (installed(a.pkg)) 1f else 0.7f
        setPadding(px(12), px(7), px(14), px(7))
        press(this)
        setOnClickListener {
            if (!enabled.remove(a.pkg)) enabled += a.pkg
            if (enabled.isEmpty()) { enabled += a.pkg; toast("Keep at least one app"); return@setOnClickListener }
            prefs.edit().putStringSet("apps", enabled.toSet()).apply()
            val nowOn = a.pkg in enabled
            ValueAnimator.ofObject(ArgbEvaluator(), if (nowOn) LINE else a.color, if (nowOn) a.color else LINE).apply {
                duration = 180; addUpdateListener { v -> val c = v.animatedValue as Int; dot.setColor(c); bg.setStroke(px(1), c) }; start()
            }
            setTextColor(if (nowOn) TEXT else SUB)
            Store.route?.let { Store.estimates = Estimate.fares(it, enabled, learned = History.learned()) }
            main.postDelayed({ render() }, 160)
        }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(6) }
    }

    /** App mark: a rounded square in the app's colour with its initials. */
    private fun badge(pkg: String, size: Int) = TextView(this).apply {
        val a = RIDE_APPS.firstOrNull { it.pkg == pkg }
        text = when (a?.name) { "Namma Yatri" -> "NY"; null -> "?"; else -> a.name.take(1) }
        textSize = size * 0.36f; typeface = BOLD; gravity = Gravity.CENTER; setTextColor(BG)
        background = round(a?.color ?: SUB, (size * 0.3f).toInt())
    }

    /** Open the ride app on the fare screen when it supports a link, else just open it; Play Store if missing. */
    private fun openApp(pkg: String) {
        val app = RIDE_APPS.firstOrNull { it.pkg == pkg }
        if (!installed(pkg)) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))); return }
        val link = Store.dest?.let { d -> app?.link?.invoke(d, Store.from) }
        val i = link?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)).setPackage(pkg) }
        try { startActivity(i ?: packageManager.getLaunchIntentForPackage(pkg)!!) }
        catch (_: Exception) { packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } }
    }

    // ------------------------------------------------------------------ view helpers and motion

    /** Fade and slide in, one after another. */
    private fun enter(v: View, i: Int, rise: Int) {
        v.alpha = 0f; v.translationY = px(rise).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(i * 45L).setDuration(360).setInterpolator(ease).start()
    }

    /** Shrinks a little under your finger and springs back. */
    private fun press(v: View) = v.setOnTouchListener { view, e ->
        when (e.action) {
            MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setStartDelay(0).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                view.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(260).setInterpolator(OvershootInterpolator(2.5f)).start()
        }
        false
    }

    private fun text(s: String, size: Float, color: Int, face: Typeface? = null) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (face != null) typeface = face
    }
    private fun label(s: String) = text(s, 11f, SUB, MEDIUM).apply { letterSpacing = 0.1f }
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * dp }
    private fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    private fun ripple(color: Int, r: Int) = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#22FFFFFF")), round(color, r), round(Color.WHITE, r))
    private fun pill(label: String, bg: Int, fg: Int, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; gravity = Gravity.CENTER; typeface = MEDIUM
        setTextColor(fg); background = ripple(bg, 40)
        setPadding(px(16), px(14), px(16), px(14)); setOnClickListener { click() }
        press(this)
        layoutParams = lp(top = 16)
    }
    private fun lp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top); bottomMargin = px(bottom) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
