package dev.r9.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.r9.Prefs
import dev.r9.feed.Channels
import java.util.concurrent.Executors

/** The background refresh: a periodic JobScheduler job, on any network or on an unmetered one
 *  only ("Wi-Fi only"), kept across restarts. Android decides the exact moment within each
 *  period, batching it with other apps' work to save the battery. */
class RefreshJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        worker.execute {
            try {
                if (!Refresher.running) Refresher.refreshBlocking(app, Channels.enabled(app), background = true)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 9001
        private val worker = Executors.newSingleThreadExecutor()

        /** Schedules the job as Settings say now, or cancels it ("never"). */
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val minutes = Prefs.refreshMinutes(context)
            if (minutes <= 0) {
                scheduler.cancel(JOB_ID)
                return
            }
            val network = if (Prefs.wifiOnly(context)) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
            val period = minutes * 60_000L
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null && existing.intervalMillis == period && existing.networkType == network) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, RefreshJob::class.java))
                .setRequiredNetworkType(network)
                .setPeriodic(period, period / 3)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }
    }
}

/** After an update of R9 the job is scheduled again (an update drops it). */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) RefreshJob.schedule(context)
    }
}
