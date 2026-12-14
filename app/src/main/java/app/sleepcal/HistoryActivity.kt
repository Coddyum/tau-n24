package app.sleepcal

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import app.sleepcal.Ui.dp

/** Liste des sessions : toucher une ligne pour la corriger. */
class HistoryActivity : Activity() {

    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)

        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.iconButton(this, R.drawable.ic_back, Ui.TEXT).apply {
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = -dp(10) })
        top.addView(Ui.text(this, 22f, Ui.TEXT, Ui.W.MEDIUM).apply {
            text = "Historique"
            setPadding(dp(6), 0, 0, 0)
        })
        content.addView(top)
        content.addView(Ui.text(this, 13f, Ui.DIM).apply {
            text = "Touche une session pour la corriger."
            setPadding(0, dp(8), 0, dp(12))
        })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val add = Ui.pill(this, "Ajouter une session", R.drawable.ic_add, Ui.SURFACE_2, Ui.TEXT).apply {
            setOnClickListener { addManual() }
        }
        val bottom = FrameLayout(this).apply {
            setBackgroundColor(Ui.BG)
            addView(add)
        }
        root.addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        // fondu sous la barre d'état pour que le contenu ne passe pas sous l'heure
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Ui.BG, Ui.BG, 0x00000000),
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.TOP))
        root.setOnApplyWindowInsetsListener { _, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            scrim.layoutParams.height = s.top + dp(16)
            scrim.requestLayout()
            content.setPadding(s.left + dp(20), s.top + dp(8), s.right + dp(20), s.bottom + dp(110))
            bottom.setPadding(s.left + dp(20), dp(12), s.right + dp(20), s.bottom + dp(14))
            WindowInsets.CONSUMED
        }
        setContentView(root)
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
                }).apply { setPadding(0, dp(22), 0, dp(8)) })
            }
            list.addView(v)
        }
    }

    private fun row(s: Session, now: Long): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.ripple(Ui.rounded(context, Ui.SURFACE, 16))
            setOnClickListener { edit(s) }
        }
        r.addView(View(this).apply {
            background = when {
                s.aborted -> Ui.rounded(context, 0, 5, strokeColor = Ui.DIM)
                s.kind == Kind.SLEEP -> Ui.rounded(context, Ui.SLEEP, 5)
                else -> Ui.rounded(context, 0, 5, strokeColor = Ui.SLEEP)
            }
        }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(14) })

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
            text = details.joinToString("  ·  ")
            setPadding(0, dp(5), 0, 0)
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
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                AlertDialog.Builder(this@HistoryActivity)
                    .setTitle("Supprimer ${if (cafe) "cette caféine" else "cette lumière"} de ${Ui.clock(e.at)} ?")
                    .setPositiveButton("Supprimer") { _, _ -> Store.deleteEvent(this@HistoryActivity, e.id); render() }
                    .setNegativeButton("Garder", null)
                    .show()
            }
            background = Ui.ripple(Ui.rounded(context, Ui.BG, 16, strokeColor = Ui.SURFACE_2))
        }
        r.addView(android.widget.ImageView(this).apply {
            setImageResource(if (cafe) R.drawable.ic_coffee else R.drawable.ic_sun)
            imageTintList = android.content.res.ColorStateList.valueOf(if (cafe) Ui.CAFE else Ui.WAKE)
        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(12) })
        r.addView(Ui.text(this, 14f, Ui.DIM).apply {
            text = "${Ui.clock(e.at)}   ·   ${if (cafe) "Caféine" else "Lumière forte"}"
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
        AlertDialog.Builder(this)
            .setTitle("${Ui.dayShort(s.restStart)} · ${Ui.clock(s.restStart)} → ${Ui.clock(s.end)}")
            .setItems(arrayOf(
                "Modifier le début", "Modifier la fin", "Transformer en $other",
                if (s.aborted) "Compter comme sommeil" else "Marquer comme tentative (pas dormi)",
                "Supprimer",
            )) { _, i ->
                when (i) {
                    0 -> Pickers.dateTime(this, s.restStart, "Début") { t ->
                        save(s.copy(start = t, settled = null, stillAwake = emptyList()))
                    }
                    1 -> Pickers.dateTime(this, s.end, "Fin") { t -> save(s.copy(end = t)) }
                    2 -> save(s.copy(kind = if (s.kind == Kind.SLEEP) Kind.NAP else Kind.SLEEP))
                    3 -> save(s.copy(aborted = !s.aborted))
                    4 -> AlertDialog.Builder(this)
                        .setTitle("Supprimer cette session ?")
                        .setPositiveButton("Supprimer") { _, _ -> Store.delete(this, s.id); render() }
                        .setNegativeButton("Garder", null)
                        .show()
                }
            }
            .show()
    }

    private fun addManual() {
        AlertDialog.Builder(this)
            .setTitle("Ajouter")
            .setItems(arrayOf("Un sommeil", "Une sieste")) { _, i ->
                val kind = if (i == 0) Kind.SLEEP else Kind.NAP
                Pickers.dateTime(this, System.currentTimeMillis() - 8 * HOUR, "Endormi à…") { start ->
                    Pickers.dateTime(this, start + if (kind == Kind.SLEEP) 8 * HOUR else HOUR, "Réveillé à…") { end ->
                        save(Session(-1, kind, start, end))
                    }
                }
            }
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
