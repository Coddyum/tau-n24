package app.sleepcal

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import app.sleepcal.Ui.dp

/** Liste des sessions : toucher une ligne pour la corriger. */
class HistoryActivity : Activity() {

    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(Ui.header(this, "Historique", "Touche une session pour la corriger."))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bottom.addView(Ui.pill(this, "Ajouter une session", R.drawable.ic_add, Ui.SURFACE_2, Ui.TEXT).apply {
            setOnClickListener { addManual() }
        })
        setContentView(Ui.scaffold(this, content, bottom).root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        list.removeAllViews()
        val now = System.currentTimeMillis()
        val sessions = Store.all(this).reversed()
        val events = Store.events(this)
        if (sessions.isEmpty() && events.isEmpty()) {
            list.addView(Ui.text(this, 15f, Ui.DIM).apply {
                text = "Aucune session pour l'instant."
                setPadding(0, dp(24), 0, 0)
            })
            return
        }
        // sessions et journal mêlés, du plus récent au plus ancien
        val items = sessions.map { (if (it.aborted) it.start else it.restStart) to row(it, now) } +
            events.map { it.at to eventRow(it) }
        var lastDay = -1L
        for ((t, v) in items.sortedByDescending { it.first }) {
            val day = Ui.dayStart(t)
            if (day != lastDay) {
                lastDay = day
                list.addView(Ui.eyebrow(this, Ui.relDay(day, now).let {
                    if (it == Ui.day(day)) Ui.dayShort(day) else it
                }).apply { setPadding(dp(4), dp(28), 0, dp(10)) })
            }
            list.addView(v)
        }
    }

    private fun row(s: Session, now: Long): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 22))
            setOnClickListener { edit(s) }
        }
        r.addView(View(this).apply {
            background = when {
                s.aborted -> Ui.rounded(context, 0, 5, strokeColor = Ui.DIM)
                s.kind == Kind.SLEEP -> Ui.rounded(context, Ui.SLEEP, 5)
                else -> Ui.rounded(context, 0, 5, strokeColor = Ui.SLEEP)
            }
        }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(16) })

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val end = s.end?.let(Ui::clock) ?: "en cours"
        val from = if (s.aborted) s.start else s.restStart
        texts.addView(Ui.text(this, 16f, if (s.aborted) Ui.DIM else Ui.TEXT).apply { text = "${Ui.clock(from)} → $end" })

        val details = mutableListOf<String>()
        if (s.aborted) {
            details += "Tentative, pas de sommeil"
            details += "${Ui.dur((s.end ?: now) - s.start)} au lit"
        } else {
            details += if (s.kind == Kind.SLEEP) "Sommeil" else "Sieste"
            details += Ui.dur((s.end ?: now) - s.restStart)
            if (s.restStart > s.start) details += "au lit dès ${Ui.clock(s.start)}"
            if (s.falseWakes.isNotEmpty()) details += "rendormi ${s.falseWakes.size}×"
        }
        texts.addView(Ui.text(this, 13f, Ui.DIM).apply {
            text = details.joinToString(" · ")
            setPadding(0, dp(6), 0, 0)
        })
        r.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        return FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(8))
            addView(r)
        }
    }

    private fun eventRow(e: Event): View {
        val cafe = e.type == EventType.CAFFEINE
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener {
                AlertDialog.Builder(this@HistoryActivity)
                    .setTitle("Supprimer ${if (cafe) "cette caféine" else "cette lumière"} de ${Ui.clock(e.at)} ?")
                    .setPositiveButton("Supprimer") { _, _ -> Store.deleteEvent(this@HistoryActivity, e.id); render() }
                    .setNegativeButton("Garder", null)
                    .show()
            }
            background = Ui.ripple(Ui.rounded(context, Ui.BG, 22), Ui.rounded(context, Ui.BG, 22))
        }
        r.addView(android.widget.ImageView(this).apply {
            setImageResource(if (cafe) R.drawable.ic_coffee else R.drawable.ic_sun)
            imageTintList = android.content.res.ColorStateList.valueOf(if (cafe) Ui.CAFE else Ui.WAKE)
        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(12) })
        r.addView(Ui.text(this, 14f, Ui.DIM).apply {
            text = "${Ui.clock(e.at)}  ·  " +
                if (cafe) "${e.label ?: "Caféine"} · ${e.mg ?: Caffeine.DEFAULT_MG} mg" else "Lumière forte"
        })
        return FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(8))
            addView(r)
        }
    }

    private fun edit(s: Session) {
        if (s.end == null) {
            Toast.makeText(this, "Session en cours : termine-la d'abord", Toast.LENGTH_SHORT).show()
            return
        }
        val other = if (s.kind == Kind.SLEEP) "une sieste" else "un sommeil"
        Sheet(this).title("${Ui.clock(s.restStart)} → ${Ui.clock(s.end)}", Ui.dateLong(s.restStart)).gap(6)
            .item("Modifier le début") {
                Pickers.dateTime(this, s.restStart, "Début") { t -> save(s.copy(start = t, settled = null, stillAwake = emptyList())) }
            }
            .item("Modifier la fin") { Pickers.dateTime(this, s.end, "Fin") { t -> save(s.copy(end = t)) } }
            .item("Transformer en $other") { save(s.copy(kind = if (s.kind == Kind.SLEEP) Kind.NAP else Kind.SLEEP)) }
            .item(if (s.aborted) "Compter comme sommeil" else "Marquer comme tentative", if (s.aborted) null else "Au lit sans dormir") {
                save(s.copy(aborted = !s.aborted))
            }
            .item("Supprimer", color = Ui.WAKE) {
                AlertDialog.Builder(this)
                    .setTitle("Supprimer cette session ?")
                    .setPositiveButton("Supprimer") { _, _ -> Store.delete(this, s.id); render() }
                    .setNegativeButton("Garder", null)
                    .show()
            }
            .show()
    }

    private fun addManual() {
        fun add(kind: Kind) = Pickers.dateTime(this, System.currentTimeMillis() - 8 * HOUR, "Endormi à…") { start ->
            Pickers.dateTime(this, start + if (kind == Kind.SLEEP) 8 * HOUR else HOUR, "Réveillé à…") { end ->
                save(Session(-1, kind, start, end))
            }
        }
        Sheet(this).title("Ajouter").gap(6)
            .item("Un sommeil") { add(Kind.SLEEP) }
            .item("Une sieste") { add(Kind.NAP) }
            .show()
    }

    private fun save(input: Session) {
        val end = input.end
        val s = if (input.settled != null && end != null && input.settled >= end) input.copy(settled = null) else input
        if (end != null && (end <= s.start || end > System.currentTimeMillis())) {
            Toast.makeText(this, "La fin doit être après le début, et pas dans le futur", Toast.LENGTH_SHORT).show()
            return
        }
        Store.put(this, s)
        Store.changed()
        render()
    }
}
