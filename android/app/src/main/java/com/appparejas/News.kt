package com.appparejas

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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * News.kt — Avisos sin contenido (opcionales). El móvil pregunta al servidor cada media hora si hay algo nuevo, sin
 * pasar por Google. El aviso dice «Hay novedades» y nada más: ni quién, ni qué, ni en qué grupo.
 *
 * Pregunta con una llave aparte (GET /news), no con la sesión: renovar la sesión en segundo plano gasta el refresh
 * token y, si se corta a medias, la cerraría.
 */
object NewsAlerts {
    private const val JOB_ID = 1
    private const val NOTICE_ID = 1
    private const val CHANNEL = "news"

    /** La app está en pantalla: lo nuevo ya se ve y no hace falta avisar. */
    @Volatile var visible = false

    fun canNotify(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun schedule(ctx: Context) {
        val jobs = ctx.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB_ID) != null) return   // volver a programarlo empezaría la cuenta de nuevo
        jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, NewsJob::class.java))
            .setPeriodic(News.EVERY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }
    fun cancel(ctx: Context) { ctx.getSystemService(JobScheduler::class.java).cancel(JOB_ID); clear(ctx) }
    /** Quita el aviso: ya se ha abierto la app. */
    fun clear(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(NOTICE_ID)

    suspend fun check(ctx: Context) {
        val store = TokenStore(ctx)
        val token = store.newsToken ?: return cancel(ctx)
        val latest = try { Api(store = store).news(token) }
            catch (e: Api.HttpError) {   // la llave ya no vale: la app pide otra al abrirse, si la sesión sigue
                if (e.code == 401 && store.newsToken == token) { store.newsToken = null; cancel(ctx) }
                return
            }
        if (!News.tell(latest, store.newsTold, visible)) return
        store.newsTold = latest
        show(ctx)
    }

    private fun show(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.news_title), NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(ctx.getString(R.string.news_notice))
            .setContentIntent(PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setLocalOnly(true)   // no se copia a un reloj ni a otros aparatos
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(NOTICE_ID, n) } catch (e: SecurityException) { /* sin permiso para avisar */ }
    }
}

/** Lo lanza el sistema, aunque la app esté cerrada. */
class NewsJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.IO).launch {
            runCatching { NewsAlerts.check(applicationContext) }   // sin conexión: se mira en la próxima
            if (isActive) jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return false }
}
