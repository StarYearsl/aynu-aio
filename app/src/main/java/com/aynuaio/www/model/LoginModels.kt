package com.aynuaio.www.model

import com.google.gson.annotations.SerializedName

data class BaseResponse<T>(
    val success: Boolean,
    val data: T?,
    @SerializedName("errorCode") val errorCode: Int = 0,
    @SerializedName("errorMessage") val errorMessage: String? = null,
    val msg: String? = null
) {
    val displayMessage: String?
        get() = errorMessage ?: msg
}

data class LoginData(
    val userId: Long,
    val loginCode: String,
    val userAccount: UserAccount
)

data class UserAccount(
    val accountId: Long,
    val name: String,
    val projectId: Long,
    val accountRealMoney: Double
)

data class WalletData(
    val accountRealMoney: Double,
    val accountGivenMoney: Double,
    val money: String
)

/**
 * 账号信息（`GET /account/info`）。
 *
 * 拿**姓名和学号**最干净的接口——比 `/account/card/getBindCardInfo`
 * 少四十多个用不上的字段。
 *
 * ⚠️ 字段一律可空：学校没填的项（年级 / 班级 / 院系）服务端返回 null，
 * 而 Gson 反序列化绕过 Kotlin 非空约定，声明成非空会在取用时 NPE。
 */
data class AccountInfo(
    /** 姓名。学校没同步时可能是 null —— 这就是「姓名显示未设置」的根因 */
    val name: String? = null,
    /** 学号 */
    val idCardNumber: String? = null,
    val telephone: String? = null,
    val genderName: String? = null,
    /** 校园卡绑定状态：-1 = 未绑定 */
    val cardStatus: Int? = null,
    val cardStatusName: String? = null,
    val gradeName: String? = null,
    val className: String? = null
)

data class BillItem(
    val consumeBillDTO: BillDTO,
    val sourceProjectId: String? = null,
    val sourceAccountId: String? = null
) {
    fun belongsTo(projectId: String, accountId: String): Boolean =
        sourceProjectId == projectId && sourceAccountId == accountId
}

data class BillDTO(
    /** 账单**序号**（7 位，如 `9564403`）。 */
    val orderId: String,
    val consumeDate: String,
    val consumeMoney: String,
    val description: String,
    val orderNo: String? = null,
    val deviceTypeName: String? = null,
    val deviceDescription: String? = null,
    val dealDate: String? = null,
    val createTime: String? = null,
    val thirdTradeMoney: String? = null
) {
    /** 设备名：龙川北苑 3号楼南 320房 */
    val displayDesc: String get() {
        val name = description.substringAfter(":")
        return if (name.isNotEmpty()) formatDeviceName(name) else description
    }

    /** 设备类型标签：洗手台热水器 / 卫生间热水器 */
    val deviceTypeLabel: String get() {
        val name = description.substringAfter(":")
        return when {
            name.startsWith("洗手台") || description.contains("洗手台", ignoreCase = true) -> "洗手台热水器"
            else -> "卫生间热水器"
        }
    }

    /** 设备类型 emoji：洗手台 🪥 / 热水器 🚿 */
    val deviceEmoji: String get() = when {
        description.contains("洗手台", ignoreCase = true) -> "🪥"
        else -> "🚿"
    }

    companion object {
        fun formatDeviceName(name: String): String {
            val formatted = name
                .replace(Regex("^热水[器表变][- ]*"), "")
                .replace(Regex("^洗手台\\d*[- ]*"), "")
                .replace(Regex("-\\d+层-"), "-")
                .replace(Regex("洗手台$"), "房")
                .replace("-", " ")
                .trim()
            return formatted.ifEmpty { name }
        }
    }
}

/**
 * `GET /account/useCode/new` 的返回。
 *
 * ⚠️ 字段一律可空——**没领过使用码时服务端真的返回 `"useCode": null`**（实测），
 * Gson 又会绕过 Kotlin 的非空约定把 null 塞进来，写成 `String = ""` 只是自欺欺人。
 */
data class UseCodeData(
    val useCode: String? = null,
    val useCodeStatus: Int? = null,
    /** 手机号后三位，跟 `useCode` 的末三位相同 */
    val useCodeRandom: String? = null,
    val useCodeStartTime: String? = null,
    /**
     * 今天还能不能「重新领取」使用码：`1` = 能，`0` = 不能。
     * 值为 0 时 [resetAvailabilityWarMark] 会给出原因（实测是「1天只能领取一次使用码」）。
     */
    val resetAvailability: Int? = null,
    val resetAvailabilityWarMark: String? = null
)

/** `GET /project/info/triple`——只取学校名，其余字段用不着 */
data class ProjectInfo(
    val projectId: Int? = null,
    val projectName: String? = null
)

/**
 * `/order/weixinScorePay/unPay/queryBill` 返回的未支付账单。
 *
 * ⚠️ 它是**扁平结构**，不像 `/order/query/account/bill/list` 那样套一层
 * `consumeBillDTO`——两个接口看着像，模型不通用，别想着复用 [BillItem]。
 *
 * `consumeDate` 是代扣接口唯一定位一张账单的字段，所以它是最重要的一个。
 */
data class UnpaidBill(
    val orderId: String? = null,
    val orderNo: String? = null,
    val consumeDate: String? = null,
    val consumeMoney: String? = null,
    val description: String? = null
)

/**
 * `POST /account/useCode/new/generate` 的返回：**换**出来的候选码，不是生效的码。
 *
 * 换出来的码要再调 `set` 才真正生效，3 分钟内不领取就作废。
 */
data class GenerateUseCodeResult(
    val useCode: String? = null,
    /** 本次「换一个」还剩几次。每天 20 次，从 20 开始往下扣 */
    val remainTimes: Int? = null
)
