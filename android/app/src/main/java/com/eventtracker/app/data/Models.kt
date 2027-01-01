package com.eventtracker.app.data

data class UserSession(
    val token: String,
    val userId: String,
    val username: String,
    val lastSyncedAt: String? = null
)

data class EventRecord(
    val id: String,
    val userId: String,
    val title: String,
    val platformName: String? = null,
    val registrationUrl: String? = null,
    val startTimeUtc: String,
    val endTimeUtc: String? = null,
    val originalTz: String = "Asia/Kolkata",
    val status: String = "registered",
    val rawSourceText: String? = null,
    val notes: String? = null,
    val updatedAt: String,
    val deletedAt: String? = null,
    val reminders: List<ReminderRecord> = emptyList()
)

data class ReminderRecord(
    val id: String,
    val userId: String,
    val eventId: String,
    val offsetMinutes: Int,
    val triggerAtUtc: String,
    val isFired: Int = 0,
    val updatedAt: String,
    val deletedAt: String? = null
)

data class PendingAlarmItem(
    val reminderId: String,
    val userId: String,
    val eventId: String,
    val eventTitle: String,
    val platformName: String?,
    val registrationUrl: String?,
    val startTimeUtc: String,
    val originalTz: String,
    val offsetMinutes: Int,
    val triggerAtUtc: String
)

data class EventDraft(
    val title: String = "",
    val platformName: String = "",
    val registrationUrl: String = "",
    val startTimeUtc: String = "",
    val originalTz: String = "Asia/Kolkata",
    val rawSourceText: String? = null,
    val notes: String = "",
    val confidence: String = "low",
    val confidenceNotes: List<String> = emptyList()
)

data class SyncDeltaResult(
    val serverTime: String,
    val events: List<EventRecord>,
    val reminders: List<ReminderRecord>
)

val DEFAULT_REMINDER_OFFSETS = listOf(1440, 60, 15)
