package app.sleepcal

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/**
 * Lit l'historique système verrouillage / déverrouillage (Accès aux données d'utilisation).
 * Lecture locale, à la demande : aucun service en fond.
 */
object Usage {
    fun granted(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName,
        ) == AppOpsManager.MODE_ALLOWED
    }

    /** Intervalles où le tel était déverrouillé entre [from] et [to], ou null si indisponible. */
    fun unlocked(ctx: Context, from: Long, to: Long): List<Pair<Long, Long>>? {
        if (!granted(ctx)) return null
        return try {
            val events = ctx.getSystemService(UsageStatsManager::class.java)
                .queryEvents(from - 6 * HOUR, to) // marge : connaître l'état au moment de l'appui
            val start = from - 6 * HOUR
            val keyguard = Intervals(UsageEvents.Event.KEYGUARD_HIDDEN, UsageEvents.Event.KEYGUARD_SHOWN, start)
            val screen = Intervals(UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE, start)
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                keyguard.feed(e.eventType, e.timeStamp)
                screen.feed(e.eventType, e.timeStamp)
            }
            // Déverrouillage = vrai usage. Sans verrouillage configuré, on retombe sur l'écran allumé.
            val src = if (keyguard.seen) keyguard else screen
            src.close(to)
            src.list.mapNotNull { (a, b) ->
                val ca = maxOf(a, from)
                val cb = minOf(b, to)
                if (cb > ca) ca to cb else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private class Intervals(val on: Int, val off: Int, val windowStart: Long) {
        val list = mutableListOf<Pair<Long, Long>>()
        var openSince: Long? = null
        var seen = false

        fun feed(type: Int, t: Long) {
            when (type) {
                on -> { seen = true; if (openSince == null) openSince = t }
                off -> {
                    // un « off » sans « on » avant : déjà déverrouillé au début de la fenêtre
                    val since = openSince ?: if (!seen) windowStart else null
                    since?.let { list += it to t }
                    seen = true
                    openSince = null
                }
            }
        }

        fun close(t: Long) {
            openSince?.let { list += it to t }
            openSince = null
        }
    }
}
