package io.github.sinayanaik.expenses.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.sinayanaik.expenses.background
import io.github.sinayanaik.expenses.syncer
import kotlinx.coroutines.launch

/** Sends a change once there is a connection, also when the app is closed by then: a payment saved from the banner. */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        background.launch { jobFinished(params, syncer.sync() == SyncStatus.Offline) }
        return true
    }

    override fun onStopJob(params: JobParameters) = true          // the connection went away: again later

    companion object {
        private const val ID = 1
        private const val SETTLE = 1_500L                        // several changes in a row go together

        fun schedule(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(ID, ComponentName(context, SyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(SETTLE).build())
        }
        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
