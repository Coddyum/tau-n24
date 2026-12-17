package app.sleepcal

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import app.sleepcal.Ui.dp
import kotlin.math.abs

/** Ton rythme : le décalage en grand, les durées, puis ce que caféine et lumière changent chez toi. */
class RhythmActivity : Activity() {

    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(Ui.header(this, "Ton rythme"))
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)
        setContentView(Ui.scaffold(this, content).root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun render() {
        body.removeAllViews()
        val now = System.currentTimeMillis()
        val events = Store.events(this)
        val m = Predictor.build(Store.all(this), now, now + DAY, events)
        val drift = m.drift
        val period = m.period
        if (!m.ready || drift == null || period == null) {
            body.addView(Ui.text(this, 15f, Ui.DIM).apply {
                text = "Disponible après ${Predictor.MIN_NIGHTS} nuits enregistrées (${m.nights} / ${Predictor.MIN_NIGHTS})."
                setLineSpacing(dp(4).toFloat(), 1f)
            }, lp(24))
            return
        }

        // ---- le décalage, en clair
        body.addView(Ui.text(this, 64f, Ui.TEXT, Ui.W.LIGHT).apply { text = Ui.signed(drift); letterSpacing = -0.02f }, lp(36))
        body.addView(Ui.text(this, 17f, Ui.DIM).apply { text = "de décalage chaque jour" }, lp(10))
        body.addView(Ui.text(this, 15f, Ui.FAINT).apply {
            text = if (abs(drift) < 5 * MIN) "Ton corps suit des journées de 24 h : ton sommeil revient à peu près à la même heure."
            else "Ton corps vit des journées de ${Ui.dur(period)} : ton sommeil arrive environ " +
                "${Ui.dur(drift)} plus ${if (drift > 0) "tard" else "tôt"} chaque jour."
            setLineSpacing(dp(4).toFloat(), 1f)
        }, lp(18))

        // ---- durées
        val stats = Ui.card(this)
        fun stat(label: String, sub: String, value: String, first: Boolean = false) {
            if (!first) stats.addView(Ui.hairline(this), LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { topMargin = dp(14); bottomMargin = dp(14) })
            stats.addView(Ui.pair(this, label, value, Ui.TEXT, Ui.TEXT))
            stats.addView(Ui.text(this, 13f, Ui.FAINT).apply { text = sub }, lp(4))
        }
        m.sleep?.let { stat("Sommeil", "par nuit, en moyenne", Ui.dur(it), first = true) }
        m.awake?.let { stat("Éveil", "entre deux nuits", Ui.dur(it)) }
        stat("Cycle complet", "sommeil + éveil", Ui.dur(period))
        body.addView(stats, lp(32))
        body.addView(Ui.text(this, 13f, Ui.FAINT).apply {
            text = if (m.nights < Predictor.CALIBRATED_NIGHTS)
                "Calibrage : ${m.nights} / ${Predictor.CALIBRATED_NIGHTS} nuits. La précision s'améliore chaque nuit."
            else "Calculé sur tes ${m.nights} dernières nuits, les plus récentes comptent davantage."
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(4), 0, dp(4), 0)
        }, lp(12))

        // ---- effets mesurés sur tes nuits
        body.addView(Ui.text(this, 19f, Ui.TEXT).apply { text = "Ce que tes données montrent" }, lp(44))
        val card = Ui.card(this)
        fun effect(label: String, effect: Effect, unit: String, first: Boolean = false) {
            if (!first || card.childCount > 0) card.addView(Ui.hairline(this), LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { topMargin = dp(14); bottomMargin = dp(14) })
            val v = effect.delta
            card.addView(Ui.pair(this, label,
                if (v == null) "—" else Insights.describe(v),
                Ui.TEXT, if (v == null) Ui.FAINT else Ui.SLEEP))
            card.addView(Ui.text(this, 13f, Ui.FAINT).apply {
                text = if (v == null) "Encore ${effect.missing} nuit${if (effect.missing > 1) "s" else ""} avant de pouvoir comparer"
                else "$unit · ${effect.withN} nuits avec, ${effect.withoutN} sans"
                setLineSpacing(dp(3).toFloat(), 1f)
            }, lp(4))
        }
        val perMg = m.caffeinePerMg
        if (perMg != 0.0) {
            card.addView(Ui.pair(this, "Caféine active au coucher",
                "${Ui.signed((perMg * 100).toLong())} / 100 mg", Ui.TEXT, Ui.SLEEP))
            card.addView(Ui.text(this, 13f, Ui.FAINT).apply {
                text = "Mesuré sur tes ${m.nights} nuits · pris en compte dans la prévision de ce soir"
                setLineSpacing(dp(3).toFloat(), 1f)
            }, lp(4))
        } else {
            effect("Caféine active au coucher", Insights.caffeine(m.fits, events), "sur l'endormissement", first = true)
        }
        effect("Lumière forte au réveil", Insights.light(m.fits, events, evening = false), "sur la nuit suivante", first = false)
        effect("Lumière forte avant le coucher", Insights.light(m.fits, events, evening = true), "sur la nuit suivante")
        body.addView(card, lp(16))
        body.addView(Ui.text(this, 13f, Ui.FAINT).apply {
            text = "Comparaison entre tes propres nuits, par rapport à ta tendance. Pas un avis médical."
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(4), 0, dp(4), 0)
        }, lp(12))
    }
}
