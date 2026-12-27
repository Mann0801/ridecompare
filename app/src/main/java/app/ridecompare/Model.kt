package app.ridecompare

import android.net.Uri

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

data class Fare(val app: String, val pkg: String, val type: String, val low: Int, val high: Int, val eta: String)

class AppResult(val app: String, val pkg: String) {
    @Volatile var status = "waiting"
    val fares = mutableListOf<Fare>()
}

/** A ride app the robot can read. `link(destination, pickup)` opens it straight on the fare screen when the app supports that; pickup null = current location. */
class RideApp(val name: String, val pkg: String, val color: Int, val link: ((Place, Place?) -> String?)? = null)

val RIDE_APPS = listOf(
    RideApp("Uber", "com.ubercab", 0xFFE8E8E8.toInt()) { d, p ->
        "uber://?action=setPickup" +
            (if (p == null) "&pickup=my_location"
             else "&pickup[latitude]=${p.lat}&pickup[longitude]=${p.lon}&pickup[nickname]=${Uri.encode(p.name)}") +
            "&dropoff[latitude]=${d.lat}&dropoff[longitude]=${d.lon}&dropoff[nickname]=${Uri.encode(d.name)}"
    },
    RideApp("Rapido", "com.rapido.passenger", 0xFFF5C542.toInt()),
    RideApp("Namma Yatri", "in.juspay.nammayatri", 0xFF7FB3F5.toInt()),
)

/** Shared state between the screen and the robot. */
object Store {
    @Volatile var running = false
    @Volatile var cancel = false
    @Volatile var progress = ""
    @Volatile var dest: Place? = null
    @Volatile var pickup: DoubleArray? = null   // where the phone is
    @Volatile var from: Place? = null           // chosen pickup; null = current location
    /** Where the ride starts: the chosen pickup, or the phone's location. */
    fun origin(): DoubleArray? = from?.let { doubleArrayOf(it.lat, it.lon) } ?: pickup
    val results = mutableListOf<AppResult>()
    /** Instant estimates for the chosen destination (no apps opened). */
    @Volatile var route: Route? = null
    @Volatile var estimates: List<Fare> = emptyList()
    @Volatile var estimating = false
    @Volatile var estimateError = ""
    var onChange: (() -> Unit)? = null
}
