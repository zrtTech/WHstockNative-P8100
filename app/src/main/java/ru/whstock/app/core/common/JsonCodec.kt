package ru.whstock.app.core.common

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

object JsonCodec {
    val gson: Gson = Gson()

    inline fun <reified T> fromJson(json: String?): T? {
        if (json.isNullOrBlank()) return null
        return gson.fromJson(json, object : TypeToken<T>() {}.type)
    }

    fun toJson(value: Any?): String = gson.toJson(value)
}
