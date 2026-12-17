package app.sleepcal

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.service.quicksettings.TileService
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * « Coup d'œil » : ce qui s'affiche hors de l'app (écran verrouillé, tuile rapide, widget).
 * Aujourd'hui + demain : plages éveillées, prochain sommeil, et un bouton pour démarrer / finir.
 */
object Glance {

    class Row(val label: String, val start: Long, val end: Long, val awake: String, val confidence: Double?, val vague: Boolean = false)

    class Info(
        val title: String,
        val text: String,
        val big: String,   // widget : l'heure qui compte
        val small: String, // widget : une ligne de contexte
        val rows: List<Row>,
        val sleeps: List<Span>,
        val active: Session?,
        val now: Long,
    ) {
        /** Change seulement quand ce qui est affiché change (évite de rafraîchir pour rien). */
        val signature: String = listOf(title, text, big, small, active?.id, rows.joinToString { it.label + it.awake + it.confidence?.times(100)?.roundToInt() })
            .joinToString("|")
    }

    private var lastSignature: String? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun lockEnabled(ctx: Context) = prefs(ctx).getBoolean("lock_glance", true)
    fun setLockEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("lock_glance", on).apply()
        refresh(ctx, force = true)
    }

    fun build(ctx: Context, now: Long = System.currentTimeMillis()): Info {
        val sessions = Store.all(ctx)
        val today = Ui.dayStart(now)
        val m = Predictor.build(sessions, now, Ui.addDays(today, 3), Store.events(ctx))
        val sleeps = Timeline.sleeps(sessions, m, now)
        val active = sessions.firstOrNull { it.end == null }
        val rows = (0..1).map { off ->
            val day = Ui.addDays(today, off)
            val end = Ui.addDays(day, 1)
            val wins = Timeline.awake(sleeps, day, end)
            val f = m.forecasts.firstOrNull { !it.current && it.onset in day until end }
            val blur = m.ready && Days.vague(m, day, end, now)
            Row(
                if (off == 0) "Aujourd'hui" else "Demain", day, end,
                if (m.ready) Days.awakeLine(sleeps, day, end) else "",
                f?.confidence,
                blur,
            )
        }
        val next = m.forecasts.firstOrNull { !it.current }
        val cur = m.forecasts.firstOrNull { it.current }
        var big = "—"
        var small = ""
        val (title, text) = when {
            active != null && cur != null -> {
                big = "~${Ui.clock(cur.wake)}"
                small = "réveil prévu, à ${Ui.margin(cur.sdWake)} près"
                "Réveil prévu ~${Ui.clock(cur.wake)}" to "à ${Ui.margin(cur.sdWake)} près"
            }
            active != null -> {
                big = Ui.dur(now - active.start)
                small = if (active.kind == Kind.SLEEP) "sommeil en cours" else "sieste en cours"
                (if (active.kind == Kind.SLEEP) "Sommeil en cours" else "Sieste en cours") to ""
            }
            !m.ready -> {
                big = "${m.nights}/${Predictor.MIN_NIGHTS}"
                small = "nuits de calibrage"
                "Calibrage ${m.nights}/${Predictor.MIN_NIGHTS} nuits" to "Touche Dormir en te couchant"
            }
            next != null -> {
                val safe = Timeline.awake(sleeps, now, next.wake).firstOrNull()?.safe()?.second
                val day = if (Ui.dayStart(next.onset) == today) "" else " ${Ui.relDay(next.onset, now).lowercase()}"
                big = "~${Ui.clock(next.onset)}$day"
                val word = if (next.sdOnset > Days.VAGUE_SD) "encore très incertaine" else Days.confidenceWord(next.confidence, feminine = true)
                small = safe?.takeIf { it > now }?.let { "éveillé sans risque jusqu'à ${Ui.clock(it)}" } ?: "prévision $word"
                "Prochain sommeil ~${Ui.clock(next.onset)}$day" to
                    (safe?.takeIf { it > now }?.let { "Éveillé sans risque jusqu'à ${Ui.clock(it)}" } ?: "Prévision $word")
            }
            else -> "SleepCal" to ""
        }
        return Info(title, text, big, small, rows, sleeps, active, now)
    }

    /** Met à jour l'écran verrouillé, la tuile et les widgets. Appelé après chaque changement. */
    fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val info = build(app)
        scheduleNextDay(app)
        TileService.requestListeningState(app, ComponentName(app, SleepTile::class.java))
        if (!force && info.signature == lastSignature) return
        lastSignature = info.signature
        if (info.active == null && lockEnabled(app)) Notif.showGlance(app, info, render(app, info, 340, header = false))
        else Notif.cancelGlance(app)
        GlanceWidget.updateAll(app, info)
    }

    /** « Aujourd'hui » / « Demain » changent à minuit : on se réveille juste après. */
    private fun scheduleNextDay(ctx: Context) {
        val at = Ui.addDays(Ui.dayStart(System.currentTimeMillis()), 1) + MIN
        val pi = PendingIntent.getBroadcast(
            ctx, 20, Intent(ctx, ActionReceiver::class.java).setAction(Notif.ACTION_GLANCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        ctx.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, pi)
    }

    // ------------------------------------------------------------ rendu de la carte

    /** Dessine la carte « aujourd'hui + demain » dans une image (pour notif et widget). */
    fun render(ctx: Context, info: Info, widthDp: Int, header: Boolean): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val w = (widthDp * d).roundToInt()
        val pad = 14 * d
        val headerH = if (header) 46 * d else 0f
        val rowH = 48 * d
        val h = (pad + headerH + info.rows.size * rowH + 18 * d + pad).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        fun paint(color: Int, sp: Float, w: Ui.W = Ui.W.REGULAR, align: Paint.Align = Paint.Align.LEFT) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; textSize = sp * d; typeface = Ui.font(w); textAlign = align; fontFeatureSettings = "tnum"
            }
        val bg = paint(Ui.SURFACE, 0f)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 26 * d, 26 * d, bg)

        val x0 = pad
        val x1 = w - pad
        var y = pad
        if (header) {
            c.drawText(info.title, x0, y + 18 * d, paint(Ui.TEXT, 17f, Ui.W.MEDIUM))
            c.drawText(info.text, x0, y + 36 * d, paint(Ui.DIM, 12f))
            y += headerH
        }

        val label = paint(Ui.TEXT, 13f)
        val awake = paint(Ui.DIM, 13f, align = Paint.Align.RIGHT)
        val faint = paint(Ui.FAINT, 13f, align = Paint.Align.RIGHT)
        val nowP = paint(Ui.NOW_LINE, 0f).apply { strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND }
        val sun: Drawable = ctx.getDrawable(R.drawable.ic_sun)!!.mutate().apply { setTint(Ui.WAKE) }
        val stripH = 10 * d
        val bw = x1 - x0

        for (row in info.rows) {
            val ty = y + 14 * d
            c.drawText(row.label, x0, ty, label)
            if (row.awake.isNotEmpty()) {
                c.drawText(row.awake, x1, ty, if (row.vague) faint else awake)
                run {
                    sun.setTint(if (row.vague) Ui.FAINT else Ui.WAKE)
                    val s = (12 * d).roundToInt()
                    val r = (x1 - awake.measureText(row.awake) - 5 * d).roundToInt()
                    sun.setBounds(r - s, (ty - s + 1 * d).roundToInt(), r, (ty + d).roundToInt())
                    sun.draw(c)
                }
            }

            val top = y + 24 * d
            val bot = top + stripH
            Strip.draw(c, x0, top, x1, bot, row.start, row.end, info.sleeps, info.now)
            val len = (row.end - row.start).toFloat()
            if (info.now in row.start until row.end) {
                val nx = x0 + bw * ((info.now - row.start) / len)
                c.drawLine(nx, top - 4 * d, nx, bot + 4 * d, nowP)
            }
            y += rowH
        }
        val axis = paint(Ui.FAINT, 10f)
        for (hh in 0..24 step 6) {
            axis.textAlign = when (hh) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText("%02d h".format(hh), x0 + bw * hh / 24, y + 8 * d, axis)
        }
        return bmp
    }
}

