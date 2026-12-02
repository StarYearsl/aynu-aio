package com.aynuaio.www.model

import com.google.gson.JsonObject

/** 当前选中的程序、投放液、附加参数与干衣时长状态。 */
data class UjingOrderSelection(
    val modelId: Int,
    val selectedLiquids: Map<String, UjingLiquidOption>,
    val selectedParams: Map<String, UjingAdditionOption>,
    val selectedDryMinutes: Int?
)

/**
 * U净下单选择、校验、预估计价与下单体拼装（纯函数，可直接单测）。
 *
 * 严格遵循 `ujing-laundry-order-payment.md` §3.3 / §4.3 / §4.4 / §5.1：
 * - 脱水程序不带投放液
 * - 切换程序必须重算默认投放液与附加参数
 * - status=3(缺液) / 4(异常) 禁止选择
 * - 强制投放液（isForceDetergent / isForceDisinfectant）锁定默认档不可取消；其余投放液默认不添加
 * - 干衣机 dryTime = 分钟 / 10；洗衣机不传 dryTime
 */
object UjingOrderPlanner {

    fun visibleModels(info: UjingProgramInfo): List<UjingWashModel> {
        val visible = info.models.filterNot { it.hide }
        return if (visible.isNotEmpty()) visible else info.models
    }

    fun initialSelection(info: UjingProgramInfo): UjingOrderSelection? {
        val list = visibleModels(info)
        val model = list.firstOrNull { it.isDefault } ?: list.firstOrNull() ?: return null
        return selectionForModel(info, model)
    }

    fun isSelfCleanParam(param: UjingAdditionParam): Boolean =
        param.key.equals("selfCleanId", ignoreCase = true) || param.title.contains("自洁")

    fun findNoneLiquidOption(feature: UjingLiquidFeature): UjingLiquidOption? =
        feature.options.firstOrNull { opt ->
            opt.id == 0 || (opt.effectivePriceCents == 0 && (opt.name.contains("不") || opt.name.contains("无")))
        }

    fun findNoneAdditionOption(param: UjingAdditionParam): UjingAdditionOption? =
        param.options.firstOrNull { opt ->
            opt.id == 0 || (opt.effectivePriceCents == 0 && (opt.name.contains("不") || opt.name.contains("无") || opt.name.contains("否")))
        }

    fun selectionForModel(info: UjingProgramInfo, model: UjingWashModel): UjingOrderSelection {
        val liquids = mutableMapOf<String, UjingLiquidOption>()
        if (!model.isSpinOnly) {
            for (feature in availableLiquidFeatures(model)) {
                val chosen = if (isFeatureForced(info, feature.key)) {
                    feature.options.firstOrNull { it.isDefaultChoose } ?: feature.options.firstOrNull()
                } else {
                    // 默认不加洗衣液 / 不加除菌液：若服务端自带 id=0 不添加档则选中它，否则省略该键
                    findNoneLiquidOption(feature)
                }
                if (chosen != null) {
                    liquids[feature.key] = chosen
                }
            }
        }
        val params = mutableMapOf<String, UjingAdditionOption>()
        for (param in model.additionParams) {
            val chosen = if (isSelfCleanParam(param)) {
                // 默认不筒自洁：若服务端自带 id=0 / 不自洁档则选中它，否则省略 selfCleanId
                findNoneAdditionOption(param)
            } else {
                param.options.firstOrNull { it.isDefaultChoose } ?: param.options.firstOrNull()
            }
            if (chosen != null) params[param.key] = chosen
        }
        val dryMinutes = if (info.isDryer) {
            model.dryTimeOptions.firstOrNull()?.minutes ?: model.timeMinutes.takeIf { it > 0 } ?: 30
        } else null
        return UjingOrderSelection(
            modelId = model.workModelId,
            selectedLiquids = liquids,
            selectedParams = params,
            selectedDryMinutes = dryMinutes
        )
    }

    fun availableLiquidFeatures(model: UjingWashModel): List<UjingLiquidFeature> =
        if (model.isSpinOnly) emptyList() else model.liquidFeatures.filterNot { it.isUnavailable }

    fun isFeatureForced(info: UjingProgramInfo, key: String): Boolean = when (key) {
        UjingLiquidFeature.KEY_DETERGENT -> info.isForceDetergent
        UjingLiquidFeature.KEY_DISINFECTANT -> info.isForceDisinfectant
        else -> false
    }

