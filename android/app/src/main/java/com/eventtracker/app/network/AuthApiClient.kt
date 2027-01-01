package com.eventtracker.app.network

import com.eventtracker.app.BuildConfig
import com.eventtracker.app.data.EventRecord
import com.eventtracker.app.data.ReminderRecord
import com.eventtracker.app.data.SessionStore
import com.eventtracker.app.data.SyncDeltaResult
import com.eventtracker.app.data.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles /auth/login, /auth/register, /auth/me, and two-way delta POST /sync.
 */
class AuthApiClient(
    private val sessionStore: SessionStore,
    private val baseUrl: String = BuildConfig.API_BASE_URL
) {
    private val unauthClient = ApiClientFactory.create(sessionStore = null)
    private val authClient = ApiClientFactory.create(sessionStore = sessionStore)
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun login(username: String, password: String): Result<UserSession> =
        authenticate("/auth/login", username, password)

    suspend fun register(username: String, password: String): Result<UserSession> =
        authenticate("/auth/register", username, password)

    private suspend fun authenticate(path: String, username: String, password: String): Result<UserSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("username", username.trim())
                    .put("password", password)
                    .toString()

                val request = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}$path")
                    .post(body.toRequestBody(jsonType))
                    .build()

                unauthClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val detail = runCatching { JSONObject(raw).optString("detail") }
                            .getOrNull()?.takeIf { it.isNotBlank() }
                        error(detail ?: "Authentication failed (HTTP ${response.code})")
                    }
                    val obj = JSONObject(raw)
                    val user = obj.getJSONObject("user")
                    UserSession(
                        token = obj.getString("access_token"),
                        userId = user.getString("id"),
                        username = user.getString("username"),
                        lastSyncedAt = null
                    )
                }
            }
        }

    suspend fun syncDelta(
        userId: String,
        lastSyncedAt: String?,
        outgoingEvents: List<EventRecord>,
        outgoingReminders: List<ReminderRecord>
    ): Result<SyncDeltaResult> = withContext(Dispatchers.IO) {
        runCatching {
            val eventsJson = JSONArray().apply {
                for (ev in outgoingEvents) {
                    put(
                        JSONObject().apply {
                            put("id", ev.id)
                            put("title", ev.title)
                            put("platform_name", ev.platformName ?: JSONObject.NULL)
                            put("registration_url", ev.registrationUrl ?: JSONObject.NULL)
                            put("start_time_utc", ev.startTimeUtc)
                            put("end_time_utc", ev.endTimeUtc ?: JSONObject.NULL)
                            put("original_tz", ev.originalTz)
                            put("status", ev.status)
                            put("raw_source_text", ev.rawSourceText ?: JSONObject.NULL)
                            put("notes", ev.notes ?: JSONObject.NULL)
                            put("updated_at", ev.updatedAt)
                            put("deleted_at", ev.deletedAt ?: JSONObject.NULL)
                        }
                    )
                }
            }

            val remsJson = JSONArray().apply {
                for (rem in outgoingReminders) {
                    put(
                        JSONObject().apply {
                            put("id", rem.id)
                            put("event_id", rem.eventId)
                            put("offset_minutes", rem.offsetMinutes)
                            put("trigger_at_utc", rem.triggerAtUtc)
                            put("is_fired", rem.isFired)
                            put("updated_at", rem.updatedAt)
                            put("deleted_at", rem.deletedAt ?: JSONObject.NULL)
                        }
                    )
                }
            }

            val payload = JSONObject().apply {
                put("last_synced_at", lastSyncedAt ?: JSONObject.NULL)
                put("events", eventsJson)
                put("reminders", remsJson)
            }.toString()

            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/sync")
                .post(payload.toRequestBody(jsonType))
                .build()

            authClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.code == 401) {
                    error("UNAUTHORIZED")
                }
                if (!response.isSuccessful) {
                    error("Sync failed (HTTP ${response.code})")
                }
                val obj = JSONObject(raw)
                val serverTime = obj.getString("server_time")

                val serverEvents = buildList {
                    val arr = obj.optJSONArray("events") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val e = arr.getJSONObject(i)
                        add(
                            EventRecord(
                                id = e.getString("id"),
                                userId = userId,
                                title = e.getString("title"),
                                platformName = e.optString("platform_name").takeUnless { it == "null" || it.isBlank() },
                                registrationUrl = e.optString("registration_url").takeUnless { it == "null" || it.isBlank() },
                                startTimeUtc = e.getString("start_time_utc"),
                                endTimeUtc = e.optString("end_time_utc").takeUnless { it == "null" || it.isBlank() },
                                originalTz = e.optString("original_tz", "Asia/Kolkata"),
                                status = e.optString("status", "registered"),
                                rawSourceText = e.optString("raw_source_text").takeUnless { it == "null" || it.isBlank() },
                                notes = e.optString("notes").takeUnless { it == "null" || it.isBlank() },
                                updatedAt = e.getString("updated_at"),
                                deletedAt = e.optString("deleted_at").takeUnless { it == "null" || it.isBlank() }
                            )
                        )
                    }
                }

                val serverReminders = buildList {
                    val arr = obj.optJSONArray("reminders") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val r = arr.getJSONObject(i)
                        add(
                            ReminderRecord(
                                id = r.getString("id"),
                                userId = userId,
                                eventId = r.getString("event_id"),
                                offsetMinutes = r.getInt("offset_minutes"),
                                triggerAtUtc = r.getString("trigger_at_utc"),
                                isFired = r.optInt("is_fired", 0),
                                updatedAt = r.getString("updated_at"),
                                deletedAt = r.optString("deleted_at").takeUnless { it == "null" || it.isBlank() }
                            )
                        )
                    }
                }

                SyncDeltaResult(
                    serverTime = serverTime,
                    events = serverEvents,
                    reminders = serverReminders
                )
            }
        }
    }
}
