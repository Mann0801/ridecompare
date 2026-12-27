package app.ridecompare

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Place search with OpenStreetMap data (Photon): free, no key. Results near you come first. */
object Places {
    private val BLR = doubleArrayOf(12.9716, 77.5946)
    private const val SPAN = 0.4                                  // ≈ 45 km each way: the whole city, nothing in Ranchi

    /** Kinds of place that are rarely what you mean when other matches exist. */
    private val MINOR = setOf("bus_stop", "parking", "parking_entrance", "alcohol", "atm", "toilets", "proposed", "platform", "entrance", "bench", "waste_basket")

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "RideCompare/0.2")
        c.connectTimeout = 6000; c.readTimeout = 6000
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    fun km(a: DoubleArray, lat: Double, lon: Double): Double {
        val dLat = Math.toRadians(lat - a[0]); val dLon = Math.toRadians(lon - a[1])
        val h = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(a[0])) * Math.cos(Math.toRadians(lat)) * Math.sin(dLon / 2).let { it * it }
        return 12742 * Math.asin(Math.sqrt(h))
    }

    private fun kindOf(key: String, value: String) = when {
        value in setOf("cafe", "restaurant", "fast_food", "food_court", "bar", "pub", "bakery", "ice_cream") -> "food"
        value in setOf("mall", "supermarket", "department_store") || key == "shop" -> "shop"
        value in setOf("university", "college", "school") -> "study"
        value in setOf("station", "subway_entrance", "bus_station", "aerodrome", "terminal", "halt") || key == "railway" || key == "aeroway" -> "transit"
        value in setOf("hospital", "clinic", "doctors", "pharmacy") -> "health"
        value in setOf("residential", "apartments", "house") -> "home"
        key == "place" || key == "boundary" -> "area"
        else -> ""
    }

    /** How well a name matches what was typed: 0 (barely) … 5 (exactly). */
    private fun match(name: String, q: String): Double {
        val n = name.lowercase(); val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            n == q.lowercase() -> 5.0
            n.startsWith(q.lowercase()) -> 4.0
            words.all { w -> n.split(Regex("[^a-z0-9]+")).any { it.startsWith(w) } } -> 3.0
            words.any { n.contains(it) } -> 1.5
            else -> 0.0
        }
    }

    /** Places in and around the city, best match first; nearer wins between equal matches. */
    fun search(q: String, near: DoubleArray?): List<Place> {
        val c = near ?: BLR
        val base = "https://photon.komoot.io/api/?lang=en&q=" + URLEncoder.encode(q, "UTF-8") + "&lat=${c[0]}&lon=${c[1]}"
        var feats = get("$base&limit=25&location_bias_scale=0.3&bbox=${c[1] - SPAN},${c[0] - SPAN},${c[1] + SPAN},${c[0] + SPAN}").getJSONArray("features")
        if (feats.length() == 0) feats = get("$base&limit=8&location_bias_scale=0.6").getJSONArray("features")   // somewhere else entirely
        val scored = mutableListOf<Pair<Place, Double>>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val p = f.getJSONObject("properties")
            val co = f.getJSONObject("geometry").getJSONArray("coordinates")
            val lat = co.getDouble(1); val lon = co.getDouble(0)
            val street = listOfNotNull(p.optString("housenumber").ifEmpty { null }, p.optString("street").ifEmpty { null }).joinToString(" ")
            val name = p.optString("name").ifEmpty { street }.ifEmpty { continue }
            // area first (that's what tells two Third Wave Coffees apart), then the street
            val area = listOf(p.optString("locality"), p.optString("district"), p.optString("city"))
                .firstOrNull { it.isNotEmpty() && !it.equals(name, true) } ?: ""
            val detail = listOf(area, street).filter { it.isNotEmpty() && !it.equals(name, true) }.distinct().joinToString(" · ")
            val value = p.optString("osm_value"); val key = p.optString("osm_key")
            val d = km(c, lat, lon)
            var score = match(name, q) - d / 12
            if (value in MINOR || key == "highway" && value != "motorway_junction") score -= 1.8
            if (key == "place" || value in setOf("mall", "university", "station", "hospital", "aerodrome")) score += 0.6
            scored += Place(name, detail, lat, lon, if (near != null) d else null, kindOf(key, value)) to score
        }
        // the same place listed twice (a mall and its bus stop, two copies of a building): keep the better one
        val out = mutableListOf<Place>()
        for ((p, _) in scored.sortedByDescending { it.second }) {
            if (out.none { it.name.equals(p.name, true) && km(doubleArrayOf(it.lat, it.lon), p.lat, p.lon) < 0.4 }) out += p
        }
        return out.take(8)
    }

    /** A name for a dropped pin, so apps that need typing (Rapido, Namma Yatri) have something to search for. */
    fun reverse(lat: Double, lon: Double): Place {
        val name = try {
            val c = URL("https://photon.komoot.io/reverse?lat=$lat&lon=$lon").openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "RideCompare/0.1"); c.connectTimeout = 6000; c.readTimeout = 6000
            val p = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("features").getJSONObject(0).getJSONObject("properties")
            listOf(p.optString("name"), listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotEmpty() }.joinToString(" "), p.optString("district"), p.optString("locality"))
                .firstOrNull { it.isNotEmpty() }
        } catch (_: Exception) { null }
        return Place(name ?: "Dropped pin", "", lat, lon)
    }

    private val PLACE = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""")               // the place itself
    private val AT = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""")                     // map centre
    private val QUERY = Regex("""[?&](?:q|ll|query|destination|daddr)=(-?\d+\.\d+)(?:,|%2C)\s*(-?\d+\.\d+)""")

    private fun coordsIn(s: String): DoubleArray? =
        (PLACE.find(s) ?: QUERY.find(s) ?: AT.find(s))?.let { doubleArrayOf(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }

    /** Follows a maps.app.goo.gl style short link until the coordinates show up. */
    private fun resolve(start: String): DoubleArray? {
        var url = start
        repeat(6) {
            coordsIn(java.net.URLDecoder.decode(url, "UTF-8"))?.let { return it }
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) Chrome/131 Mobile")
            c.connectTimeout = 6000; c.readTimeout = 6000
            val loc = c.getHeaderField("Location")
            if (c.responseCode in 300..399 && loc != null) {
                // Google's cookie page carries the real link in ?continue=
                url = URL(URL(url), loc).toString().let { u ->
                    Regex("""[?&]continue=([^&]+)""").find(u)?.let { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") } ?: u
                }
            } else {
                val body = c.inputStream.bufferedReader().use { r -> CharArray(300_000).let { b -> String(b, 0, r.read(b).coerceAtLeast(0)) } }
                return coordsIn(body)
            }
        }
        return null
    }

    /** Turns shared text (e.g. from Google Maps: "Name\nAddress\nhttps://maps.app.goo.gl/…") into a place. */
    fun fromShare(text: String, near: DoubleArray?): Place? {
        val url = Regex("""https?://\S+""").find(text)?.value
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.contains("://") }
        val name = lines.firstOrNull() ?: ""
        val detail = lines.drop(1).joinToString(", ")
        val co = coordsIn(text) ?: url?.let { try { resolve(it) } catch (_: Exception) { null } }
        if (co != null) {
            if (name.isNotEmpty()) return Place(name, detail, co[0], co[1])
            return reverse(co[0], co[1])
        }
        if (name.isEmpty()) return null
        return search(listOf(name, detail.substringBefore(",")).filter { it.isNotEmpty() }.joinToString(" "), near).firstOrNull()?.copy(name = name)
            ?: search(name, near).firstOrNull()
    }

    /** geo:lat,lng?q=lat,lng(Label)  or  geo:0,0?q=Some+place */
    fun fromGeo(uri: String, near: DoubleArray?): Place? {
        val q = Regex("""[?&]q=([^&]+)""").find(uri)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
        val label = Regex("""\((.+)\)""").find(q)?.groupValues?.get(1)
        Regex("""^(-?\d+\.\d+),\s*(-?\d+\.\d+)""").find(q)?.let {
            val lat = it.groupValues[1].toDouble(); val lon = it.groupValues[2].toDouble()
            return if (label != null) Place(label, "", lat, lon) else reverse(lat, lon)
        }
        if (q.isNotBlank()) return search(q, near).firstOrNull()
        Regex("""^geo:(-?\d+\.\d+),(-?\d+\.\d+)""").find(uri)?.let {
            val lat = it.groupValues[1].toDouble(); val lon = it.groupValues[2].toDouble()
            if (lat != 0.0 || lon != 0.0) return reverse(lat, lon)
        }
        return null
    }
}
