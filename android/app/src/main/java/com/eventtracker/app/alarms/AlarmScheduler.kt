package com.eventtracker.app.alarms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.eventtracker.app.data.EventDatabaseHelper
import com.eventtracker.app.data.PendingAlarmItem
import com.eventtracker.app.data.SessionStore
import java.time.Instant

/**
 * Schedules, cancels, and reconciles exact reminder alarms using
 * AlarmManager.setExactAndAllowWhileIdle().
 */
object AlarmScheduler {

    const val ACTION_FIRE_REMINDER = "com.eventtracker.app.ACTION_FIRE_REMINDER"
    const val ACTION_SNOOZE_REMINDER = "com.eventtracker.app.ACTION_SNOOZE_REMINDER"

    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val EXTRA_USER_ID = "extra_user_id"
    const val EXTRA_EVENT_ID = "extra_event_id"
    const val EXTRA_EVENT_TITLE = "extra_event_title"
    const val EXTRA_PLATFORM_NAME = "extra_platform_name"
    const val EXTRA_REGISTRATION_URL = "extra_registration_url"
    const val EXTRA_START_TIME_UTC = "extra_start_time_utc"
    const val EXTRA_ORIGINAL_TZ = "extra_original_tz"
    const val EXTRA_OFFSET_MINUTES = "extra_offset_minutes"

    fun canScheduleExactAlarms(context: Context): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun requestExactAlarmPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun schedule(context: Context, item: PendingAlarmItem): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!canScheduleExactAlarms(context)) {
            return false
        }

        val triggerMillis = runCatching { Instant.parse(item.triggerAtUtc).toEpochMilli() }
            .getOrNull() ?: return false

        // Skip reminders already more than 1 minute in the past
        if (triggerMillis < System.currentTimeMillis() - 60_000L) {
            return false
        }

        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_FIRE_REMINDER
            putExtra(EXTRA_REMINDER_ID, item.reminderId)
            putExtra(EXTRA_USER_ID, item.userId)
            putExtra(EXTRA_EVENT_ID, item.eventId)
            putExtra(EXTRA_EVENT_TITLE, item.eventTitle)
            putExtra(EXTRA_PLATFORM_NAME, item.platformName ?: "")
            putExtra(EXTRA_REGISTRATION_URL, item.registrationUrl ?: "")
            putExtra(EXTRA_START_TIME_UTC, item.startTimeUtc)
            putExtra(EXTRA_ORIGINAL_TZ, item.originalTz)
            putExtra(EXTRA_OFFSET_MINUTES, item.offsetMinutes)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            item.reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        alarmManager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            maxOf(triggerMillis, System.currentTimeMillis() + 1_000L),
            pendingIntent
        )
        return true
    }

    fun cancel(context: Context, reminderId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_FIRE_REMINDER
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    fun cancelAll(context: Context, reminderIds: List<String>) {
        reminderIds.forEach { cancel(context, it) }
    }

    /**
     * Reconcile AlarmManager after sync or login:
     * - Cancel alarms for reminders/events that are soft-deleted, completed, cancelled, or fired.
     * - Schedule/update exact alarms for all active unfired future reminders owned by `userId`.
     */
    fun reconcileAlarms(context: Context, userId: String): Int {
        val db = EventDatabaseHelper(context)
        val toCancel = db.getReminderIdsToCancel(userId)
        cancelAll(context, toCancel)

        val toSchedule = db.getUnfiredRemindersForScheduling(userId)
        var scheduled = 0
        for (item in toSchedule) {
            if (schedule(context, item)) {
                scheduled++
            }
        }
        return scheduled
    }

    fun rescheduleAllUnfired(context: Context): Int {
        val userId = SessionStore(context).getUserId() ?: return 0
        return reconcileAlarms(context, userId)
    }
}
