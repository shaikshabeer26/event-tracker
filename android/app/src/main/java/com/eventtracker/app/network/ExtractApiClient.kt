package com.eventtracker.app.network

import com.eventtracker.app.BuildConfig
import com.eventtracker.app.data.EventDraft
import com.eventtracker.app.data.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Authenticated OkHttp client for calling POST /extract on the shared FastAPI backend.
 * Falls back cleanly with an error message so users can always enter details offline.
 */
class ExtractApiClient(
    sessionStore: SessionStore,
    private val baseUrl: String = BuildConfig.API_BASE_URL
) {
    private val client = ApiClientFactory.create(sessionStore = sessionStore)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun extract(input: String, defaultTz: String = "Asia/Kolkata"): Result<EventDraft> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("input", input)
                    .put("default_tz", defaultTz)
                    .toString()

                val request = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/extract")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("Backend returned HTTP ${response.code}")
                    }
                    val body = response.body?.string() ?: error("Empty response from backend")
                    val obj = JSONObject(body)
                    val notesArr: JSONArray? = obj.optJSONArray("confidence_notes")
                    val notesList = buildList {
                        if (notesArr != null) {
                            for (i in 0 until notesArr.length()) {
                                add(notesArr.optString(i))
                            }
                        }
                    }

                    EventDraft(
                        title = obj.optString("title").takeUnless { it == "null" } ?: "",
                        platformName = obj.optString("platform_name").takeUnless { it == "null" } ?: "",
                        registrationUrl = obj.optString("registration_url").takeUnless { it == "null" } ?: "",
                        startTimeUtc = obj.optString("start_time_utc").takeUnless { it == "null" } ?: "",
                        originalTz = obj.optString("original_tz", defaultTz),
                        rawSourceText = obj.optString("raw_source_text").takeUnless { it == "null" },
                        notes = obj.optString("notes").takeUnless { it == "null" } ?: "",
                        confidence = obj.optString("confidence", "low"),
                        confidenceNotes = notesList
                    )
                }
            }
        }
}
