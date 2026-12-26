package com.aynuaio.www.data

data class PowerDay(val label: String, val usage: Double?)
data class PowerReading(
    val room: String, val remaining: Double?, val used: Double?, val price: Double?,
    val week: List<PowerDay>, val partial: Boolean, val detailsUnavailable: Boolean = false
)

internal fun interface PowerSource {
    suspend fun load(): List<PowerReading>
}

// 仅保留最近一次读数。日期使用设备本地自然日，空列表表示查询成功但未关联房间。
internal data class PowerSnapshot(
    val attemptedDay: Long,
    val readings: List<PowerReading>,
    val failed: Boolean
)
