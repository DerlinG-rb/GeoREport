package com.example.georeport.notifications

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.georeport.data.ModerationClient
import com.example.georeport.data.UserStore
import com.example.georeport.domain.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Consulta las aprobaciones de la cuenta ciudadana mientras Inicio está en segundo plano. */
class ApprovalNotificationJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: Job? = null

    /** Impide consultar si ya no hay una sesión ciudadana vigente o avisos habilitados. */
    override fun onStartJob(params: JobParameters): Boolean {
        val inbox = ApprovalInbox(this)
        val identity = UserStore(this).sessionIdentity()
        if (identity?.second != Role.CIUDADANO || !ModerationClient.connected(identity.first) || !inbox.canNotify()) {
            cancel(this)
            return false
        }
        task = scope.launch {
            withContext(Dispatchers.IO) { inbox.refresh(identity.first) }
            task = null
            jobFinished(params, false)
        }
        return true
    }

    /** Cancela el trabajo cuando Android retira las condiciones de ejecución. */
    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        task = null
        return false
    }

    /** Libera las corrutinas del servicio. */
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 1002

        /** Programa una consulta periódica con red y conserva la programación tras reiniciar Android. */
        internal fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, ApprovalNotificationJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                .setPersisted(true)
                .build())
        }

        /** Elimina la consulta al salir de la sesión o desactivar las notificaciones. */
        internal fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }
    }
}