/** Widget d'accueil (et d'écran verrouillé si le système l'autorise un jour). */
class GlanceWidget : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        updateAll(ctx, Glance.build(ctx))
    }

    companion object {
        fun updateAll(ctx: Context, info: Glance.Info) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, GlanceWidget::class.java))
            if (ids.isEmpty()) return
            val v = android.widget.RemoteViews(ctx.packageName, R.layout.widget_glance)
            val sleeping = info.active != null
            v.setTextViewText(R.id.big, info.big)
            v.setTextColor(R.id.big, if (sleeping) Ui.WAKE else Ui.SLEEP)
            v.setTextViewText(R.id.small, info.small)
            v.setTextViewText(R.id.button, if (sleeping) "Réveillé" else "Dormir")
            v.setInt(R.id.button, "setBackgroundResource", if (sleeping) R.drawable.btn_wake else R.drawable.btn_sleep)
            v.setOnClickPendingIntent(R.id.button, PendingIntent.getBroadcast(
                ctx, 30, Intent(ctx, ActionReceiver::class.java).setAction(Notif.ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(
                ctx, 31, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            ))
            mgr.updateAppWidget(ids, v)
        }
    }
}

/** Tuile rapide (volet tiré, même verrouillé) : un appui démarre ou termine la nuit. */
class SleepTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val info = Glance.build(this)
        val sleeping = info.active != null
        tile.state = if (sleeping) android.service.quicksettings.Tile.STATE_ACTIVE else android.service.quicksettings.Tile.STATE_INACTIVE
        tile.label = if (sleeping) "Je suis réveillé" else "Dormir"
        tile.subtitle = info.title.removePrefix("Prochain sommeil ").removePrefix("Réveil prévu ")
            .let { if (sleeping) "réveil $it" else "sommeil $it" }
            .takeIf { info.title.contains("~") } ?: info.title
        tile.updateTile()
    }

    override fun onClick() {
        if (Store.active(this) == null) Actions.start(this, Kind.SLEEP) else Actions.wake(this, fromNotif = true)
        onStartListening()
    }
}
