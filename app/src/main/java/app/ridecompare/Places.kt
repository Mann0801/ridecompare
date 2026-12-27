package app.ridecompare

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Place search with OpenStreetMap data (Photon): free, no key. Results near you come first. */
object Places {
    fun search(q: String, near: DoubleArray?): List<Place> {
        var url = "https://photon.komoot.io/api/?limit=7&q=" + URLEncoder.encode(q, "UTF-8")
        if (near != null) url += "&lat=${near[0]}&lon=${near[1]}&location_bias_scale=0.6"
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "RideCompare/0.1")
        c.connectTimeout = 6000; c.readTimeout = 6000
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val feats = JSONObject(body).getJSONArray("features")
        val out = mutableListOf<Place>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val p = f.getJSONObject("properties")
            val co = f.getJSONObject("geometry").getJSONArray("coordinates")
            val street = listOfNotNull(p.optString("housenumber").ifEmpty { null }, p.optString("street").ifEmpty { null }).joinToString(" ")
            val name = p.optString("name").ifEmpty { street }.ifEmpty { continue }
            val detail = listOf(street, p.optString("district"), p.optString("locality"), p.optString("city"))
                .filter { it.isNotEmpty() && it != name }.distinct().joinToString(", ")
            out += Place(name, detail, co.getDouble(1), co.getDouble(0))
        }
        return out.distinctBy { it.name + it.detail }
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
