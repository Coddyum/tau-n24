package app.sleepcal

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max

/**
 * Toutes les données tiennent dans un fichier JSON local : sessions + journal (caféine, lumière).
 * Rien ne sort du téléphone. Le mode démo utilise un autre fichier.
 */
object Store {
    private var cache: MutableList<Session>? = null
    private var eventCache: MutableList<Event>? = null

    /** L'écran ouvert s'abonne ici pour se rafraîchir quand le récepteur de notif écrit. */
    var listener: (() -> Unit)? = null

    fun changed() = listener?.invoke()

    // ---- réglages et mode démo
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun isDemo(ctx: Context) = prefs(ctx).getBoolean("demo", false)

    @Synchronized
    fun setDemo(ctx: Context, on: Boolean) {
        val now = System.currentTimeMillis()
        prefs(ctx).edit().putBoolean("demo", on).putLong("demo_at", now).remove("dismissed_demo").commit()
        cache = null
        eventCache = null
        if (on) {
            cache = Demo.sessions(now).toMutableList()
            eventCache = Demo.events(now).toMutableList()
            save(ctx)
        } else {
            File(ctx.filesDir, "demo.json").delete()
        }
    }

    /** La nuit retirée de la démo, à retrouver via « nuit oubliée ? ». */
    fun demoForgotten(ctx: Context): Pair<Long, Long> = Demo.forgotten(prefs(ctx).getLong("demo_at", 0))

    // ---- suggestions « nuit oubliée » déjà refusées (clé = minute de début)
    private fun dismissedKey(ctx: Context) = if (isDemo(ctx)) "dismissed_demo" else "dismissed"

