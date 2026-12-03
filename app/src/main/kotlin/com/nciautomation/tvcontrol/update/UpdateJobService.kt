package com.nciautomation.tvcontrol.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nciautomation.tvcontrol.MainActivity
import com.nciautomation.tvcontrol.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Comprobación periódica en segundo plano (cada ~6 h, solo con internet, también tras reiniciar el
 * teléfono). Si hay una versión nueva avisa con una notificación; al tocarla se abre la app con la hoja
 * de actualización. Una versión se notifica UNA sola vez. Usa JobScheduler del sistema: sin servicios
 * propios en ejecución ni consumo cuando no toca comprobar.
 */
class UpdateJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            var retry = false
            try {
                val checker = UpdateChecker(applicationContext)
                checker.check().onSuccess { r -> if (r != null) notify(applicationContext, checker, r) }
                    .onFailure { retry = true }
            } catch (_: Throwable) { retry = true }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }

    companion object {
        private const val JOB_ID = 4801
        const val CHANNEL = "updates"
        const val EXTRA_OPEN_UPDATE = "open_update"
        private const val PERIOD_MS = 6L * 3600 * 1000

        /** Programa la comprobación periódica (idempotente: no reinicia el plazo si ya existe). */
        fun schedule(context: Context) {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(JOB_ID) != null) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .build()
            runCatching { js.schedule(info) }
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun notify(ctx: Context, checker: UpdateChecker, r: AppRelease) {
            if (!canNotify(ctx) || checker.wasNotified(r.version)) return
            com.nciautomation.tvcontrol.ui.i18n.I18n.init(ctx)
            val tr = { s: String -> com.nciautomation.tvcontrol.ui.i18n.I18n.tr(s) }
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Actualizaciones"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = tr("Avisa cuando hay una nueva versión de NCI TV Control")
            })
            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(EXTRA_OPEN_UPDATE, true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(tr("NCI TV Control ${r.version} disponible"))
                .setContentText(tr("Toca para ver las novedades y actualizar."))
                .setStyle(NotificationCompat.BigTextStyle().bigText(r.notes.take(300).ifBlank { tr("Toca para ver las novedades y actualizar.") }))
                .setContentIntent(open).setAutoCancel(true).setColor(0xFF2F7BFF.toInt())
                .build()
            nm.notify(JOB_ID, n)
            checker.markNotified(r.version)
        }
    }
}
