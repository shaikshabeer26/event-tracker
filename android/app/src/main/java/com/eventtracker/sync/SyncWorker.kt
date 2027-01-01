package com.eventtracker.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.eventtracker.app.alarms.AlarmScheduler
import com.eventtracker.app.data.EventDatabaseHelper
import com.eventtracker.app.data.SessionStore
import com.eventtracker.app.network.AuthApiClient
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker performing two-way LWW delta sync with POST /sync
 * and reconciling AlarmManager exact alarms afterward.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val sessionStore = SessionStore(applicationContext)
        val session = sessionStore.getSession() ?: return Result.success()
        val db = EventDatabaseHelper(applicationContext)
        val api = AuthApiClient(sessionStore)

        val outgoingEvents = db.getEventsForSync(session.userId, session.lastSyncedAt)
        val outgoingReminders = db.getRemindersForSync(session.userId, session.lastSyncedAt)

        val syncResult = api.syncDelta(
            userId = session.userId,
            lastSyncedAt = session.lastSyncedAt,
            outgoingEvents = outgoingEvents,
            outgoingReminders = outgoingReminders
        )

        return syncResult.fold(
            onSuccess = { delta ->
                db.applyServerDelta(session.userId, delta.events, delta.reminders)
                sessionStore.updateLastSyncedAt(delta.serverTime)
                AlarmScheduler.reconcileAlarms(applicationContext, session.userId)
                Result.success()
            },
            onFailure = { err ->
                if (err.message == "UNAUTHORIZED") {
                    sessionStore.clear()
                    Result.failure()
                } else {
                    Result.retry()
                }
            }
        )
    }
}

object SyncScheduler {
    private const val PERIODIC_WORK_NAME = "event_tracker_periodic_sync"
    private const val IMMEDIATE_WORK_NAME = "event_tracker_immediate_sync"

    private val networkConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(networkConstraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(networkConstraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(IMMEDIATE_WORK_NAME)
    }
}
