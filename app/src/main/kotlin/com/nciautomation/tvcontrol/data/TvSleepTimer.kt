package com.nciautomation.tvcontrol.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nciautomation.tvcontrol.R
import com.nciautomation.tvcontrol.integration.AdapterFactory
import com.nciautomation.tvcontrol.security.KeystoreLgCredentials
import com.nciautomation.tvcontrol.security.SecretStore
import com.nciautomation.tvcontrol.ui.i18n.I18n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class SleepMode { OFF, TIMER, IDLE }

/** Estado persistido del apagado automático de la TV. [dueAtMs] = momento en que se apagará (0 si no hay). */
data class SleepState(val mode: SleepMode = SleepMode.OFF, val tvId: String? = null, val minutes: Int = 0, val dueAtMs: Long = 0)

/**
 * Apagado automático de la TV:
 *  - TIMER: se apaga al cumplirse X minutos desde que se programa.
 *  - IDLE: se apaga tras X minutos SIN usar el control desde este teléfono (cada orden reinicia la cuenta).
 * Se apoya en una alarma del sistema (sin servicio propio en ejecución) y funciona con la app cerrada,
 * siempre que el teléfono siga en el mismo Wi-Fi. Con ahorro de energía agresivo (p. ej. Xiaomi/MIUI)
 * el sistema puede retrasar la alarma: es una limitación del fabricante, no de la app.
 */
object TvSleepTimer {
    private const val SP = "nci_sleep"
    private const val CHANNEL = "tv_sleep"
    private const val NOTIF_ID = 4802
    private const val REQ = 4803
    const val ACTION = "com.nciautomation.tvcontrol.SLEEP_ALARM"
    private const val MIN_REARM_MS = 20_000L

    fun state(ctx: Context): SleepState {
        val sp = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)
        val mode = runCatching { SleepMode.valueOf(sp.getString("mode", null) ?: "OFF") }.getOrDefault(SleepMode.OFF)
        if (mode == SleepMode.OFF) return SleepState()
        return SleepState(mode, sp.getString("tv", null), sp.getInt("min", 0), sp.getLong("due", 0))
    }

    fun start(ctx: Context, tvId: String, mode: SleepMode, minutes: Int): SleepState {
        require(mode != SleepMode.OFF && minutes in 1..24 * 60)
        val st = SleepState(mode, tvId, minutes, System.currentTimeMillis() + minutes * 60_000L)
        save(ctx, st); arm(ctx, st.dueAtMs)
        return st
    }

    fun canExact(ctx: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm(ctx).canScheduleExactAlarms()

    fun cancel(ctx: Context) {
        save(ctx, SleepState()); alarm(ctx).cancel(pending(ctx))
    }

    /** Modo IDLE: cada acción del usuario sobre la TV retrasa el apagado (con limitación de escritura). */
    fun touch(ctx: Context, tvId: String): SleepState? {
        val st = state(ctx)
        if (st.mode != SleepMode.IDLE || st.tvId != tvId) return null
        val now = System.currentTimeMillis()
        val target = now + st.minutes * 60_000L
        if (target - st.dueAtMs < MIN_REARM_MS) return st
        val n = st.copy(dueAtMs = target)
        save(ctx, n); arm(ctx, target)
        return n
    }

    private fun save(ctx: Context, st: SleepState) {
        ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            .putString("mode", st.mode.name).putString("tv", st.tvId).putInt("min", st.minutes).putLong("due", st.dueAtMs).apply()
    }

    private fun alarm(ctx: Context) = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx.applicationContext, REQ, Intent(ctx.applicationContext, SleepReceiver::class.java).setAction(ACTION).setPackage(ctx.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun arm(ctx: Context, at: Long) {
        val am = alarm(ctx); val pi = pending(ctx)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Llamado por la alarma. Devuelve cuando terminó (con el tiempo límite de [SleepReceiver]). */
    suspend fun onAlarm(ctx: Context) {
        val app = ctx.applicationContext
        I18n.init(app)
        val st = state(app)
        if (st.mode == SleepMode.OFF || st.tvId == null) return
        val now = System.currentTimeMillis()
        if (now + 5_000 < st.dueAtMs) { arm(app, st.dueAtMs); return } // se reprogramó mientras tanto
        save(app, SleepState()) // una sola vez; no se repite
        val ok = powerOff(app, st.tvId)
        notify(app, if (ok == null) "TV apagada" else ok)
    }

    /** null = apagada; texto = motivo del fallo. */
    private suspend fun powerOff(ctx: Context, tvId: String): String? {
        val tv = TvRepository(ctx).tvs.value.firstOrNull { it.id == tvId } ?: return "No se pudo apagar la TV"
        val net = LocalNetwork(ctx)
        try {
            if (!net.isOnLocalNetwork()) return "No se pudo apagar la TV"
            val secrets = SecretStore(ctx)
            val a = AdapterFactory.create(
                tv.protocol, tv.ip, tv.port,
                AdapterFactory.Deps(http = net.httpClient(), socketFactory = net.socketFactory(), secrets = secrets.scoped(tvId),
                    lgCredentials = KeystoreLgCredentials(secrets, tvId), clientName = "NCI TV Control"),
            ) ?: return "No se pudo apagar la TV"
            return try {
                val done = withTimeoutOrNull(8_000) {
                    a.connect().getOrElse { return@withTimeoutOrNull false }
                    a.powerOff().isSuccess
                }
                if (done == true) null else "No se pudo apagar la TV"
            } finally { a.close() }
        } catch (_: Throwable) {
            return "No se pudo apagar la TV"
        } finally { net.close() }
    }

    private fun notify(ctx: Context, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, I18n.tr("Apagado automático de la TV"), NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle("NCI TV Control").setContentText(I18n.tr(text))
            .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_LOW).build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }
}

/** Recibe la alarma del apagado automático y trabaja en segundo plano con el tiempo que concede el sistema. */
class SleepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TvSleepTimer.ACTION) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TvSleepTimer.onAlarm(context) } finally { pending.finish() }
        }
    }
}
