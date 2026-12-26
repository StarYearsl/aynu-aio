package com.aynuaio.www.data

data class UserReleaseNote(
    val version: String,
    val date: String,
    val items: List<String>,
    val markdown: String = items.joinToString("\n") { "- $it" }
) {
    // 兼容旧缓存；版本号/金额中的小数点保持不变。
    val text: String get() = items.joinToString("\n") { "• ${it.trim().trimEnd('。')}" }
}

/** 解析应用内精简更新日志（APP_CHANGELOG.md，仅支持 Android）。 */
object UserReleaseNotes {
    const val REMOTE_URL = "https://gitlab.com/staryears07/aynu-aio/-/raw/main/app/src/main/assets/APP_CHANGELOG.md"
    fun local(document: String, bundled: List<UserReleaseNote>): List<UserReleaseNote> =
        parse(document).ifEmpty { bundled }

    private val versionPattern = Regex("^v[0-9]+(?:\\.[0-9]+){1,2}$")
    private val datePattern = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val descending = Comparator<UserReleaseNote> { a, b ->
        val left = a.version.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.version.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        (0 until maxOf(left.size, right.size)).firstNotNullOfOrNull { i ->
            (right.getOrElse(i) { 0 }.compareTo(left.getOrElse(i) { 0 })).takeIf { it != 0 }
        } ?: 0
    }

    fun parse(source: String): List<UserReleaseNote> {
        if (source.toByteArray(Charsets.UTF_8).size > 131_072 || !source.contains("<!-- linyu-release-notes:1 -->")) return emptyList()
        val result = mutableListOf<UserReleaseNote>()
        var version: String? = null
        var date = ""
        val lines = mutableListOf<String>()
        fun flush() {
            val body = lines.joinToString("\n").trimEnd()
            val v = version
            if (v != null && body.isNotBlank() && result.none { it.version == v }) {
                val items = lines.mapNotNull { line ->
                    line.trim().takeIf { it.startsWith("- ") }?.drop(2)?.trim()?.ifBlank { null }
                }
                result += UserReleaseNote(v, date, items, body)
            }
            version = null
            lines.clear()
        }
        var fence: String? = null
        source.lineSequence().forEach { raw ->
            val line = raw.trim()
            val activeFence = fence
            if (activeFence != null) {
                if (line.startsWith(activeFence) && line.all { it == activeFence.first() }) fence = null
            } else if (line.startsWith("```") || line.startsWith("~~~")) {
                fence = line.takeWhile { it == line.first() }
            } else if (line.startsWith("## v") && '|' in line) {
                flush()
                val fields = line.drop(3).split('|').map(String::trim)
                if (fields.size == 2 && versionPattern.matches(fields[0]) && datePattern.matches(fields[1])) {
                    version = fields[0]
                    date = fields[1]
                }
                return@forEach
            }
            if (version != null) {
                lines += if (activeFence == null && raw.startsWith("- [Android] ")) {
                    "- " + raw.removePrefix("- [Android] ")
                } else raw
            }
        }
        flush()
        return result.sortedWith(descending)
    }

    fun merge(preferred: List<UserReleaseNote>, fallback: List<UserReleaseNote>): List<UserReleaseNote> =
        (preferred + fallback).distinctBy { it.version }.sortedWith(descending)
}
