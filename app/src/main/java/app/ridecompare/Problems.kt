package app.ridecompare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * When the robot gets stuck in Rapido or Namma Yatri (usually because the app changed its screens),
 * it saves what the screen looked like. Those saved screens are what's needed to fix the robot's steps,
 * and the app can share one as a report. Only the ride app's own screen is ever saved.
 */
object Problems {
    private const val KEEP = 10

    class Problem(val t: Long, val app: String, val step: String, val status: String, val file: String)

    private var dir: File? = null

    fun init(ctx: Context) { if (dir == null) dir = File(ctx.applicationContext.filesDir, "dumps").apply { mkdirs() } }

    private fun log() = dir?.resolve("problems.json")

    @Synchronized fun all(): List<Problem> = try {
        val a = JSONArray(log()!!.readText())
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Problem(o.getLong("t"), o.getString("app"), o.getString("step"), o.optString("status"), o.getString("file")) } }
    } catch (_: Exception) { emptyList() }

    /** Saves a screen for a step that failed; keeps the last few. */
    @Synchronized fun save(app: String, step: String, screen: String) {
        val d = dir ?: return
        val t = System.currentTimeMillis()
        val name = "${app.replace(" ", "")}-$step-$t.txt"
        try { d.resolve(name).writeText(screen) } catch (_: Exception) { return }
        val list = (all() + Problem(t, app, step, "", name)).takeLast(KEEP)
        d.listFiles()?.filter { f -> f.name.endsWith(".txt") && list.none { it.file == f.name } }?.forEach { it.delete() }
        write(list)
    }

    /** Adds what the user saw ("couldn't pick the destination") to the latest problem for that app. */
    @Synchronized fun note(app: String, status: String) {
        val list = all().toMutableList()
        val i = list.indexOfLast { it.app == app && it.status.isEmpty() }
        if (i < 0) return
        list[i] = list[i].let { Problem(it.t, it.app, it.step, status, it.file) }
        write(list)
    }

    private fun write(list: List<Problem>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("t", it.t).put("app", it.app).put("step", it.step).put("status", it.status).put("file", it.file)) }
        try { log()?.writeText(a.toString()) } catch (_: Exception) {}
    }

    fun latest(app: String): Problem? = all().lastOrNull { it.app == app }

    /** A report to send: what failed, when, the app's version, and the saved screen. */
    fun report(ctx: Context, p: Problem): String {
        val pm = ctx.packageManager
        val pkg = RIDE_APPS.firstOrNull { it.name == p.app }?.pkg
        val version = try { pkg?.let { pm.getPackageInfo(it, 0).versionName } } catch (_: Exception) { null } ?: "?"
        val mine = try { pm.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        val screen = try { dir!!.resolve(p.file).readText() } catch (_: Exception) { "(screen not saved)" }
        val time = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(p.t))
        return "RideCompare problem report\n" +
            "App: ${p.app} $version · RideCompare $mine · Android ${android.os.Build.VERSION.RELEASE}\n" +
            "When: $time\nStep: ${p.step}\nShown: ${p.status}\n\nScreen:\n" + screen.take(60_000)
    }
}
