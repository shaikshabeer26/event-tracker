package com.eventtracker.app.alarms

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Reschedules all unfired exact alarms from local SQLite after device reboot
 * or when the user grants exact alarm permission on Android 12+/14+.
 */
class BootAndPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                AlarmScheduler.rescheduleAllUnfired(context)
            }
        }
    }
}