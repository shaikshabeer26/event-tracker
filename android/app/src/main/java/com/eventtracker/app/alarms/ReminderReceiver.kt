package com.eventtracker.app.alarms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.eventtracker.app.MainActivity
import com.eventtracker.app.R
import com.eventtracker.app.data.EventDatabaseHelper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AlarmScheduler.ACTION_FIRE_REMINDER -> fireReminder(context, intent)
            AlarmScheduler.ACTION_SNOOZE_REMINDER -> snoozeReminder(context, intent)
        }
    }

    private fun fireReminder(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(AlarmScheduler.EXTRA_REMINDER_ID)
        val userId = intent.getStringExtra(AlarmScheduler.EXTRA_USER_ID)
        if (reminderId.isNullOrBlank() || userId.isNullOrBlank()) {
            Log.w(TAG, "Skipping reminder with missing reminder or user ID.")
            return
        }

        val database = EventDatabaseHelper(context)
        val pending = database.getPendingAlarmById(userId, reminderId) ?: return
        val eventId = intent.getStringExtra(AlarmScheduler.EXTRA_EVENT_ID) ?: pending.eventId
        if (eventId != pending.eventId) {
            Log.w(TAG, "Skipping reminder with mismatched event ID.")
            return
        }

        val eventTitle = intent.getStringExtra(AlarmScheduler.EXTRA_EVENT_TITLE) ?: pending.eventTitle
        val platformName = intent.getStringExtra(AlarmScheduler.EXTRA_PLATFORM_NAME)
            ?: pending.platformName.orEmpty()
        val registrationUrl = intent.getStringExtra(AlarmScheduler.EXTRA_REGISTRATION_URL)
            ?: pending.registrationUrl.orEmpty()
        val startTimeUtc = intent.getStringExtra(AlarmScheduler.EXTRA_START_TIME_UTC)
            ?: pending.startTimeUtc
        val originalTimeZone = intent.getStringExtra(AlarmScheduler.EXTRA_ORIGINAL_TZ)
            ?: pending.originalTz
        val offsetMinutes = intent.getIntExtra(
            AlarmScheduler.EXTRA_OFFSET_MINUTES,
            pending.offsetMinutes
        )

        database.markReminderFired(userId, reminderId)
        if (!hasNotificationPermission(context)) {
            Log.w(TAG, "Notification permission is not granted; reminder was marked as fired.")
            return
        }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(context, notificationManager)

        val contentIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmScheduler.EXTRA_EVENT_ID, eventId)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            reminderId.hashCode(),
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val eventStart = formatLocalStart(startTimeUtc, originalTimeZone)
        val reminderLabel = formatOffset(offsetMinutes)
        val content = buildString {
            append("Starts ")
            append(eventStart)
            if (platformName.isNotBlank()) {
                append(" · ")
                append(platformName)
            }
            append(" · ")
            append(reminderLabel)
            append(" reminder")
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(eventTitle)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)

        if (registrationUrl.startsWith("http", ignoreCase = true)) {
            val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(registrationUrl)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                (reminderId + "_open").hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_view,
                "Open Registration Link",
                openPendingIntent
            )
        }

        val snoozeIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = AlarmScheduler.ACTION_SNOOZE_REMINDER
            putExtra(AlarmScheduler.EXTRA_REMINDER_ID, reminderId)
            putExtra(AlarmScheduler.EXTRA_USER_ID, userId)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            (reminderId + "_snooze").hashCode(),
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(
            android.R.drawable.ic_popup_reminder,
            "Snooze 10m",
            snoozePendingIntent
        )

        notificationManager.notify(reminderId.hashCode(), builder.build())
    }

    private fun snoozeReminder(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(AlarmScheduler.EXTRA_REMINDER_ID)
        val userId = intent.getStringExtra(AlarmScheduler.EXTRA_USER_ID)
        if (reminderId.isNullOrBlank() || userId.isNullOrBlank()) {
            Log.w(TAG, "Skipping snooze with missing reminder or user ID.")
            return
        }

        val database = EventDatabaseHelper(context)
        if (database.getPendingAlarmById(userId, reminderId) == null) return

        database.snoozeReminder(userId, reminderId, SNOOZE_MINUTES)
        val snoozedReminder = database.getPendingAlarmById(userId, reminderId) ?: return
        if (AlarmScheduler.schedule(context, snoozedReminder)) {
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.cancel(reminderId.hashCode())
        } else {
            Log.w(TAG, "Could not schedule snoozed reminder $reminderId.")
        }
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun formatLocalStart(startTimeUtc: String, zoneIdStr: String): String = runCatching {
        val zone = runCatching { ZoneId.of(zoneIdStr) }
            .getOrElse { ZoneId.of("Asia/Kolkata") }
        val instant = Instant.parse(startTimeUtc)
        DateTimeFormatter.ofPattern("EEE, d MMM · HH:mm z").format(instant.atZone(zone))
    }.getOrElse { startTimeUtc }

    private fun formatOffset(minutes: Int): String {
        return if (minutes >= 60) "${minutes / 60}h" else "${minutes}m"
    }

    private fun ensureChannel(context: Context, notificationManager: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "ReminderReceiver"
        private const val SNOOZE_MINUTES = 10L
        const val CHANNEL_ID = "event_reminders_channel"
    }
}
