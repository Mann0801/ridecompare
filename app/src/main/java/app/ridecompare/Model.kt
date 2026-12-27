package app.ridecompare

import android.net.Uri

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

data class Fare(val app: String, val pkg: String, val type: String, val low: Int, val high: Int, val eta: String)

class AppResult(val app: String, val pkg: String) {
    @Volatile var status = "waiting"
    val fares = mutableListOf<Fare>()
}

/** A ride app the robot can read. `link` opens it straight on the fare screen when the app supports that. */
class RideApp(val name: String, val pkg: String, val color: Int, val link: ((Place, DoubleArray?) -> String?)? = null)

val RIDE_APPS = listOf(
    RideApp("Uber", "com.ubercab", 0xFFE8E8E8.toInt()) { d, _ ->
        "uber://?action=setPickup&pickup=my_location" +
            "&dropoff[latitude]=${d.lat}&dropoff[longitude]=${d.lon}&dropoff[nickname]=${Uri.encode(d.name)}"
    },
    RideApp("Ola", "com.olacabs.customer", 0xFFD6E36B.toInt()) { d, p ->
        p?.let { "olacabs://app/launch?lat=${it[0]}&lng=${it[1]}&drop_lat=${d.lat}&drop_lng=${d.lon}" }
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
    @Volatile var pickup: DoubleArray? = null
    val results = mutableListOf<AppResult>()
    /** Instant estimates for the chosen destination (no apps opened). */
    @Volatile var route: Route? = null
    @Volatile var estimates: List<Fare> = emptyList()
    @Volatile var estimating = false
    @Volatile var estimateError = ""
    var onChange: (() -> Unit)? = null
}
