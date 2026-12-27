package app.ridecompare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Your own fare history. Every time "Get exact prices" reads real fares, they're saved here with the
 * route's distance and time. Estimates then learn from them: each rate card gets a correction factor,
 * the median of (real fare ÷ what the card predicted) over your recent trips.
 */
object History {
    private const val KEEP = 400          // fares kept
    private const val RECENT = 15         // trips per ride type that count toward the correction
    const val MIN_TRIPS = 2               // trips before a ride type starts learning

    class Trip(val t: Long, val pkg: String, val type: String, val km: Double, val min: Int, val price: Int)

    /** How a rate card is corrected: estimate × factor, learned from `trips` of your trips. */
    class Learned(val factor: Double, val trips: Int)

    private var file: File? = null
    private var cache: List<Trip>? = null

    fun init(ctx: Context) { if (file == null) file = File(ctx.applicationContext.filesDir, "history.json") }

    @Synchronized fun all(): List<Trip> {
        cache?.let { return it }
        val f = file ?: return emptyList()
        val list = try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { a.getJSONObject(it).let { o ->
                Trip(o.getLong("t"), o.getString("pkg"), o.getString("type"), o.getDouble("km"), o.getInt("min"), o.getInt("p"))
            } }
        } catch (_: Exception) { emptyList() }
        cache = list
        return list
    }

    /** Saves the real fares one app showed for a route. */
    @Synchronized fun record(pkg: String, fares: List<Fare>, route: Route) {
        val now = System.currentTimeMillis()
        val list = (all() + fares.map { Trip(now, pkg, it.type, route.km, route.min, it.low) }).takeLast(KEEP)
        save(list)
    }

    @Synchronized fun clear() = save(emptyList())

    private fun save(list: List<Trip>) {
        cache = list
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("t", it.t).put("pkg", it.pkg).put("type", it.type).put("km", it.km).put("min", it.min).put("p", it.price)) }
        try { file?.writeText(a.toString()) } catch (_: Exception) {}
    }

    /** Number of separate checks (an app run on a route), for the note under the estimates. */
    fun checks(): Int = all().map { it.t to it.pkg }.distinct().size

    /**
     * Which rate card a fare the app showed belongs to, or null if it's something the cards don't cover.
     * The apps' names vary ("Bike Direct", "Bike Rated by Women", "Non-AC Cab", "Auto Priority").
     */
    fun cardFor(pkg: String, type: String): RateCard? {
        val t = type.lowercase()
        val want = when (pkg) {
            RAPIDO_PKG -> when {
                "scoot" in t -> "Scooty"
                "bike" in t -> "Bike"
                "auto" in t -> "Auto"
                "cab" in t && ("non" in t || "economy" in t) -> "Cab Economy"     // not Cab AC or Premium
                else -> null
            }
            NY_PKG -> when {
                "auto" in t -> "Auto"
                "cab" in t || "sedan" in t || "hatch" in t -> "Cab"
                else -> null
            }
            UBER_PKG -> RATE_CARDS.firstOrNull { it.pkg == pkg && it.type.equals(type, true) }?.type
            else -> null
        } ?: return null
        return RATE_CARDS.firstOrNull { it.pkg == pkg && it.type == want }
    }

    /** Correction per rate card ("pkg|type"), from your recent real fares. */
    fun learned(): Map<String, Learned> {
        val out = mutableMapOf<String, Learned>()
        all().filter { it.km > 0.3 }
            .groupBy { cardFor(it.pkg, it.type) }
            .forEach { (card, trips) ->
                if (card == null) return@forEach
                // several options can map to one card (Bike and Bike Direct): the cheapest per check counts
                val perCheck = trips.groupBy { it.t }.values.map { same -> same.minBy { it.price } }
                    .sortedBy { it.t }.takeLast(RECENT)
                if (perCheck.size < MIN_TRIPS) return@forEach
                val ratios = perCheck.map { tr ->
                    val at = Calendar.getInstance().apply { timeInMillis = tr.t }
                    tr.price / Estimate.raw(card, Route(tr.km, tr.min), at)
                }.sorted()
                val median = ratios[ratios.size / 2].coerceIn(0.5, 2.0)
                out["${card.pkg}|${card.type}"] = Learned(median, perCheck.size)
            }
        return out
    }
}
