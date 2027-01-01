package com.eventtracker.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Local-first SQLite database mirroring the FastAPI backend schema:
 * - WAL journal mode & foreign keys enabled
 * - UUIDv7 string primary keys
 * - user_id scoping on every event & reminder
 * - ISO-8601 UTC updated_at and soft-delete deleted_at for LWW delta sync
 */
class EventDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS events (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                title TEXT NOT NULL,
                platform_name TEXT,
                registration_url TEXT,
                start_time_utc TEXT NOT NULL,
                end_time_utc TEXT,
                original_tz TEXT DEFAULT 'Asia/Kolkata',
                status TEXT DEFAULT 'registered',
                raw_source_text TEXT,
                notes TEXT,
                updated_at TEXT NOT NULL,
                deleted_at TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS reminders (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE,
                offset_minutes INTEGER NOT NULL,
                trigger_at_utc TEXT NOT NULL,
                is_fired INTEGER DEFAULT 0,
                updated_at TEXT NOT NULL,
                deleted_at TEXT
            )
            """.trimIndent()
        )
        createIndexes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            if (!hasColumn(db, "events", "user_id")) {
                db.execSQL("ALTER TABLE events ADD COLUMN user_id TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "reminders", "user_id")) {
                db.execSQL("ALTER TABLE reminders ADD COLUMN user_id TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "reminders", "deleted_at")) {
                db.execSQL("ALTER TABLE reminders ADD COLUMN deleted_at TEXT")
            }
            createIndexes(db)
        }
    }

    private fun createIndexes(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_events_user_start
                ON events(user_id, start_time_utc) WHERE deleted_at IS NULL
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_events_user_updated
                ON events(user_id, updated_at)
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_reminders_user_updated
                ON reminders(user_id, updated_at)
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_reminders_pending
                ON reminders(is_fired, trigger_at_utc)
            """.trimIndent()
        )
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == column) return true
            }
        }
        return false
    }

    fun nowUtcIso(): String = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString()

    fun computeTriggerUtc(startTimeUtc: String, offsetMinutes: Int): String {
        val start = Instant.parse(normalizeUtcIso(startTimeUtc))
        return start.minus(offsetMinutes.toLong(), ChronoUnit.MINUTES)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()
    }

    private fun normalizeUtcIso(raw: String): String =
        Instant.parse(raw.trim()).truncatedTo(ChronoUnit.SECONDS).toString()

    private fun isNewer(incomingIso: String, existingIso: String): Boolean = runCatching {
        Instant.parse(incomingIso).isAfter(Instant.parse(existingIso))
    }.getOrElse { incomingIso > existingIso }

    fun clearAllData() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("reminders", null, null)
            db.delete("events", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun insertEventWithReminders(
        userId: String,
        title: String,
        platformName: String?,
        registrationUrl: String?,
        startTimeUtc: String,
        originalTz: String = "Asia/Kolkata",
        rawSourceText: String? = null,
        notes: String? = null,
        offsets: List<Int> = DEFAULT_REMINDER_OFFSETS
    ): EventRecord {
        val now = nowUtcIso()
        val eventId = UuidV7.generate()
        val normalizedStart = normalizeUtcIso(startTimeUtc)
        val reminders = mutableListOf<ReminderRecord>()

        val db = writableDatabase
        db.beginTransaction()
        try {
            val eventValues = ContentValues().apply {
                put("id", eventId)
                put("user_id", userId)
                put("title", title.trim())
                put("platform_name", platformName?.trim()?.takeIf { it.isNotEmpty() })
                put("registration_url", registrationUrl?.trim()?.takeIf { it.isNotEmpty() })
                put("start_time_utc", normalizedStart)
                put("original_tz", originalTz)
                put("status", "registered")
                put("raw_source_text", rawSourceText)
                put("notes", notes?.trim()?.takeIf { it.isNotEmpty() })
                put("updated_at", now)
                putNull("deleted_at")
            }
            db.insertOrThrow("events", null, eventValues)

            for (offset in offsets) {
                val reminderId = UuidV7.generate()
                val triggerUtc = computeTriggerUtc(normalizedStart, offset)
                val remValues = ContentValues().apply {
                    put("id", reminderId)
                    put("user_id", userId)
                    put("event_id", eventId)
                    put("offset_minutes", offset)
                    put("trigger_at_utc", triggerUtc)
                    put("is_fired", 0)
                    put("updated_at", now)
                    putNull("deleted_at")
                }
                db.insertOrThrow("reminders", null, remValues)
                reminders.add(
                    ReminderRecord(
                        id = reminderId,
                        userId = userId,
                        eventId = eventId,
                        offsetMinutes = offset,
                        triggerAtUtc = triggerUtc,
                        isFired = 0,
                        updatedAt = now,
                        deletedAt = null
                    )
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        return EventRecord(
            id = eventId,
            userId = userId,
            title = title.trim(),
            platformName = platformName?.trim()?.takeIf { it.isNotEmpty() },
            registrationUrl = registrationUrl?.trim()?.takeIf { it.isNotEmpty() },
            startTimeUtc = normalizedStart,
            originalTz = originalTz,
            status = "registered",
            rawSourceText = rawSourceText,
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
            updatedAt = now,
            reminders = reminders.sortedByDescending { it.offsetMinutes }
        )
    }

    fun listUpcomingEvents(userId: String, includePast: Boolean = false): List<EventRecord> {
        val db = readableDatabase
        val args: Array<String>
        val whereClause = if (includePast) {
            args = arrayOf(userId)
            "user_id = ? AND deleted_at IS NULL"
        } else {
            args = arrayOf(userId, Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
            "user_id = ? AND deleted_at IS NULL AND start_time_utc >= ?"
        }

        val events = mutableListOf<EventRecord>()
        db.rawQuery(
            "SELECT * FROM events WHERE $whereClause ORDER BY start_time_utc ASC",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(cursor.getColumnIndexOrThrow("id"))
                events.add(
                    EventRecord(
                        id = id,
                        userId = userId,
                        title = cursor.getString(cursor.getColumnIndexOrThrow("title")),
                        platformName = cursor.getString(cursor.getColumnIndexOrThrow("platform_name")),
                        registrationUrl = cursor.getString(cursor.getColumnIndexOrThrow("registration_url")),
                        startTimeUtc = cursor.getString(cursor.getColumnIndexOrThrow("start_time_utc")),
                        endTimeUtc = cursor.getString(cursor.getColumnIndexOrThrow("end_time_utc")),
                        originalTz = cursor.getString(cursor.getColumnIndexOrThrow("original_tz")) ?: "Asia/Kolkata",
                        status = cursor.getString(cursor.getColumnIndexOrThrow("status")) ?: "registered",
                        rawSourceText = cursor.getString(cursor.getColumnIndexOrThrow("raw_source_text")),
                        notes = cursor.getString(cursor.getColumnIndexOrThrow("notes")),
                        updatedAt = cursor.getString(cursor.getColumnIndexOrThrow("updated_at")),
                        deletedAt = cursor.getString(cursor.getColumnIndexOrThrow("deleted_at")),
                        reminders = getRemindersForEvent(userId, id)
                    )
                )
            }
        }
        return events
    }

    fun getRemindersForEvent(userId: String, eventId: String): List<ReminderRecord> {
        val list = mutableListOf<ReminderRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, user_id, event_id, offset_minutes, trigger_at_utc, is_fired, updated_at, deleted_at
            FROM reminders
            WHERE user_id = ? AND event_id = ? AND deleted_at IS NULL
            ORDER BY offset_minutes DESC
            """.trimIndent(),
            arrayOf(userId, eventId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    ReminderRecord(
                        id = cursor.getString(0),
                        userId = cursor.getString(1),
                        eventId = cursor.getString(2),
                        offsetMinutes = cursor.getInt(3),
                        triggerAtUtc = cursor.getString(4),
                        isFired = cursor.getInt(5),
                        updatedAt = cursor.getString(6),
                        deletedAt = cursor.getString(7)
                    )
                )
            }
        }
        return list
    }

    fun getUnfiredRemindersForScheduling(userId: String): List<PendingAlarmItem> {
        val items = mutableListOf<PendingAlarmItem>()
        readableDatabase.rawQuery(
            """
            SELECT
                r.id, r.user_id, r.event_id, e.title, e.platform_name, e.registration_url,
                e.start_time_utc, e.original_tz, r.offset_minutes, r.trigger_at_utc
            FROM reminders r
            JOIN events e ON e.id = r.event_id
            WHERE r.user_id = ?
              AND e.user_id = ?
              AND r.is_fired = 0
              AND r.deleted_at IS NULL
              AND e.deleted_at IS NULL
              AND e.status = 'registered'
            ORDER BY r.trigger_at_utc ASC
            """.trimIndent(),
            arrayOf(userId, userId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                items.add(
                    PendingAlarmItem(
                        reminderId = cursor.getString(0),
                        userId = cursor.getString(1),
                        eventId = cursor.getString(2),
                        eventTitle = cursor.getString(3),
                        platformName = cursor.getString(4),
                        registrationUrl = cursor.getString(5),
                        startTimeUtc = cursor.getString(6),
                        originalTz = cursor.getString(7) ?: "Asia/Kolkata",
                        offsetMinutes = cursor.getInt(8),
                        triggerAtUtc = cursor.getString(9)
                    )
                )
            }
        }
        return items
    }

    fun getReminderIdsToCancel(userId: String): List<String> {
        val ids = mutableListOf<String>()
        readableDatabase.rawQuery(
            """
            SELECT r.id
            FROM reminders r
            JOIN events e ON e.id = r.event_id
            WHERE r.user_id = ?
              AND (r.deleted_at IS NOT NULL OR e.deleted_at IS NOT NULL OR e.status != 'registered' OR r.is_fired = 1)
            """.trimIndent(),
            arrayOf(userId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                ids.add(cursor.getString(0))
            }
        }
        return ids
    }

    fun getPendingAlarmById(userId: String, reminderId: String): PendingAlarmItem? {
        readableDatabase.rawQuery(
            """
            SELECT
                r.id, r.user_id, r.event_id, e.title, e.platform_name, e.registration_url,
                e.start_time_utc, e.original_tz, r.offset_minutes, r.trigger_at_utc
            FROM reminders r
            JOIN events e ON e.id = r.event_id
            WHERE r.user_id = ? AND r.id = ? AND r.deleted_at IS NULL AND e.deleted_at IS NULL AND e.status = 'registered'
            """.trimIndent(),
            arrayOf(userId, reminderId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return PendingAlarmItem(
                    reminderId = cursor.getString(0),
                    userId = cursor.getString(1),
                    eventId = cursor.getString(2),
                    eventTitle = cursor.getString(3),
                    platformName = cursor.getString(4),
                    registrationUrl = cursor.getString(5),
                    startTimeUtc = cursor.getString(6),
                    originalTz = cursor.getString(7) ?: "Asia/Kolkata",
                    offsetMinutes = cursor.getInt(8),
                    triggerAtUtc = cursor.getString(9)
                )
            }
        }
        return null
    }

    fun updateEventStatus(userId: String, eventId: String, status: String) {
        val values = ContentValues().apply {
            put("status", status)
            put("updated_at", nowUtcIso())
        }
        writableDatabase.update(
            "events",
            values,
            "user_id = ? AND id = ? AND deleted_at IS NULL",
            arrayOf(userId, eventId)
        )
    }

    fun softDeleteEvent(userId: String, eventId: String): List<String> {
        val reminderIds = getRemindersForEvent(userId, eventId).map { it.id }
        val now = nowUtcIso()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val eventValues = ContentValues().apply {
                put("deleted_at", now)
                put("updated_at", now)
            }
            db.update("events", eventValues, "user_id = ? AND id = ? AND deleted_at IS NULL", arrayOf(userId, eventId))

            val remValues = ContentValues().apply {
                put("deleted_at", now)
                put("updated_at", now)
            }
            db.update("reminders", remValues, "user_id = ? AND event_id = ? AND deleted_at IS NULL", arrayOf(userId, eventId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return reminderIds
    }

    fun markReminderFired(userId: String, reminderId: String) {
        val values = ContentValues().apply {
            put("is_fired", 1)
            put("updated_at", nowUtcIso())
        }
        writableDatabase.update("reminders", values, "user_id = ? AND id = ?", arrayOf(userId, reminderId))
    }

    fun snoozeReminder(userId: String, reminderId: String, minutes: Long = 10): String {
        val newTrigger = Instant.now().plus(minutes, ChronoUnit.MINUTES)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()
        val values = ContentValues().apply {
            put("trigger_at_utc", newTrigger)
            put("is_fired", 0)
            put("updated_at", nowUtcIso())
        }
        writableDatabase.update(
            "reminders",
            values,
            "user_id = ? AND id = ? AND deleted_at IS NULL",
            arrayOf(userId, reminderId)
        )
        return newTrigger
    }

    // -----------------------------------------------------------------------
    // Delta Sync helpers (Last-Write-Wins)
    // -----------------------------------------------------------------------

    fun getEventsForSync(userId: String, sinceIso: String?): List<EventRecord> {
        val sinceInstant = sinceIso?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val result = mutableListOf<EventRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM events WHERE user_id = ? ORDER BY updated_at ASC",
            arrayOf(userId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val updatedAt = cursor.getString(cursor.getColumnIndexOrThrow("updated_at"))
                if (sinceInstant != null) {
                    val rowInstant = runCatching { Instant.parse(updatedAt) }.getOrNull()
                    if (rowInstant != null && !rowInstant.isAfter(sinceInstant)) continue
                }
                result.add(
                    EventRecord(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                        userId = userId,
                        title = cursor.getString(cursor.getColumnIndexOrThrow("title")),
                        platformName = cursor.getString(cursor.getColumnIndexOrThrow("platform_name")),
                        registrationUrl = cursor.getString(cursor.getColumnIndexOrThrow("registration_url")),
                        startTimeUtc = cursor.getString(cursor.getColumnIndexOrThrow("start_time_utc")),
                        endTimeUtc = cursor.getString(cursor.getColumnIndexOrThrow("end_time_utc")),
                        originalTz = cursor.getString(cursor.getColumnIndexOrThrow("original_tz")) ?: "Asia/Kolkata",
                        status = cursor.getString(cursor.getColumnIndexOrThrow("status")) ?: "registered",
                        rawSourceText = cursor.getString(cursor.getColumnIndexOrThrow("raw_source_text")),
                        notes = cursor.getString(cursor.getColumnIndexOrThrow("notes")),
                        updatedAt = updatedAt,
                        deletedAt = cursor.getString(cursor.getColumnIndexOrThrow("deleted_at"))
                    )
                )
            }
        }
        return result
    }

    fun getRemindersForSync(userId: String, sinceIso: String?): List<ReminderRecord> {
        val sinceInstant = sinceIso?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val result = mutableListOf<ReminderRecord>()
        readableDatabase.rawQuery(
            "SELECT id, user_id, event_id, offset_minutes, trigger_at_utc, is_fired, updated_at, deleted_at FROM reminders WHERE user_id = ? ORDER BY updated_at ASC",
            arrayOf(userId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val updatedAt = cursor.getString(6)
                if (sinceInstant != null) {
                    val rowInstant = runCatching { Instant.parse(updatedAt) }.getOrNull()
                    if (rowInstant != null && !rowInstant.isAfter(sinceInstant)) continue
                }
                result.add(
                    ReminderRecord(
                        id = cursor.getString(0),
                        userId = cursor.getString(1),
                        eventId = cursor.getString(2),
                        offsetMinutes = cursor.getInt(3),
                        triggerAtUtc = cursor.getString(4),
                        isFired = cursor.getInt(5),
                        updatedAt = updatedAt,
                        deletedAt = cursor.getString(7)
                    )
                )
            }
        }
        return result
    }

    fun applyServerDelta(userId: String, events: List<EventRecord>, reminders: List<ReminderRecord>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (ev in events) {
                val existingUpdated = db.rawQuery(
                    "SELECT updated_at FROM events WHERE id = ?",
                    arrayOf(ev.id)
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

                if (existingUpdated == null || isNewer(ev.updatedAt, existingUpdated)) {
                    val values = ContentValues().apply {
                        put("id", ev.id)
                        put("user_id", userId)
                        put("title", ev.title)
                        if (ev.platformName != null) put("platform_name", ev.platformName) else putNull("platform_name")
                        if (ev.registrationUrl != null) put("registration_url", ev.registrationUrl) else putNull("registration_url")
                        put("start_time_utc", ev.startTimeUtc)
                        if (ev.endTimeUtc != null) put("end_time_utc", ev.endTimeUtc) else putNull("end_time_utc")
                        put("original_tz", ev.originalTz)
                        put("status", ev.status)
                        if (ev.rawSourceText != null) put("raw_source_text", ev.rawSourceText) else putNull("raw_source_text")
                        if (ev.notes != null) put("notes", ev.notes) else putNull("notes")
                        put("updated_at", ev.updatedAt)
                        if (ev.deletedAt != null) put("deleted_at", ev.deletedAt) else putNull("deleted_at")
                    }
                    db.insertWithOnConflict("events", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }

            for (rem in reminders) {
                val existingUpdated = db.rawQuery(
                    "SELECT updated_at FROM reminders WHERE id = ?",
                    arrayOf(rem.id)
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

                if (existingUpdated == null || isNewer(rem.updatedAt, existingUpdated)) {
                    val values = ContentValues().apply {
                        put("id", rem.id)
                        put("user_id", userId)
                        put("event_id", rem.eventId)
                        put("offset_minutes", rem.offsetMinutes)
                        put("trigger_at_utc", rem.triggerAtUtc)
                        put("is_fired", rem.isFired)
                        put("updated_at", rem.updatedAt)
                        if (rem.deletedAt != null) put("deleted_at", rem.deletedAt) else putNull("deleted_at")
                    }
                    db.insertWithOnConflict("reminders", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        const val DATABASE_NAME = "event_tracker.db"
        const val DATABASE_VERSION = 2
    }
}
