package ru.whstock.app.data.repo

import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import ru.whstock.app.core.common.JsonCodec
import ru.whstock.app.data.api.WarehouseApi
import ru.whstock.app.domain.model.AppSettings
import java.util.concurrent.TimeUnit

class ApiFactory(private val settingsRepository: SettingsRepository) {
    suspend fun apiOrNull(): WarehouseApi? = create(settingsRepository.getSettings())

    fun create(settings: AppSettings): WarehouseApi? {
        val baseUrl = settings.serverUrl.trim().let {
            when {
                it.isBlank() -> return null
                it.endsWith("/") -> it
                else -> "$it/"
            }
        }
        val logger = HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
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
                chain.proceed(requestBuilder.build())
            }
            .addInterceptor(logger)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(JsonCodec.gson))
            .build()
            .create(WarehouseApi::class.java)
    }
}