    fun dismissed(ctx: Context): Set<Long> =
        prefs(ctx).getStringSet(dismissedKey(ctx), emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()

    fun dismiss(ctx: Context, start: Long) {
        val set = prefs(ctx).getStringSet(dismissedKey(ctx), emptySet())!!.toMutableSet()
        set += (start / MIN).toString()
        prefs(ctx).edit().putStringSet(dismissedKey(ctx), set).apply()
    }

    // ---- sessions
    @Synchronized
    fun all(ctx: Context): List<Session> = list(ctx).sortedBy { it.start }

    @Synchronized
    fun active(ctx: Context): Session? = list(ctx).firstOrNull { it.end == null }

    @Synchronized
    fun start(ctx: Context, kind: Kind, at: Long = System.currentTimeMillis()): Session? {
        if (active(ctx) != null) return null
        val s = Session(newId(ctx), kind, at)
        list(ctx) += s
        save(ctx)
        return s
    }

    @Synchronized
    fun wake(ctx: Context, at: Long = System.currentTimeMillis()): Session? {
        val s = active(ctx) ?: return null
        val done = s.copy(end = max(at, s.start))
        put(ctx, done)
        return done
    }

    @Synchronized
    fun put(ctx: Context, s: Session) {
        val l = list(ctx)
        val i = l.indexOfFirst { it.id == s.id }
        if (i >= 0) l[i] = s else l += s.copy(id = newId(ctx))
        save(ctx)
    }

    @Synchronized
    fun delete(ctx: Context, id: Long) {
        list(ctx).removeAll { it.id == id }
        save(ctx)
    }

    /** Modifie une session par son id. */
    @Synchronized
    fun update(ctx: Context, id: Long, f: (Session) -> Session): Session? {
        val s = list(ctx).firstOrNull { it.id == id } ?: return null
        val n = f(s)
        put(ctx, n)
        return n
    }

    /** Dernière session terminée (la plus récente par heure de fin). */
    @Synchronized
    fun lastEnded(ctx: Context): Session? = list(ctx).filter { it.end != null }.maxByOrNull { it.end!! }

    // ---- journal
    @Synchronized
    fun events(ctx: Context): List<Event> {
        list(ctx)
        return eventCache!!.sortedBy { it.at }
    }

    @Synchronized
    fun addEvent(ctx: Context, type: EventType, at: Long = System.currentTimeMillis(), preset: Caffeine.Preset? = null) {
        list(ctx)
        eventCache!! += Event(newId(ctx), type, at, preset?.mg, preset?.slowMg, preset?.name)
        save(ctx)
    }

    // ---- produits caféinés et leur dose (modifiables pour coller au paquet)
    fun presets(ctx: Context): List<Caffeine.Preset> {
        val raw = prefs(ctx).getString("caffeine_presets", null) ?: return Caffeine.DEFAULT_PRESETS
        val a = JSONArray(raw)
        return List(a.length()) {
            val o = a.getJSONObject(it)
            Caffeine.migrate(Caffeine.Preset(o.getString("name"), o.getInt("mg"), o.getInt("slow")))
        }
    }

    fun savePresets(ctx: Context, list: List<Caffeine.Preset>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("mg", it.mg).put("slow", it.slowMg)) }
        prefs(ctx).edit().putString("caffeine_presets", a.toString()).apply()
    }

    @Synchronized
    fun deleteEvent(ctx: Context, id: Long) {
        list(ctx)
        eventCache!!.removeAll { it.id == id }
        save(ctx)
    }

    // ---- fichier
    private fun longs(a: JSONArray?): List<Long> =
        if (a == null) emptyList() else List(a.length()) { a.getLong(it) }

    private fun newId(ctx: Context) = max(
        System.currentTimeMillis(),
        maxOf(list(ctx).maxOfOrNull { it.id } ?: 0, eventCache?.maxOfOrNull { it.id } ?: 0) + 1,
    )

    private fun file(ctx: Context) =
        AtomicFile(File(ctx.filesDir, if (isDemo(ctx)) "demo.json" else "sessions.json"))

    private fun list(ctx: Context): MutableList<Session> {
        cache?.let { return it }
        val f = file(ctx)
        val sessions = mutableListOf<Session>()
        val events = mutableListOf<Event>()
        if (f.baseFile.exists()) {
            val text = String(f.readFully()).trim()
            // ancien format : un simple tableau de sessions
            val root = if (text.startsWith("[")) JSONObject().put("sessions", JSONArray(text)) else JSONObject(text)
            val arr = root.optJSONArray("sessions") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                sessions += Session(
                    id = o.getLong("id"),
                    kind = Kind.valueOf(o.getString("kind")),
                    start = o.getLong("start"),
                    end = if (o.has("end")) o.getLong("end") else null,
                    latencyMin = if (o.has("latency")) o.getInt("latency") else null,
                    settled = if (o.has("settled")) o.getLong("settled") else null,
                    aborted = o.optBoolean("aborted", false),
                    stillAwake = longs(o.optJSONArray("stillAwake")),
                    falseWakes = longs(o.optJSONArray("falseWakes")),
                )
            }
            val ev = root.optJSONArray("events") ?: JSONArray()
            for (i in 0 until ev.length()) {
                val o = ev.getJSONObject(i)
                events += Caffeine.migrate(Event(
                    o.getLong("id"), EventType.valueOf(o.getString("type")), o.getLong("at"),
                    if (o.has("mg")) o.getInt("mg") else null,
                    if (o.has("slow")) o.getInt("slow") else null,
                    if (o.has("label")) o.getString("label") else null,
                ))
            }
        }
        cache = sessions
        eventCache = events
        return sessions
    }

    private fun save(ctx: Context) {
        val arr = JSONArray()
        list(ctx).sortedBy { it.start }.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("kind", s.kind.name)
                put("start", s.start)
                s.end?.let { put("end", it) }
                s.latencyMin?.let { put("latency", it) }
                s.settled?.let { put("settled", it) }
                if (s.aborted) put("aborted", true)
                if (s.stillAwake.isNotEmpty()) put("stillAwake", JSONArray(s.stillAwake))
                if (s.falseWakes.isNotEmpty()) put("falseWakes", JSONArray(s.falseWakes))
            })
        }
        val ev = JSONArray()
        eventCache.orEmpty().sortedBy { it.at }.forEach { e ->
            ev.put(JSONObject().put("id", e.id).put("type", e.type.name).put("at", e.at).apply {
                e.mg?.let { put("mg", it) }
                e.slowMg?.let { put("slow", it) }
                e.label?.let { put("label", it) }
            })
        }
        val root = JSONObject().put("version", 2).put("sessions", arr).put("events", ev)
        val f = file(ctx)
        val out = f.startWrite()
        try {
            out.write(root.toString().toByteArray())
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
    }
}
