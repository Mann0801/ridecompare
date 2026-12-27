package app.ridecompare

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Road distance and a traffic-adjusted travel time. */
data class Route(val km: Double, val min: Int)

/**
 * One ride type's published-style rate card (Bengaluru).
 * fare = max(minimum, base + perKm × km beyond baseKm + perMin × minutes) + fee
 * `spread` is how far above the estimate the real fare tends to go (surge, tolls, offers).
 * These are approximations: edit them here when the apps change their prices.
 */
class RateCard(
    val pkg: String, val type: String,
    val base: Double, val baseKm: Double, val perKm: Double, val perMin: Double,
    val minimum: Double, val fee: Double = 0.0, val spread: Double = 1.15,
)

private const val UBER = "com.ubercab"
private const val OLA = "com.olacabs.customer"
private const val RAPIDO = "com.rapido.passenger"
private const val NY = "in.juspay.nammayatri"

/** Karnataka auto meter: ₹36 for the first 2 km, then ₹18 a km. */
private fun meterAuto(pkg: String, type: String, fee: Double, spread: Double) =
    RateCard(pkg, type, 36.0, 2.0, 18.0, 0.0, 36.0, fee, spread)

val RATE_CARDS = listOf(
    meterAuto(NY, "Auto", fee = 10.0, spread = 1.05),
    RateCard(NY, "Cab", 45.0, 0.0, 12.5, 1.0, 80.0, spread = 1.1),

    meterAuto(RAPIDO, "Auto", fee = 5.0, spread = 1.2),
    RateCard(RAPIDO, "Bike", 15.0, 0.0, 6.0, 0.5, 25.0),
    RateCard(RAPIDO, "Cab Economy", 40.0, 0.0, 12.0, 1.2, 80.0, spread = 1.25),

    meterAuto(UBER, "Uber Auto", fee = 15.0, spread = 1.25),
    RateCard(UBER, "Uber Moto", 20.0, 0.0, 6.5, 0.5, 30.0, spread = 1.25),
    RateCard(UBER, "Uber Go", 50.0, 0.0, 13.0, 1.5, 90.0, spread = 1.35),
    RateCard(UBER, "Uber Premier", 60.0, 0.0, 16.0, 2.0, 110.0, spread = 1.35),

    meterAuto(OLA, "Ola Auto", fee = 15.0, spread = 1.25),
    RateCard(OLA, "Ola Bike", 20.0, 0.0, 6.0, 0.5, 30.0, spread = 1.25),
    RateCard(OLA, "Ola Mini", 50.0, 0.0, 13.5, 1.5, 90.0, spread = 1.35),
    RateCard(OLA, "Ola Prime Sedan", 60.0, 0.0, 16.0, 2.0, 110.0, spread = 1.35),
)

object Estimate {
    /** Driving route from OpenStreetMap (OSRM). Its times assume empty roads, so they get a traffic factor. */
    fun route(from: DoubleArray, to: Place, now: Calendar = Calendar.getInstance()): Route {
        val u = "https://router.project-osrm.org/route/v1/driving/${from[1]},${from[0]};${to.lon},${to.lat}?overview=false"
        val c = URL(u).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "RideCompare/0.1"); c.connectTimeout = 8000; c.readTimeout = 8000
        val r = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("routes").getJSONObject(0)
        val freeMin = r.getDouble("duration") / 60
        return Route(r.getDouble("distance") / 1000, ceil(freeMin * traffic(now)).toInt())
    }

    fun peak(now: Calendar): Boolean {
        val h = now.get(Calendar.HOUR_OF_DAY)
        val weekend = now.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SATURDAY, Calendar.SUNDAY)
        return !weekend && (h in 8..10 || h in 17..20)
    }

    private fun traffic(now: Calendar) = when {
        peak(now) -> 2.1
        now.get(Calendar.HOUR_OF_DAY) in 22..23 || now.get(Calendar.HOUR_OF_DAY) < 6 -> 1.2
        else -> 1.6
    }

    fun fares(route: Route, pkgs: Set<String>, now: Calendar = Calendar.getInstance()): List<Fare> {
        val rush = if (peak(now)) 1.15 else 1.0
        return RATE_CARDS.filter { it.pkg in pkgs }.map { c ->
            val raw = max(c.minimum, c.base + c.perKm * max(0.0, route.km - c.baseKm) + c.perMin * route.min) + c.fee
            val app = RIDE_APPS.first { it.pkg == c.pkg }.name
            val low = (floor(raw * 0.95 / 5) * 5).toInt()
            val high = (ceil(raw * c.spread * rush / 5) * 5).toInt()
            Fare(app, c.pkg, c.type, low, high, "")
        }.sortedBy { it.low }
    }
}
