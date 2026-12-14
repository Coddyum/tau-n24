package app.sleepcal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/** Le module de l'écran verrouillé : une notification persistante avec ses boutons. */
object Notif {
    private const val CHANNEL = "session"
    private const val ID = 1
    const val ACTION_WAKE = "app.sleepcal.WAKE"
    const val ACTION_STILL_AWAKE = "app.sleepcal.STILL_AWAKE"
    const val ACTION_ABORT = "app.sleepcal.ABORT"
    const val ACTION_UNDO_ABORT = "app.sleepcal.UNDO_ABORT"
    const val ACTION_RESUME = "app.sleepcal.RESUME"
    const val ACTION_REPOST = "app.sleepcal.REPOST"
    const val ACTION_GLANCE = "app.sleepcal.GLANCE"
    const val ACTION_TOGGLE = "app.sleepcal.TOGGLE"
    const val ACTION_START_SLEEP = "app.sleepcal.START_SLEEP"
    const val ACTION_START_NAP = "app.sleepcal.START_NAP"
    private const val GLANCE_CHANNEL = "glance"
    private const val GLANCE_ID = 2

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun channel(ctx: Context) {
        if (nm(ctx).getNotificationChannel(CHANNEL) != null) return
        // IMPORTANCE_DEFAULT pour rester visible sur l'écran verrouillé, mais muet.
        val ch = NotificationChannel(CHANNEL, "Sommeil en cours", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Boutons sur l'écran verrouillé"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm(ctx).createNotificationChannel(ch)
    }

    private fun glanceChannel(ctx: Context) {
        if (nm(ctx).getNotificationChannel(GLANCE_CHANNEL) != null) return
        val ch = NotificationChannel(GLANCE_CHANNEL, "Coup d'œil écran verrouillé", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Prochain sommeil, plages éveillées, boutons Dormir / Sieste"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm(ctx).createNotificationChannel(ch)
    }

    /** Carte permanente de l'écran verrouillé quand aucune session n'est en cours. */
    fun showGlance(ctx: Context, info: Glance.Info, card: android.graphics.Bitmap) {
        glanceChannel(ctx)
        val big = android.widget.RemoteViews(ctx.packageName, R.layout.notif_glance).apply {
            setImageViewBitmap(R.id.card, card)
        }
        val n = Notification.Builder(ctx, GLANCE_CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(info.title)
            .setContentText(info.text)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomBigContentView(big)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(ctx))
            .addAction(action(ctx, "Dormir", broadcast(ctx, ACTION_START_SLEEP, 7)))
            .addAction(action(ctx, "Sieste", broadcast(ctx, ACTION_START_NAP, 8)))
            .build()
        nm(ctx).notify(GLANCE_ID, n)
    }

    fun cancelGlance(ctx: Context) = nm(ctx).cancel(GLANCE_ID)

    private fun broadcast(ctx: Context, action: String, req: Int, id: Long? = null) =
        PendingIntent.getBroadcast(
            ctx, req,
            Intent(ctx, ActionReceiver::class.java).setAction(action).apply { id?.let { putExtra("id", it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(ctx: Context, label: String, pi: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_moon), label, pi).build()

    private fun base(ctx: Context) = Notification.Builder(ctx, CHANNEL)
        .setSmallIcon(R.drawable.ic_moon)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(openApp(ctx))

    fun showActive(ctx: Context, s: Session) {
        channel(ctx)
        val text = s.stillAwake.maxOrNull()?.let { "Pas encore endormi · noté à ${Ui.clock(it)}" }
            ?: "« Réveillé » au réveil · « Je me relève » si pas sommeil"
        val n = base(ctx)
            .setContentTitle(if (s.kind == Kind.SLEEP) "Sommeil en cours" else "Sieste en cours")
            .setContentText(text)
            .setSubText(Glance.build(ctx).title.takeIf { it.startsWith("Réveil prévu") })
            .setWhen(s.start)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setDeleteIntent(broadcast(ctx, ACTION_REPOST, 2))
            .addAction(action(ctx, "Réveillé", broadcast(ctx, ACTION_WAKE, 1)))
            .addAction(action(ctx, "Pas endormi", broadcast(ctx, ACTION_STILL_AWAKE, 3)))
            .addAction(action(ctx, "Je me relève", broadcast(ctx, ACTION_ABORT, 4)))
            .build()
        nm(ctx).notify(ID, n)
    }

    /** Après le réveil : confirmation, avec « Je me rendors » pendant 3 h. */
    fun confirmWake(ctx: Context, s: Session) {
        channel(ctx)
        val end = s.end ?: return
        val n = base(ctx)
            .setContentTitle(if (s.kind == Kind.SLEEP) "Réveil noté" else "Sieste notée")
            .setContentText("${Ui.dur(end - s.restStart)} de repos")
            .setAutoCancel(true)
            .setTimeoutAfter(3 * HOUR)
            .addAction(action(ctx, "Je me rendors", broadcast(ctx, ACTION_RESUME, 5)))
            .build()
        nm(ctx).notify(ID, n)
    }

    /** Après « Je me relève » : confirmation, annulable en cas d'erreur de doigt. */
    fun confirmAbort(ctx: Context, s: Session) {
        channel(ctx)
        val n = base(ctx)
            .setContentTitle("Tentative notée")
            .setContentText("Pas comptée comme sommeil")
            .setAutoCancel(true)
            .setTimeoutAfter(15 * MIN)
            .addAction(action(ctx, "Annuler : j'ai dormi", broadcast(ctx, ACTION_UNDO_ABORT, 6, s.id)))
            .build()
        nm(ctx).notify(ID, n)
    }

    fun cancel(ctx: Context) = nm(ctx).cancel(ID)
}

/** Logique partagée entre l'écran et les boutons de notification. */
object Actions {
    /** Après chaque changement : l'écran ouvert, l'écran verrouillé, la tuile et le widget. */
    private fun done(ctx: Context) {
        Store.changed()
        Glance.refresh(ctx)
    }

    /** Fenêtre pendant laquelle « je me suis rendormi » reste proposé après un réveil. */
    const val RESUME_WINDOW = 6 * HOUR

    fun start(ctx: Context, kind: Kind, at: Long = System.currentTimeMillis()) {
        Store.start(ctx, kind, at)?.let { Notif.showActive(ctx, it) }
        done(ctx)
    }

    /** Renvoie la session terminée, ou null s'il n'y en avait pas. */
    fun wake(ctx: Context, fromNotif: Boolean, at: Long = System.currentTimeMillis()): Session? {
        var s = Store.wake(ctx, at)
        if (s != null) s = settle(ctx, s)
        if (s != null && fromNotif) Notif.confirmWake(ctx, s) else Notif.cancel(ctx)
        done(ctx)
        return s
    }

    /** « Pas encore endormi » : on note l'instant, la session continue. */
    fun stillAwake(ctx: Context, at: Long = System.currentTimeMillis()) {
        val a = Store.active(ctx) ?: return
        Store.update(ctx, a.id) { it.copy(stillAwake = it.stillAwake + at) }?.let { Notif.showActive(ctx, it) }
        done(ctx)
    }

    /** « Je me relève » : pas sommeil ou insomnie. La session devient une tentative. */
    fun abort(ctx: Context, fromNotif: Boolean) {
        val s = Store.wake(ctx) ?: return
        val done = Store.update(ctx, s.id) { it.copy(aborted = true) } ?: return
        if (fromNotif) Notif.confirmAbort(ctx, done) else Notif.cancel(ctx)
        done(ctx)
    }

    fun undoAbort(ctx: Context, id: Long) {
        Store.update(ctx, id) { it.copy(aborted = false) }?.let { settle(ctx, it) }
        Notif.cancel(ctx)
        done(ctx)
    }

    /** Dernier réveil récent qu'on peut encore « annuler » par un rendormissement. */
    fun resumable(ctx: Context, now: Long = System.currentTimeMillis()): Session? {
        if (Store.active(ctx) != null) return null
        val s = Store.lastEnded(ctx) ?: return null
        return if (!s.aborted && now - s.end!! < RESUME_WINDOW) s else null
    }

    /** « Je me rendors » : la session reprend, le réveil validé est gardé comme faux réveil. */
    fun resume(ctx: Context) {
        val s = resumable(ctx) ?: return
        Store.update(ctx, s.id) { it.copy(end = null, falseWakes = it.falseWakes + it.end!!) }
            ?.let { Notif.showActive(ctx, it) }
        done(ctx)
    }

    /** « Je me suis rendormi et je viens de me réveiller » : le réveil est repoussé à [at]. */
    fun extend(ctx: Context, at: Long = System.currentTimeMillis()) {
        val s = resumable(ctx, at) ?: return
        Store.update(ctx, s.id) { it.copy(end = at, falseWakes = it.falseWakes + it.end!!) }
            ?.let { settle(ctx, it) }
        Notif.cancel(ctx)
        done(ctx)
    }

    /** Garde verrouillage : recale le début sur le moment où le tel a été posé pour de bon. */
    fun settle(ctx: Context, s: Session): Session {
        val end = s.end ?: return s
        val uses = Usage.unlocked(ctx, s.start, end) ?: return s
        val settled = LockGuard.settledAt(s.start, end, uses)
        val done = s.copy(settled = if (settled - s.start >= MIN) settled else null)
        Store.put(ctx, done)
        return done
    }

    fun cancelActive(ctx: Context) {
        Store.active(ctx)?.let { Store.delete(ctx, it.id) }
        Notif.cancel(ctx)
        done(ctx)
    }

    fun restoreNotif(ctx: Context) {
        Store.active(ctx)?.let { Notif.showActive(ctx, it) }
    }

    fun setDemo(ctx: Context, on: Boolean) {
        Notif.cancel(ctx)
        Store.setDemo(ctx, on)
        restoreNotif(ctx)
        done(ctx)
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Notif.ACTION_WAKE -> Actions.wake(ctx, fromNotif = true)
            Notif.ACTION_STILL_AWAKE -> Actions.stillAwake(ctx)
            Notif.ACTION_ABORT -> Actions.abort(ctx, fromNotif = true)
            Notif.ACTION_UNDO_ABORT -> Actions.undoAbort(ctx, intent.getLongExtra("id", -1))
            Notif.ACTION_RESUME -> Actions.resume(ctx)
            Notif.ACTION_REPOST -> Actions.restoreNotif(ctx)
            Notif.ACTION_GLANCE -> Glance.refresh(ctx, force = true)
            Notif.ACTION_START_SLEEP -> Actions.start(ctx, Kind.SLEEP)
            Notif.ACTION_START_NAP -> Actions.start(ctx, Kind.NAP)
            Notif.ACTION_TOGGLE ->
                if (Store.active(ctx) == null) Actions.start(ctx, Kind.SLEEP) else Actions.wake(ctx, fromNotif = true)
        }
    }
}

/** Après un redémarrage, la notification disparaît : on la remet si un sommeil est en cours. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            Actions.restoreNotif(ctx)
            Glance.refresh(ctx, force = true)
        }
    }
}
