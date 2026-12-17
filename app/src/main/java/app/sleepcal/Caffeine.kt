package app.sleepcal

import kotlin.math.exp
import kotlin.math.ln

/**
 * Caféine encore présente dans le corps (Kotlin pur).
 * Modèle à un compartiment avec absorption d'ordre 1 (équation de Bateman), deux vitesses :
 *  - libération immédiate (café, part « classique » des boissons) : pic vers 1 h ;
 *  - libération lente / ciblée / microencapsulée (Madmonq, NewCaff de Holy) : pic vers 4 h.
 * Ordres de grandeur seulement : la demi-vie réelle varie de ~3 à 7 h selon les personnes.
 */
object Caffeine {
    const val HALF_LIFE_H = 5.0
    const val FAST_ABSORPTION_H = 0.25
    const val SLOW_ABSORPTION_H = 2.0
    const val DEFAULT_MG = 80            // entrée sans dose (ancienne version) : une tasse de café
    const val ACTIVE_THRESHOLD = 50.0    // au-delà, la nuit compte comme « avec caféine »

    private val ke = ln(2.0) / HALF_LIFE_H

    /** mg dans le corps [hours] après une prise de [dose] mg absorbée avec une demi-vie [absorptionH]. */
    fun amount(dose: Double, hours: Double, absorptionH: Double): Double {
        if (hours <= 0 || dose <= 0) return 0.0
        val ka = ln(2.0) / absorptionH
        return dose * ka / (ka - ke) * (exp(-ke * hours) - exp(-ka * hours))
    }

    /** Somme des mg encore actifs à l'instant [at]. */
    fun active(events: List<Event>, at: Long): Double = events
        .filter { it.type == EventType.CAFFEINE && it.at <= at && at - it.at < 36 * HOUR }
        .sumOf { e ->
            val h = (at - e.at) / HOUR.toDouble()
            val total = (e.mg ?: DEFAULT_MG).toDouble()
            val slow = (e.slowMg ?: 0).toDouble().coerceIn(0.0, total)
            amount(total - slow, h, FAST_ABSORPTION_H) + amount(slow, h, SLOW_ABSORPTION_H)
        }

    /** Un produit et sa dose par prise. */
    data class Preset(val name: String, val mg: Int, val slowMg: Int)

    // Chiffres des étiquettes :
    //  - Madmonq, 1 tablette : 135 mg « targeted-release » + 20 mg classique = 155 mg.
    //  - Holy Energy, 1 shaker de 7 g dans 500 ml : 80 mg via NewCaff (compté lent) + 80 mg naturelle = 160 mg.
    val DEFAULT_PRESETS = listOf(
        Preset("Madmonq · 1 tablette", 155, 135),
        Preset("Holy Energy · 1 shaker", 160, 80),
        Preset("Café · 1 tasse", 80, 0),
    )

    /** Anciennes valeurs par défaut (Holy à 100 mg : faux) → valeurs actuelles. */
    fun migrate(p: Preset): Preset = when {
        p.name == "Holy Energy · 1 dose" && p.mg == 100 && p.slowMg == 50 -> DEFAULT_PRESETS[1]
        p.name == "Madmonq · 1 pastille" -> p.copy(name = DEFAULT_PRESETS[0].name)
        else -> p
    }

    fun migrate(e: Event): Event {
        if (e.type != EventType.CAFFEINE || e.label == null) return e
        val p = migrate(Preset(e.label, e.mg ?: return e, e.slowMg ?: 0))
        return e.copy(label = p.name, mg = p.mg, slowMg = p.slowMg)
    }

    /** « Holy Energy · 1 shaker » → « Holy Energy » pour un bouton. */
    fun short(p: Preset) = p.name.substringBefore(" · ")
}