    fun toggleLiquidOption(
        info: UjingProgramInfo,
        model: UjingWashModel,
        current: UjingOrderSelection,
        feature: UjingLiquidFeature,
        option: UjingLiquidOption?
    ): UjingOrderSelection {
        if (feature.isUnavailable || model.isSpinOnly) return current
        if (isFeatureForced(info, feature.key)) {
            val forced = feature.options.firstOrNull { it.isDefaultChoose } ?: feature.options.firstOrNull()
            return if (forced != null) {
                current.copy(selectedLiquids = current.selectedLiquids + (feature.key to forced))
            } else current
        }
        val updated = current.selectedLiquids.toMutableMap()
        if (option == null || updated[feature.key]?.id == option.id) {
            val noneOpt = findNoneLiquidOption(feature)
            if (noneOpt != null && option?.id != noneOpt.id) {
                updated[feature.key] = noneOpt
            } else if (noneOpt == null) {
                updated.remove(feature.key)
            }
        } else {
            updated[feature.key] = option
        }
        return current.copy(selectedLiquids = updated)
    }

    fun selectAdditionParam(
        current: UjingOrderSelection,
        param: UjingAdditionParam,
        option: UjingAdditionOption?
    ): UjingOrderSelection {
        val updated = current.selectedParams.toMutableMap()
        if (option == null || (isSelfCleanParam(param) && updated[param.key]?.id == option.id)) {
            val noneOpt = findNoneAdditionOption(param)
            if (noneOpt != null && option?.id != noneOpt.id) {
                updated[param.key] = noneOpt
            } else if (noneOpt == null) {
                updated.remove(param.key)
            }
        } else {
            updated[param.key] = option
        }
        return current.copy(selectedParams = updated)
    }

    /** 提交前校验：返回 null 表示通过，否则返回可直接提示给用户的中文原因。 */
    fun validate(info: UjingProgramInfo, model: UjingWashModel, selection: UjingOrderSelection): String? {
        if (info.notification?.blocksOrder == true) {
            return info.notification.message ?: "当前设备暂不支持下单"
        }
        if (model.isSpinOnly) return null

        val available = availableLiquidFeatures(model)
        if (available.isEmpty()) return null

        val detergentAvail = available.any { it.key == UjingLiquidFeature.KEY_DETERGENT }
        val disinfectantAvail = available.any { it.key == UjingLiquidFeature.KEY_DISINFECTANT }

        if (info.isForceDetergent && detergentAvail && selection.selectedLiquids[UjingLiquidFeature.KEY_DETERGENT] == null) {
            return "请选择洗衣液"
        }
        if (info.isForceDisinfectant && disinfectantAvail && selection.selectedLiquids[UjingLiquidFeature.KEY_DISINFECTANT] == null) {
            return "请选择除菌液"
        }
        return null
    }

    /** 预估总价（分）：仅用于下单前展示，实际以服务端订单详情为准。 */
    fun estimateTotalCents(model: UjingWashModel, selection: UjingOrderSelection): Int {
        val dryOverride = selection.selectedDryMinutes?.let { mins ->
            model.dryTimeOptions.firstOrNull { it.minutes == mins }?.priceCents
        }
        val base = dryOverride ?: model.effectivePriceCents
        val liquids = if (model.isSpinOnly) 0 else selection.selectedLiquids.values.sumOf { it.effectivePriceCents }
        val extras = selection.selectedParams.values.sumOf { it.effectivePriceCents }
        return (base + liquids + extras).coerceAtLeast(0)
    }

    /** 拼装 `POST /api/v1/orders/create` 请求体。 */
    fun buildCreateOrderBody(
        info: UjingProgramInfo,
        model: UjingWashModel,
        selection: UjingOrderSelection
    ): JsonObject = JsonObject().apply {
        addProperty("type", info.type)
        addProperty("deviceTypeId", info.deviceTypeId)
        addProperty("deviceId", info.deviceId)
        addProperty("deviceWashModelId", model.workModelId)
        addProperty("storeId", info.storeId)

        if (!model.isSpinOnly) {
            for ((key, opt) in selection.selectedLiquids) {
                addProperty(key, opt.id)
            }
        }
        for ((key, opt) in selection.selectedParams) {
            addProperty(key, opt.id)
        }
        if (info.isDryer) {
            val minutes = selection.selectedDryMinutes ?: model.timeMinutes.takeIf { it > 0 } ?: 30
            addProperty("dryTime", (minutes / 10).coerceAtLeast(1))
        }
    }
}
