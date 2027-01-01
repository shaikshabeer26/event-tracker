package com.eventtracker.app.network

import com.eventtracker.app.data.SessionStore
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Attaches `Authorization: Bearer <jwt>` from EncryptedSharedPreferences to every
 * protected API request.
 */
class AuthInterceptor(private val sessionStore: SessionStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain) = chain.proceed(
        chain.request().newBuilder().apply {
            sessionStore.getToken()?.let { token ->
                header("Authorization", "Bearer $token")
            }
        }.build()
    )
}

object ApiClientFactory {
    fun create(sessionStore: SessionStore? = null): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
        if (sessionStore != null) {
            builder.addInterceptor(AuthInterceptor(sessionStore))
        }
        return builder.build()
    }
}
