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
}
