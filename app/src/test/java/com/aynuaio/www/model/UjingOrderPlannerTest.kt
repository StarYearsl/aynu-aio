package com.aynuaio.www.model

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UjingOrderPlannerTest {

    private fun sampleWasherProgramJson(): String = """
        {
          "deviceId": "dev-1",
          "deviceNo": "12",
          "deviceTypeId": 2,
          "deviceTypeName": "滚筒洗衣机",
          "type": 1,
          "moduleType": 7,
          "storeId": "store-1",
          "storeName": "东区2号楼",
          "serviceSubjectId": "sub-1",
          "isForceDetergent": 1,
          "isForceDisinfectant": 0,
          "isOpenDoubleExposure": 0,
          "isWashTemperatureEnable": 1,
          "deviceWashModel": [
            {
              "workModelId": 12,
              "workModelName": "标准洗",
              "time": 35,
              "basePrice": 350,
              "promotionPrice": 0,
              "isPromotion": 1,
              "isDefault": 1,
              "hide": 0,
              "additionDevices": {
                "washingPartnerFeature": [
                  {
                    "key": "wp_detergentGearId",
                    "name": "洗衣液",
                    "status": 1,
                    "options": [
                      {"id": 1, "name": "标准量", "price": 100, "isDefaultChoose": 1, "isPromotion": 0},
                      {"id": 3, "name": "大量", "price": 200, "promotionPrice": 150, "isDefaultChoose": 0, "isPromotion": 1}
                    ]
                  },
                  {
                    "key": "wp_disinfectantGearId",
                    "name": "除菌液",
                    "status": 3,
                    "options": [
                      {"id": 4, "name": "标准量", "price": 100, "isDefaultChoose": 1}
                    ]
                  }
                ]
              },
              "additionParams": [
                {
                  "key": "washTemperatureId",
                  "title": "水温",
                  "options": [
                    {"id": 1, "name": "常温", "price": 0},
                    {"id": 3, "name": "40℃", "price": 100, "promotionPrice": 50}
                  ]
                }
              ]
            },
            {
              "workModelId": 15,
              "workModelName": "单脱水",
              "time": 8,
              "basePrice": 100,
              "promotionPrice": 0,
              "isPromotion": 0,
              "isDefault": 0,
              "hide": 0,
              "additionDevices": {
                "washingPartnerFeature": [
                  {
                    "key": "wp_detergentGearId",
                    "name": "洗衣液",
                    "status": 1,
                    "options": [{"id": 1, "name": "标准量", "price": 100, "isDefaultChoose": 1}]
                  }
                ]
              }
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses program info, ignores zero promotion price, and skips out-of-stock liquid`() {
        val info = UjingProgramInfo.from(JsonParser.parseString(sampleWasherProgramJson()).asJsonObject)
        assertEquals(7, info.moduleType)
        assertTrue(UjingModuleType.isNetworkControllable(info.moduleType))
        assertFalse(UjingModuleType.isPureBle(info.moduleType))
        assertTrue(info.isForceDetergent)
        assertFalse(info.isForceDisinfectant)

        val initial = UjingOrderPlanner.initialSelection(info)
        assertNotNull(initial)
        assertEquals(12, initial!!.modelId)

        val model = info.models.first()
        // promotionPrice == 0 must fall back to basePrice even when isPromotion == 1
        assertEquals(350, model.effectivePriceCents)
        // detergent auto-selected, disinfectant status=3 (缺液) excluded
        assertEquals(1, initial.selectedLiquids[UjingLiquidFeature.KEY_DETERGENT]?.id)
        assertNull(initial.selectedLiquids[UjingLiquidFeature.KEY_DISINFECTANT])
        assertEquals(1, initial.selectedParams["washTemperatureId"]?.id)
        assertNull(initial.selectedDryMinutes)

        // Estimated total = 350 + 100 + 0 = 450 cents
        assertEquals(450, UjingOrderPlanner.estimateTotalCents(model, initial))
        assertNull(UjingOrderPlanner.validate(info, model, initial))

        // Build create body: no dryTime for washer
        val body = UjingOrderPlanner.buildCreateOrderBody(info, model, initial)
        assertEquals(1, body.get("type").asInt)
        assertEquals(2, body.get("deviceTypeId").asInt)
        assertEquals("dev-1", body.get("deviceId").asString)
        assertEquals(12, body.get("deviceWashModelId").asInt)
        assertEquals("store-1", body.get("storeId").asString)
        assertEquals(1, body.get("wp_detergentGearId").asInt)
        assertFalse(body.has("wp_disinfectantGearId"))
        assertEquals(1, body.get("washTemperatureId").asInt)
        assertFalse(body.has("dryTime"))
    }

    @Test
    fun `spin-only model omits liquids even when feature list is present`() {
        val info = UjingProgramInfo.from(JsonParser.parseString(sampleWasherProgramJson()).asJsonObject)
        val spinModel = info.models[1]
        assertTrue(spinModel.isSpinOnly)

        val selection = UjingOrderPlanner.selectionForModel(info, spinModel)
        assertTrue(selection.selectedLiquids.isEmpty())
        assertEquals(100, UjingOrderPlanner.estimateTotalCents(spinModel, selection))

        val body = UjingOrderPlanner.buildCreateOrderBody(info, spinModel, selection)
        assertFalse(body.has("wp_detergentGearId"))
    }

    @Test
    fun `dryer converts minutes to 10-minute dryTime units`() {
        val dryerJson = """
            {
              "deviceId": "dry-1",
              "deviceTypeId": 3,
              "type": 1,
              "storeId": "store-1",
              "deviceWashModel": [
                {
                  "workModelId": 46,
                  "workModelName": "标准烘干",
                  "time": 30,
                  "basePrice": 400,
                  "isDefault": 1,
                  "additionDryTime": {
                    "options": [30, 60]
                  }
                }
              ]
            }
        """.trimIndent()
        val info = UjingProgramInfo.from(JsonParser.parseString(dryerJson).asJsonObject)
        assertTrue(info.isDryer)
        val sel = UjingOrderPlanner.initialSelection(info)!!
        assertEquals(30, sel.selectedDryMinutes)

        val updated = sel.copy(selectedDryMinutes = 60)
        val body = UjingOrderPlanner.buildCreateOrderBody(info, info.models.first(), updated)
        assertEquals(6, body.get("dryTime").asInt)
    }

    @Test
    fun `order detail combines payPrice in yuan and wp_order totalPrice in cents accurately`() {
        val detailJson = """
            {
              "orderId": 998877,
              "orderNo": "202612020001",
              "deviceId": "dev-1",
              "deviceNo": "12",
              "storeName": "东区2号楼",
              "moduleType": 7,
              "status": 10,
              "payFlag": 0,
              "payPrice": 2.78,
              "wp_order": {
                "totalPrice": 150,
                "orderNo": "WP001",
                "programs": [{"type": 1, "isSelected": true, "status": 2}]
              }
            }
        """.trimIndent()
        val detail = UjingOrderDetail.from(JsonParser.parseString(detailJson).asJsonObject)
        assertEquals(278, detail.washPriceCents)
        assertEquals(150, detail.liquidPriceCents)
        assertEquals(428, detail.totalPriceCents)
        assertEquals("4.28", formatCents(detail.totalPriceCents))
    }

    @Test
    fun `payment arguments parses alipay orderInfo and skipPay flag`() {
        val alipayJson = """
            {
              "payInfo": {"orderInfo": "app_id=2021&sign=abc"},
              "orderNo": "NO123",
              "skipPay": false,
              "jumpToQuery": false,
              "channel": "alipay"
            }
        """.trimIndent()
        val parsed = UjingPaymentArguments.from(JsonParser.parseString(alipayJson).asJsonObject, "alipay")
        assertFalse(parsed.skipPay)
        assertEquals("NO123", parsed.orderNo)
        assertEquals("app_id=2021&sign=abc", parsed.alipayOrderInfo)

        val skipJson = """{"skipPay": 1, "orderNo": "NO999"}"""
        val skipped = UjingPaymentArguments.from(JsonParser.parseString(skipJson).asJsonObject, "ticketPay")
        assertTrue(skipped.skipPay)
        assertEquals("ticketPay", skipped.channel)
    }

    @Test
    fun `payment arguments query omits empty coupon and optional default flags`() {
        val primary = com.aynuaio.www.api.UjingApi.buildPaymentArgumentsQuery(
            orderId = 1712508812L,
            channel = "alipay",
            couponId = "",
            isUseRedPacket = false,
            redPacketId = "",
            branchType = 0,
            jumpToAliMini = false,
            chooseSign = null
        )
        assertEquals(
            mapOf("channel" to "alipay", "orderId" to "1712508812", "payVersion" to "1"),
            primary
        )
        assertFalse(primary.containsKey("couponId"))
        assertFalse(primary.containsKey("redPacketId"))
        assertFalse(primary.containsKey("isUseRedPacket"))
        assertFalse(primary.containsKey("alipayF2FNoAds"))
        assertFalse(primary.containsKey("branchType"))
        assertFalse(primary.containsKey("jumpToAliMini"))

        val f2fWithCoupon = com.aynuaio.www.api.UjingApi.buildPaymentArgumentsQuery(
            orderId = 1712508812L,
            channel = "alipayF2F",
            couponId = "CPN123",
            isUseRedPacket = true,
            redPacketId = "RP9",
            branchType = 2,
            jumpToAliMini = true,
            chooseSign = 1
        )
        assertEquals("CPN123", f2fWithCoupon["couponId"])
        assertEquals("true", f2fWithCoupon["isUseRedPacket"])
        assertEquals("RP9", f2fWithCoupon["redPacketId"])
        assertEquals("true", f2fWithCoupon["alipayF2FNoAds"])
        assertEquals("2", f2fWithCoupon["branchType"])
        assertEquals("true", f2fWithCoupon["jumpToAliMini"])
        assertEquals("1", f2fWithCoupon["chooseSign"])

        val minimal = com.aynuaio.www.api.UjingApi.buildMinimalPaymentArgumentsQuery(
            orderId = 1712508812L,
            channel = "alipayF2F",
            couponId = "CPN123",
            isUseRedPacket = true,
            redPacketId = ""
        )
        assertEquals(
            mapOf(
                "channel" to "alipayF2F",
                "orderId" to "1712508812",
                "payVersion" to "1",
                "couponId" to "CPN123",
                "isUseRedPacket" to "1"
            ),
            minimal
        )
    }

    @Test
    fun `payment arguments extracts alipayF2F url and builds 20000067 scheme`() {
        val f2fJson = """
            {
              "payInfo": {
                "url": "https://cashier.ujing.online/h5/pay?orderId=123&a=1",
                "trade_no": "2026120222001499999"
              },
              "orderNo": "NO888",
              "skipPay": false,
              "jumpToQuery": false,
              "channel": "alipayF2F"
            }
        """.trimIndent()
        val parsed = UjingPaymentArguments.from(JsonParser.parseString(f2fJson).asJsonObject, "alipayF2F")
        assertEquals("https://cashier.ujing.online/h5/pay?orderId=123&a=1", parsed.payUrl)
        assertEquals("2026120222001499999", parsed.tradeNo)
        assertNull(parsed.alipayOrderInfo)

        val scheme = com.aynuaio.www.utils.UjingAlipayBridge.buildAlipayF2FSchemeUrl(parsed.payUrl!!)!!
        assertTrue(scheme.startsWith("alipays://platformapi/startapp?appId=20000067&url="))
        assertTrue(scheme.contains("https%3A%2F%2Fcashier.ujing.online"))

        val trustedDirect = "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay"
        assertEquals(trustedDirect, com.aynuaio.www.utils.UjingAlipayBridge.buildAlipayF2FSchemeUrl(trustedDirect))

        assertNull(
            com.aynuaio.www.utils.UjingAlipayBridge.buildAlipayF2FSchemeUrl(
                "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fevil.example%2Fpay"
            )
        )
        assertNull(com.aynuaio.www.utils.UjingAlipayBridge.buildAlipayF2FSchemeUrl("http://cashier.ujing.online/pay"))
    }

    @Test
    fun `default selection omits non-forced detergent, disinfectant, and selfClean and allows toggling`() {
        val json = """
            {
              "deviceId": "dev-2",
              "deviceTypeId": 2,
              "type": 1,
              "storeId": "store-2",
              "isForceDetergent": 0,
              "isForceDisinfectant": 0,
              "isOpenDoubleExposure": 1,
              "deviceWashModel": [
                {
                  "workModelId": 20,
                  "workModelName": "标准洗",
                  "time": 35,
                  "basePrice": 300,
                  "isDefault": 1,
                  "additionDevices": {
                    "washingPartnerFeature": [
                      {
                        "key": "wp_detergentGearId",
                        "name": "洗衣液",
                        "status": 1,
                        "options": [
                          {"id": 1, "name": "标准量", "price": 100, "isDefaultChoose": 1}
                        ]
                      },
                      {
                        "key": "wp_disinfectantGearId",
                        "name": "除菌液",
                        "status": 1,
                        "options": [
                          {"id": 4, "name": "标准量", "price": 100, "isDefaultChoose": 1}
                        ]
                      }
                    ]
                  },
                  "additionParams": [
                    {
                      "key": "washTemperatureId",
                      "title": "水温",
                      "options": [{"id": 1, "name": "常温", "price": 0}]
                    },
                    {
                      "key": "selfCleanId",
                      "title": "筒自洁",
                      "options": [{"id": 10, "name": "深度筒自洁", "price": 100, "isDefaultChoose": 1}]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val info = UjingProgramInfo.from(JsonParser.parseString(json).asJsonObject)
        val model = info.models.first()
        val initial = UjingOrderPlanner.initialSelection(info)!!

        // 默认不加洗衣液、不加除菌液、不筒自洁，但水温保留默认常温
        assertTrue(initial.selectedLiquids.isEmpty())
        assertEquals(1, initial.selectedParams["washTemperatureId"]?.id)
        assertNull(initial.selectedParams["selfCleanId"])
        assertEquals(300, UjingOrderPlanner.estimateTotalCents(model, initial))
        assertNull(UjingOrderPlanner.validate(info, model, initial))

        val body = UjingOrderPlanner.buildCreateOrderBody(info, model, initial)
        assertFalse(body.has("wp_detergentGearId"))
        assertFalse(body.has("wp_disinfectantGearId"))
        assertFalse(body.has("selfCleanId"))
        assertEquals(1, body.get("washTemperatureId").asInt)

        // 手动勾选洗衣液与筒自洁后再切回「不添加」/「不筒自洁」
        val detergentFeature = model.liquidFeatures.first()
        val withDetergent = UjingOrderPlanner.toggleLiquidOption(info, model, initial, detergentFeature, detergentFeature.options.first())
        assertEquals(1, withDetergent.selectedLiquids[UjingLiquidFeature.KEY_DETERGENT]?.id)
        val clearedDetergent = UjingOrderPlanner.toggleLiquidOption(info, model, withDetergent, detergentFeature, null)
        assertNull(clearedDetergent.selectedLiquids[UjingLiquidFeature.KEY_DETERGENT])

        val selfCleanParam = model.additionParams.last()
        val withSelfClean = UjingOrderPlanner.selectAdditionParam(initial, selfCleanParam, selfCleanParam.options.first())
        assertEquals(10, withSelfClean.selectedParams["selfCleanId"]?.id)
        val clearedSelfClean = UjingOrderPlanner.selectAdditionParam(withSelfClean, selfCleanParam, null)
        assertNull(clearedSelfClean.selectedParams["selfCleanId"])
    }

    @Test
    fun `order action policy enforces post-pay cancel windows, 15s starting delay, 5s polling stop, and countdown`() {
        // 列表取消窗口：10/17/20 可取消，其余不可
        assertTrue(UjingOrderActionPolicy.canCancelInList(10))
        assertTrue(UjingOrderActionPolicy.canCancelInList(17))
        assertTrue(UjingOrderActionPolicy.canCancelInList(20))
        assertFalse(UjingOrderActionPolicy.canCancelInList(21))
        assertFalse(UjingOrderActionPolicy.canCancelInList(22))
        assertFalse(UjingOrderActionPolicy.canCancelInList(30))
        assertFalse(UjingOrderActionPolicy.canCancelInList(40))
        assertFalse(UjingOrderActionPolicy.canCancelInList(50))

        // 详情取消/重启窗口：20/22 可取消；21 满 15s 才可取消与重启；30/35/40/50 不可
        assertTrue(UjingOrderActionPolicy.canCancelInDetail(20, 0L))
        assertTrue(UjingOrderActionPolicy.canCancelInDetail(22, 0L))
        assertFalse(UjingOrderActionPolicy.canCancelInDetail(21, 14_999L))
        assertFalse(UjingOrderActionPolicy.canRestartInDetail(21, 14_999L))
        assertTrue(UjingOrderActionPolicy.canCancelInDetail(21, 15_000L))
        assertTrue(UjingOrderActionPolicy.canRestartInDetail(21, 15_000L))
        assertFalse(UjingOrderActionPolicy.canCancelInDetail(30, 60_000L))
        assertFalse(UjingOrderActionPolicy.canCancelInDetail(35, 60_000L))
        assertFalse(UjingOrderActionPolicy.canCancelInDetail(40, 60_000L))
        assertFalse(UjingOrderActionPolicy.canCancelInDetail(50, 60_000L))

        // 5 秒详情轮询：21/22/24/29/30/35 轮询，40 及终态停止
        for (st in listOf(21, 22, 24, 29, 30, 35)) {
            assertTrue("status $st should poll", UjingOrderActionPolicy.shouldPollDetail(st))
        }
        for (st in listOf(40, 50, 51, 52, 53, 54, 60, 61)) {
            assertFalse("status $st should stop polling", UjingOrderActionPolicy.shouldPollDetail(st))
        }

        // 倒计时格式化：<60min 与 >=60min
        assertEquals("34:05", UjingOrderActionPolicy.formatRemainingDuration(34 * 60 + 5))
        assertEquals("1:15:08", UjingOrderActionPolicy.formatRemainingDuration(75 * 60 + 8))

        // 仅 30/40 且未暂停且 remainTime > 0 才有 endAt
        val base = UjingOrderDetail(
            orderId = 1L, orderNo = null, deviceId = null, deviceNo = null,
            deviceTypeId = 2, deviceTypeName = null, storeName = null, serviceSubjectId = null,
            macAddress = null, moduleType = 7, status = 40, statusRemark = null, payFlag = 1,
            payPriceYuan = 3.0, wpOrder = null, workTime = 35, remainTime = 600,
            isPauseStatus = false, cycle = null, fetchedAt = 1_000_000L
        )
        assertEquals(1_600_000L, base.endAt())
        assertNull(base.copy(isPauseStatus = true).endAt())
        assertNull(base.copy(status = 24).endAt())
        assertNull(base.copy(status = 21).endAt())
        assertEquals(1_600_000L, base.copy(status = 30).endAt())
    }

    @Test
    fun `payment arguments ignores unrelated top-level urls and only scans trusted payInfo urls`() {
        val unrelatedTopLevel = """
            {
              "helpDoc": "https://cdn.example.com/help.html",
              "bannerImg": "https://ads.example.com/banner.png",
              "channel": "alipayF2F"
            }
        """.trimIndent()
        val parsedUnrelated = UjingPaymentArguments.from(JsonParser.parseString(unrelatedTopLevel).asJsonObject, "alipayF2F")
        assertNull(parsedUnrelated.payUrl)

        val trustedInPayInfo = """
            {
              "payInfo": {
                "customCashier": "https://qr.alipay.com/bax123456",
                "icon": "https://ads.example.com/icon.png"
              },
              "channel": "alipayF2F"
            }
        """.trimIndent()
        val parsedTrusted = UjingPaymentArguments.from(JsonParser.parseString(trustedInPayInfo).asJsonObject, "alipayF2F")
        assertEquals("https://qr.alipay.com/bax123456", parsedTrusted.payUrl)

        val untrustedFields = """
            {
              "payInfo": {"jumpURL": "https://evil.example/pay", "h5Url": "http://cashier.ujing.online/pay"},
              "payUrl": "intent://evil.example/pay#Intent;scheme=https;package=com.eg.android.AlipayGphone;end",
              "channel": "alipayF2F"
            }
        """.trimIndent()
        assertNull(UjingPaymentArguments.from(JsonParser.parseString(untrustedFields).asJsonObject, "alipayF2F").payUrl)

        val untrustedPayInfoString = """
            {"payInfo": "https://evil.example/pay", "channel": "alipayF2F"}
        """.trimIndent()
        assertNull(UjingPaymentArguments.from(JsonParser.parseString(untrustedPayInfoString).asJsonObject, "alipayF2F").payUrl)
    }

    @Test
    fun `cashier deadline respects server remain seconds, expireTime, createTime, and fallback`() {
        val now = 1_764_000_120_000L
        val base = UjingOrderDetail(
            orderId = 1L, orderNo = null, deviceId = null, deviceNo = null,
            deviceTypeId = 2, deviceTypeName = null, storeName = null, serviceSubjectId = null,
            macAddress = null, moduleType = 7, status = 10, statusRemark = null, payFlag = 0,
            payPriceYuan = 3.0, wpOrder = null, workTime = 35, remainTime = null,
            isPauseStatus = false, cycle = null, fetchedAt = now
        )
        // 1. 服务端直接给 payRemainSeconds=65
        assertEquals(now + 65_000L, UjingOrderActionPolicy.resolveCashierDeadlineMs(base.copy(payRemainSeconds = 65), now))
        // 2. 服务端给 expireTime（毫秒时间戳）
        assertEquals(now + 90_000L, UjingOrderActionPolicy.resolveCashierDeadlineMs(base.copy(expireTime = (now + 90_000L).toString()), now))
        // 3. 服务端给 2 分钟前的 createTime → 剩余 60 秒
        val createdTwoMinAgo = (now - 120_000L).toString()
        assertEquals(now + 60_000L, UjingOrderActionPolicy.resolveCashierDeadlineMs(base.copy(createTime = createdTwoMinAgo), now))
        // 4. 无任何时间字段时保守回退 now + 180s
        assertEquals(now + 180_000L, UjingOrderActionPolicy.resolveCashierDeadlineMs(base, now))
    }
}
