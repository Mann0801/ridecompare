package app.ridecompare

import android.net.Uri

/** `km` (distance from you) and `kind` (an icon) are only filled in for search results; they're not saved. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double, val km: Double? = null, val kind: String = "")

/**
 * `exact` = read from the app's own fare screen; otherwise an estimate from the rate cards.
 * `learnedFrom` = how many of your own checks the estimate learned from (0 = rate card only).
 */
data class Fare(val app: String, val pkg: String, val type: String, val low: Int, val high: Int, val eta: String,
                val exact: Boolean = false, val learnedFrom: Int = 0)

class AppResult(val app: String, val pkg: String) {
    @Volatile var status = "waiting"
    val fares = mutableListOf<Fare>()
}

const val UBER_PKG = "com.ubercab"
const val RAPIDO_PKG = "com.rapido.passenger"
const val NY_PKG = "in.juspay.nammayatri"

/**
 * A ride app. `link(destination, pickup)` opens it straight on its fare screen when the app supports that (pickup null = current location).
 * `robot` = the robot can read its fares. Uber hides its screen from automation apps, so Uber is estimate + link only.
 */
class RideApp(val name: String, val pkg: String, val color: Int, val robot: Boolean, val link: ((Place, Place?) -> String?)? = null)

val RIDE_APPS = listOf(
    // Uber's official ride link opens straight on its fare list for the route
    RideApp("Uber", UBER_PKG, 0xFFE8E8E8.toInt(), robot = false) { d, p ->
        "https://m.uber.com/ul/?action=setPickup" +
            (if (p == null) "&pickup=my_location"
             else "&pickup[latitude]=${p.lat}&pickup[longitude]=${p.lon}&pickup[nickname]=${Uri.encode(p.name)}") +
            "&dropoff[latitude]=${d.lat}&dropoff[longitude]=${d.lon}&dropoff[nickname]=${Uri.encode(d.name)}"
    },
    RideApp("Rapido", RAPIDO_PKG, 0xFFF5C542.toInt(), robot = true),
    RideApp("Namma Yatri", NY_PKG, 0xFF7FB3F5.toInt(), robot = true),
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
