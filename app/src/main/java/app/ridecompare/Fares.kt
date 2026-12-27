package app.ridecompare

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** One piece of visible text on screen, with where it is. */
data class Item(val text: String, val r: Rect)

private val PRICE = Regex("""₹\s?([\d,]+)(?:\.\d+)?(?:\s*[-–]\s*₹?\s?([\d,]+))?""")
private val ETA = Regex("""(\d{1,2})\s*min""", RegexOption.IGNORE_CASE)
// Money lines that are not a fare
private val NOT_FARE = Regex("""wallet|balance|cashback|\bsave|\boff\b|coupon|offer|\btip|cancel|discount|reward|credit|refer|earn|upto|up to|per km|/km""", RegexOption.IGNORE_CASE)
private val RIDE_WORDS = Regex(
    """\b(auto|bike|moto|cab|mini|sedan|prime|go|premier|xl|uberx|suv|hatchback|economy|comfort|electric|ev|share|pool|intercity|rental|parcel|priority|plus|lux|black|non[- ]?ac|ac)\b""",
    RegexOption.IGNORE_CASE
)
private val NOT_NAME = Regex("""₹|\d+\s*min|away|drop|pickup|faster|cheaper|recommended|seats?\b|^\d|%|pay|cash|upi|wallet|offer|best|selected|book""", RegexOption.IGNORE_CASE)

fun collectItems(root: AccessibilityNodeInfo?): List<Item> {
    val out = mutableListOf<Item>()
    fun walk(n: AccessibilityNodeInfo?, depth: Int) {
        if (n == null || depth > 60 || out.size > 2500) return
        if (n.isVisibleToUser) {
            val t = listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
            if (t.isNotEmpty()) { val r = Rect(); n.getBoundsInScreen(r); if (r.width() > 0 && r.height() > 0) out += Item(t, r) }
        }
        for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
    }
    walk(root, 0)
    return out
}

private fun nameLike(s: String) = s.length in 2..32 && s.any { it.isLetter() } && !NOT_NAME.containsMatchIn(s)

/** Reads ride options and their prices from whatever fare screen is showing. */
fun extractFares(items: List<Item>, app: RideApp): List<Fare> {
    val found = mutableMapOf<String, Fare>()
    for (p in items) {
        val lines = p.text.split("\n", ",", "·", "|").map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            val m = PRICE.find(line) ?: continue
            if (NOT_FARE.containsMatchIn(line)) continue
            val low = m.groupValues[1].replace(",", "").toIntOrNull() ?: continue
            val high = m.groupValues[2].replace(",", "").toIntOrNull() ?: low
            if (low !in 15..5000 || high < low) continue

            // the ride name: same node first (e.g. "Auto, ₹101, 3 min away"), then text on the same row to the left
            val h = p.r.height().coerceAtLeast(30)
            val row = items.filter { it !== p && it.r.centerY() in (p.r.top - h * 2)..(p.r.bottom + h * 2) && it.r.right <= p.r.right + 10 }
                .sortedWith(compareBy({ it.r.top }, { it.r.left }))
            val own = lines.filter { it != line && nameLike(it) }
            val near = row.flatMap { it.text.split("\n") }.map { it.trim() }.filter { nameLike(it) }
            val name = (own + near).firstOrNull { RIDE_WORDS.containsMatchIn(it) } ?: (own + near).firstOrNull() ?: "Ride"
            if (NOT_FARE.containsMatchIn(name)) continue
            val eta = (listOf(p.text) + row.map { it.text }).firstNotNullOfOrNull { ETA.find(it) }?.let { "${it.groupValues[1]} min" } ?: ""

            val key = name.lowercase()
            val old = found[key]
            // two prices for one ride is usually a struck-out old price next to the real one: keep the cheaper
            if (old == null || low < old.low) found[key] = Fare(app.name, app.pkg, name, low, high, eta.ifEmpty { old?.eta ?: "" })
        }
    }
    return found.values.sortedBy { it.low }
}
