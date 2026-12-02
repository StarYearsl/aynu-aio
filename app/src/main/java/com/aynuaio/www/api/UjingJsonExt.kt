package com.aynuaio.www.api

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Gson [JsonObject] 防御性取值扩展。
 *
 * U净服务端同一字段在不同接口/版本下类型不稳定（如布尔返 0/1、数字返字符串或浮点），
 * 所有解析均做宽容转换，且基于纯 JVM Gson 实现以便单元测试直接运行。
 */

fun JsonObject.optStringOrNull(key: String): String? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }
}

fun JsonObject.optIntOrNull(key: String): Int? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    val p = el.asJsonPrimitive
    return when {
        p.isNumber -> runCatching { p.asNumber.toInt() }.getOrNull()
        p.isBoolean -> if (p.asBoolean) 1 else 0
        p.isString -> {
            val s = p.asString.trim()
            s.toIntOrNull() ?: s.toDoubleOrNull()?.toInt()
        }
        else -> null
    }
}

fun JsonObject.optLongOrNull(key: String): Long? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    val p = el.asJsonPrimitive
    return when {
        p.isNumber -> runCatching { p.asNumber.toLong() }.getOrNull()
        p.isString -> {
            val s = p.asString.trim()
            s.toLongOrNull() ?: s.toDoubleOrNull()?.toLong()
        }
        else -> null
    }
}

fun JsonObject.optDoubleOrNull(key: String): Double? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    val p = el.asJsonPrimitive
    return when {
        p.isNumber -> runCatching { p.asNumber.toDouble() }.getOrNull()
        p.isString -> p.asString.trim().toDoubleOrNull()
        else -> null
    }
}

/** 宽容布尔：支持 true/false/0/1/"true"/"0.0"/null */
fun JsonObject.optFlexibleBool(key: String): Boolean? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    val p = el.asJsonPrimitive
    return when {
        p.isBoolean -> p.asBoolean
        p.isNumber -> p.asDouble != 0.0
        p.isString -> when (p.asString.trim().lowercase()) {
            "1", "true" -> true
            "0", "0.0", "", "false", "null" -> false
            else -> p.asString.trim().toDoubleOrNull()?.let { it != 0.0 }
        }
        else -> null
    }
}

/** 严格布尔（用于本地存储字段）：仅接受 JSON true/false */
fun JsonObject.optBooleanOrNull(key: String): Boolean? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    val p: JsonPrimitive = el.asJsonPrimitive
    return if (p.isBoolean) p.asBoolean else null
}

fun JsonObject.optJsonObject(key: String): JsonObject? {
    val el: JsonElement = get(key) ?: return null
    return if (el.isJsonObject) el.asJsonObject else null
}

fun JsonObject.optJsonArray(key: String): JsonArray? {
    val el: JsonElement = get(key) ?: return null
    return if (el.isJsonArray) el.asJsonArray else null
}

inline fun JsonArray.forEachObj(action: (JsonObject) -> Unit) {
    for (el in this) {
        if (el != null && el.isJsonObject) action(el.asJsonObject)
    }
}
