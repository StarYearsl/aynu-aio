package com.aynuaio.www.data

import com.aynuaio.www.utils.MoneyFormat
import com.aynuaio.www.utils.PrefsHelper

/**
 * 账户余额（仅使用趣智校园钱包实时余额：`GET /account/wallet`）。
 */
object BalanceEstimator {

    /** 趣智校园钱包实时余额；暂未获取到返回 null。 */
    fun realBalance(): Double? = PrefsHelper.walletBalance.toDoubleOrNull()

    /** 是否有趣智校园钱包余额 */
    fun hasRealBalance(): Boolean = realBalance() != null

    /** 是否有趣智校园钱包余额（来自 `/account/wallet`） */
    fun hasWalletBalance(): Boolean = PrefsHelper.walletBalance.toDoubleOrNull() != null

    fun title(): String = "趣智校园余额"

    /** 账单里的日期字符串 → 毫秒时间戳；解析不了返回 0 */
    fun billTimeMs(consumeDate: String): Long = try {
        java.time.LocalDateTime.parse(consumeDate.replace(" ", "T"))
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }

    /** 拿不到余额时显示「—」而不是 0，免得被当成余额为 0。 */
    fun format(balance: Double?): String = balance?.let { "¥ ${formatMoney(it)}" } ?: "¥ —"

    /** 余额数字：默认保留 3 位小数；末位为 0 时收敛为 2 位。 */
    fun formatMoney(value: Double): String = MoneyFormat.format(value)
}
