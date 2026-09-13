package ru.whstock.app.data.repo

import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import ru.whstock.app.BuildConfig
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.WarehouseApi
import ru.whstock.app.domain.model.AppSettings
import java.util.concurrent.TimeUnit
import java.util.UUID

class ApiFactory(private val settingsRepository: SettingsRepository) {

    // ── Per-settings cache — avoids re-creating OkHttpClient + Retrofit on every call.
    // OkHttpClient owns thread pools and connection pools; leaking them exhausts file descriptors.
    @Volatile private var cachedApi: Pair<ApiCacheKey, WarehouseApi>? = null

    private data class ApiCacheKey(
        val baseUrl: String,
        val apiKey: String,
        val serverUser: String,
        val serverPassword: String
    )

    suspend fun apiOrNull(): WarehouseApi? = create(settingsRepository.getSettings())

    fun create(settings: AppSettings): WarehouseApi? {
        val baseUrl = settings.serverUrl.trim().let {
            when {
                it.isBlank() -> return null
                it.endsWith("/") -> it
                else -> "$it/"
            }
        }
        val key = ApiCacheKey(baseUrl, settings.apiKey, settings.serverUser, settings.serverPassword)
        // Return cached instance if settings unchanged
        cachedApi?.let { (cachedKey, api) -> if (cachedKey == key) return api }

        val logger = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val requestBuilder = chain.request().newBuilder()
                if (settings.apiKey.isNotBlank()) {
                    requestBuilder.header("x-api-key", settings.apiKey)
                }
                if (settings.serverUser.isNotBlank() && settings.serverPassword.isNotBlank()) {
                    requestBuilder.header(
                        "Authorization",
                        Credentials.basic(settings.serverUser, settings.serverPassword)
                    )
                }
                if (chain.request().header("X-Correlation-Id").isNullOrBlank()) {
                    requestBuilder.header("X-Correlation-Id", UUID.randomUUID().toString())
                }
                chain.proceed(requestBuilder.build())
            }
            .addInterceptor(logger)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(JsonCodec.gson))
            .build()
            .create(WarehouseApi::class.java)
        cachedApi = key to api
        return api
    }

    /** Call when settings change to force a fresh client on the next request. */
    fun invalidateCache() {
        cachedApi = null
    }
}
