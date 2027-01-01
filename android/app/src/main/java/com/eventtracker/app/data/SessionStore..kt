package com.eventtracker.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Securely persists the JWT bearer token and active user metadata using
 * EncryptedSharedPreferences backed by the Android Keystore.
 */
class SessionStore(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveSession(token: String, userId: String, username: String, lastSyncedAt: String? = null) {
        prefs.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_USER_ID, userId)
            .putString(KEY_USERNAME, username)
            .putString(KEY_LAST_SYNCED_AT, lastSyncedAt)
            .apply()
    }

    fun updateLastSyncedAt(serverTimeUtc: String) {
        prefs.edit().putString(KEY_LAST_SYNCED_AT, serverTimeUtc).apply()
    }

    fun getToken(): String? = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun getUserId(): String? = prefs.getString(KEY_USER_ID, null)?.takeIf { it.isNotBlank() }

    fun getUsername(): String? = prefs.getString(KEY_USERNAME, null)?.takeIf { it.isNotBlank() }

    fun getLastSyncedAt(): String? = prefs.getString(KEY_LAST_SYNCED_AT, null)?.takeIf { it.isNotBlank() }

    fun getSession(): UserSession? {
        val token = getToken() ?: return null
        val userId = getUserId() ?: return null
        val username = getUsername() ?: return null
        return UserSession(
            token = token,
            userId = userId,
            username = username,
            lastSyncedAt = getLastSyncedAt()
        )
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_FILE = "event_tracker_secure_session"
        private const val KEY_TOKEN = "jwt_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USERNAME = "username"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
    }
}
