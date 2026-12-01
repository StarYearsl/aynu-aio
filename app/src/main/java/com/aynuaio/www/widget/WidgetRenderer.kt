package com.aynuaio.www.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.google.gson.Gson
import com.aynuaio.www.MainActivity
import com.aynuaio.www.R
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.data.BalanceEstimator
import com.aynuaio.www.data.ShowerController
import com.aynuaio.www.data.ShowerOrderTarget
import com.aynuaio.www.model.CachedBill
import com.aynuaio.www.model.CachedDevice
import com.aynuaio.www.model.DeviceInfo
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.ScanPermission
import com.aynuaio.www.utils.MoneyFormat

/** 小组件尺寸 */
enum class WidgetSize(val label: String) {
    /** 1x1，整块就是一个开关。只有底色和图标，没有任何文字 */
    TILE("1x1"),

    /** 2x2，可自由拉伸；只有一套卡片布局，内容随尺寸自适应 */
    SMALL("2x2"),

    /** 2x4，带左侧图标导航与页面 */
    WIDE("2x4")
}

/** 小组件展示状态 */
internal sealed interface WidgetState {
    data object LoggedOut : WidgetState
    data object NoDevice : WidgetState

    data class Idle(
        val deviceName: String,
        val deviceDesc: String,
        val target: WidgetStartTarget,
        val occupied: Boolean = false
    ) : WidgetState

    data class Running(
        val deviceName: String,
        val deviceDesc: String,
        val preDeduct: Double,
        val startedAtMs: Long,
        val target: ShowerOrderTarget?
    ) : WidgetState
}

object WidgetRenderer {

    private val gson = Gson()

    /** App 底部导航的 tab 序号（0 账单首页 / 1 我的） */
    const val TAB_HOME = 0
    const val TAB_BILL = 0

    const val TAB_NEARBY = 1

    internal fun readState(): WidgetState {
        val session = NetworkModule.session()
        if (!PrefsHelper.isLoggedIn || session.loginCode != PrefsHelper.loginCode) {
            return WidgetState.LoggedOut
        }

        val snCode = PrefsHelper.lastDeviceSnCode
        if (snCode.isNullOrEmpty()) return WidgetState.NoDevice

        val name = PrefsHelper.lastDeviceName.ifEmpty { "上次使用的设备" }
        val desc = deviceDesc()

        val order = ShowerController.activeOrderFor(snCode)
        return if (order != null) {
            WidgetState.Running(
                deviceName = name,
                deviceDesc = desc,
                preDeduct = order.preDeduct,
                startedAtMs = ShowerController.startedAt(snCode),
                target = ShowerOrderTarget.capture(order)?.takeIf { it.owner == session.owner }
            )
        } else {
            WidgetState.Idle(
                name, desc, WidgetStartTarget(snCode, session.owner),
                occupied = PrefsHelper.occupiedFor(snCode)
            )
        }
    }

    internal fun build(
        context: Context,
        size: WidgetSize,
        state: WidgetState,
        appWidgetId: Int,
        disabled: DisabledReason? = null,
        tab: Int = 0
    ): RemoteViews {
        val noticeText = disabled?.text

        if (size == WidgetSize.TILE) {
            return buildTile(context, state, appWidgetId, disabled)
        }

        val views = RemoteViews(context.packageName, layoutRes(size))
        val nearbyInstalled = false

        views.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context, appWidgetId, TAB_HOME))

        fun bindAct(running: Boolean, explicit: PendingIntent? = null) {
            bindPillAction(
                views, running,
                explicit ?: actionIntent(context, appWidgetId, disabled, state)
            )
        }

        val rawName = when (state) {
            is WidgetState.Idle -> state.deviceName
            is WidgetState.Running -> state.deviceName
            else -> ""
        }
        val shownName = if (size == WidgetSize.SMALL) shortName(rawName) else rawName

        when (state) {
            WidgetState.LoggedOut -> {
                bindHeader(views, "未登录", "点此打开安师大杂烩", running = false, showDot = false)
                bindPanels(context, views, appWidgetId, idleText = "—", runningText = null, busyText = noticeText)
                bindAct(running = false)
            }

            WidgetState.NoDevice -> {
                bindHeader(
                    views, "请先选择设备",
                    "点此打开安师大杂烩",
                    running = false, showDot = false
                )
                bindPanels(context, views, appWidgetId, idleText = "—", runningText = null, busyText = noticeText)
                bindAct(
                    running = false,
                    explicit = openAppIntent(context, appWidgetId, TAB_HOME)
                )
            }

            is WidgetState.Idle -> {
                bindHeader(views, shownName, state.deviceDesc,
                    running = false, showDot = true, occupied = state.occupied)
                bindPanels(
                    context, views, appWidgetId,
                    idleText = lastConsumeText(state.target.snCode),
                    runningText = null,
                    busyText = noticeText
                )
                bindAct(running = false)
            }

            is WidgetState.Running -> {
                bindHeader(views, shownName, state.deviceDesc,
                    running = true, showDot = true)
                bindPanels(
                    context, views, appWidgetId,
                    idleText = null,
                    runningText = "预扣 · ${MoneyFormat.withSymbol(state.preDeduct)}",
                    timerText = null,
                    chronometerBase = chronometerBase(state.startedAtMs),
                    chronometerRunning = state.startedAtMs > 0L,
                    busyText = noticeText,
                    runningClick = actionIntent(context, appWidgetId, disabled, state)
                )
                bindAct(running = true)
            }
        }

        if (size == WidgetSize.WIDE) {
            val visibleTab = if (tab == TAB_NEARBY) TAB_HOME else tab
            bindTabs(views, context, appWidgetId, visibleTab, nearbyInstalled)
            bindPage(context, views, appWidgetId, visibleTab)
        }
        return views
    }

    /**
     * 1x1：整块就是一个开关。
     *
     * **故意不放设备名、计时、预扣金额**——一格大概四五十 dp，塞这些谁也看不清。
     * 用户要的就是「点一下开关热水」，详细状态由用水期间那条常驻通知承担。
     *
     * 状态只能靠底色 + 图标表达（RemoteViews 改不了背景，所以是三块叠着切 visibility）：
     *
     * | 状态 | 底色 | 图标 | 点击 |
     * |---|---|---|---|
     * | 空闲 | 玻璃灰 | 电源 | 开阀 |
     * | 使用中 | 蓝 | 停止方块 | 关阀 |
     * | 他人使用中 | 橙 | 锁 | 仍是开阀（服务端会拒绝，然后弹占用提示） |
     * | 未登录 / 还没选过设备 | 玻璃灰 | 电源 | 打开 App |
     */
    private fun buildTile(
        context: Context,
        state: WidgetState,
        appWidgetId: Int,
        disabled: DisabledReason?
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_linyu_1x1)

        val running = state is WidgetState.Running
        val occupied = (state as? WidgetState.Idle)?.occupied == true
        // 未登录 / 没有设备：点它没有任何可执行的动作，直接开 App 让用户去处理
        val needsApp = state is WidgetState.LoggedOut || state is WidgetState.NoDevice

        // 「正在开阀 / 关阀」是**过程**（要等好几秒）→ 盖一层转圈。
        // 「开阀失败」「他人使用中」「切换失败」是**结果** → 不转圈，改把瓷砖上的小字换掉。
        // 用 DisabledReason.isNotice 判断，别再手写枚举名单——加一个失败原因就会漏一处
        val noticeOnly = disabled?.isNotice == true
        val spinning = disabled != null && !noticeOnly

        // 空闲那块是三种情况共用的（真·空闲 / 未登录 / 没选过设备 / 一次失败提示），
        // 只有顶上的字不同——「未登录」的时候写「空闲」会让人以为能直接开阀。
        //
        // ⚠️ 失败时这里用**枚举自带的短文案**（「开阀失败」4 个字），不用服务端那句
        // 「账户异常，请检查账户信息」——瓷砖上只有一行 8sp 的位置，长句子放不下，
        // 缩短版本总比截成半句强。详细原因由 App 内的弹窗负责。
        val idleLabel = when {
            noticeOnly -> disabled!!.shortText
            state is WidgetState.LoggedOut -> context.getString(R.string.widget_1x1_state_logged_out)
            state is WidgetState.NoDevice -> context.getString(R.string.widget_1x1_state_no_device)
            else -> context.getString(R.string.widget_1x1_state_idle)
        }
        views.setTextViewText(R.id.widget_tile_idle_label, idleLabel)

        val showIdle = !running && !occupied && !spinning
        views.setViewVisibility(R.id.widget_tile_idle, if (showIdle) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_tile_using, if (running && !spinning) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_tile_occupied, if (occupied && !spinning) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_tile_busy, if (spinning) View.VISIBLE else View.GONE)

        // ⚠️ 隐藏的那几块也占着布局位置、也收得到触摸，必须把点击清掉，
        // 否则会点到看不见的按钮上
        val idle = R.id.widget_tile_idle
        val using = R.id.widget_tile_using
        val occ = R.id.widget_tile_occupied

        val idleClick = when {
            !showIdle -> null
            needsApp -> openAppIntent(context, appWidgetId, TAB_HOME)
            else -> actionIntent(context, appWidgetId, disabled, state)
        }
        val usingClick =
            if (running && !spinning) actionIntent(context, appWidgetId, null, state)
            else null
        // 占用中仍然让点：服务端会拒绝，App 那边会把它记成「占用中」并把通知发出来。
        // 直接摘掉点击的话，用户点了没反应，更懵
        val occClick =
            if (occupied && !spinning) actionIntent(context, appWidgetId, disabled, state)
            else null

        views.setOnClickPendingIntent(idle, idleClick)
        views.setOnClickPendingIntent(using, usingClick)
        views.setOnClickPendingIntent(occ, occClick)
        // 转圈那块永远不接点击：正在操作时连点会叠加请求
        views.setOnClickPendingIntent(R.id.widget_tile_busy, null)

        // 根布局也挂一份当前的点击动作。布局为了跟应用图标一样大留了 7dp 内边距，
        // 那圈留白落在根布局上、不在任何一块 tile 里——不补这一下，
        // 边缘就成了"看得见但点不着"的死区。
        // 点在内层 tile 上时由内层先接住，不会重复触发。
        views.setOnClickPendingIntent(
            R.id.widget_tile_root,
            if (spinning) null else idleClick ?: usingClick ?: occClick
        )

        return views
    }

    // ── 头部：状态点 + 设备名 + 状态徽章 ──

    private fun bindHeader(
        views: RemoteViews,
        name: String,
        desc: String,
        running: Boolean,
        showDot: Boolean,
        occupied: Boolean = false
    ) {
        views.setTextViewText(R.id.widget_device, name)
        views.setTextViewText(R.id.widget_device_desc, desc)

        if (showDot) {
            views.setTextViewText(R.id.widget_status_dot, "●")
            views.setTextColor(
                R.id.widget_status_dot,
                when {
                    running -> COLOR_USING
                    occupied -> COLOR_WARN
                    else -> COLOR_IDLE
                }
            )
        } else {
            views.setTextViewText(R.id.widget_status_dot, "")
        }

        // 三种徽章颜色不同，靠三个控件切 visibility（运行时改不了背景）。
        // 占用中优先于空闲：设备上确实有订单，只是不是你的。
        views.setViewVisibility(
            R.id.widget_badge_idle,
            if (!running && !occupied) View.VISIBLE else View.GONE
        )
        views.setViewVisibility(
            R.id.widget_badge_using,
            if (running) View.VISIBLE else View.GONE
        )
        views.setViewVisibility(
            R.id.widget_badge_occupied,
            if (!running && occupied) View.VISIBLE else View.GONE
        )
    }

    /**
     * 内嵌玻璃槽：空闲态显示「上次消费」，使用中显示「走秒 + 预扣」。
     *
     * 操作进行中（[busyText] 非空）时，这里改显示「正在开启…/正在关闭…」并**占满整个卡片**——
     * 用户点完按钮最想看到的是"它在动"，而不是原来那个数字。
     *
     * 点击行为按状态分：
     * - 空闲 → 打开 App 的账单页（上次消费是账单信息，点进去看明细最自然）
     * - 使用中 → 直接关阀（不用再去找那个小圆球）
     */
    private fun bindPanels(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
        idleText: String?,
        runningText: String?,
        timerText: String? = null,
        chronometerBase: Long = 0L,
        /** 计时器要不要**走秒**（见下面对 startedAt 的说明）；拿不到开阀时间时必须是 false */
        chronometerRunning: Boolean = true,
        busyText: String? = null,
        runningClick: PendingIntent? = null
    ) {
        // 三种面板叠在同一位置，切 visibility。
        // 忙碌时优先显示转圈面板——点完按钮最想看到的是"它在转"
        val showBusy = busyText != null
        val showIdle = idleText != null && !showBusy
        views.setViewVisibility(R.id.widget_panel_busy, if (showBusy) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_panel_idle, if (showIdle) View.VISIBLE else View.GONE)
        views.setViewVisibility(
            R.id.widget_panel_running,
            if (!showBusy && !showIdle) View.VISIBLE else View.GONE
        )
        if (showBusy) {
            views.setTextViewText(R.id.widget_busy_text, busyText ?: "")
            // 转圈期间卡片点击统一回 App，不做别的动作
            views.setOnClickPendingIntent(
                R.id.widget_panel_busy,
                openAppIntent(context, appWidgetId, TAB_BILL)
            )
            return
        }

        if (showIdle) {
            // 忙碌时把「上次消费」这个小标题藏掉，免得和「正在开启…」并排读起来别扭
            views.setTextViewText(R.id.widget_panel_label, if (busyText != null) "" else "上次消费")
            views.setTextViewText(R.id.widget_lastconsume, busyText ?: idleText ?: "—")
            views.setOnClickPendingIntent(
                R.id.widget_panel_idle,
                openAppIntent(context, appWidgetId, TAB_BILL)
            )
        } else {
            views.setTextViewText(R.id.widget_prededuct, busyText ?: runningText ?: "")
            if (busyText != null) {
                views.setChronometer(R.id.widget_timer, 0L, null, false)
                views.setTextViewText(R.id.widget_timer, busyText)
            } else if (timerText != null) {
                views.setChronometer(R.id.widget_timer, 0L, null, false)
                views.setTextViewText(R.id.widget_timer, timerText)
            } else {
                // ⚠️ 只有拿到**有效**的开阀时间才让它走秒。
                //
                // "设备是否在用"（订单列表）和"开阀时间"（`startedAt` 键）是**两处独立读取**，
                // 关阀 / 回滚的瞬间两者可能不一致。而 [chronometerBase] 在 `startedAt <= 0` 时
                // 返回的是"现在"，一旦以 running=true 启动，卡片就从 00:00 往上计数——
                // 用户看到的是「计时器跳一下清零、又重新开始计时」。
                // 拿不到起始时间时保持静止的 00:00（与空闲态同一处理），不要让它假装在走。
                views.setChronometer(R.id.widget_timer, chronometerBase, null, chronometerRunning)
            }
            // 使用中点卡片 = 关阀（正在操作时不响应，避免重复触发）
            views.setOnClickPendingIntent(R.id.widget_panel_running, runningClick)
        }
    }

    /**
     * 胶囊按钮（竖向 2x2 与 2x4）：**只有图标，没有文字**。
     * 图标已经写在布局的 drawableStart 里（开=电源、关=停止方块），这里只负责切显示和挂点击。
     * 显式写 null 清掉上一轮的点击，否则禁用态还会带着旧动作。
     */
    private fun bindPillAction(
        views: RemoteViews,
        running: Boolean,
        onClick: PendingIntent?
    ) {
        val visibleId = if (running) R.id.widget_action_stop else R.id.widget_action_start
        val hiddenId = if (running) R.id.widget_action_start else R.id.widget_action_stop

        views.setViewVisibility(hiddenId, View.GONE)
        views.setViewVisibility(visibleId, View.VISIBLE)
        views.setOnClickPendingIntent(visibleId, onClick)
    }

    // ── 2x4 侧边栏与三个页面 ──

    private fun bindTabs(views: RemoteViews, context: Context, appWidgetId: Int, tab: Int, nearbyInstalled: Boolean) {
        views.setViewVisibility(R.id.widget_tab_nearby_slot, if (nearbyInstalled) View.VISIBLE else View.GONE)
        for (i in 0..2) {
            val onId = when (i) {
                0 -> R.id.widget_tab0_on
                1 -> R.id.widget_tab1_on
                else -> R.id.widget_tab2_on
            }
            val offId = when (i) {
                0 -> R.id.widget_tab0_off
                1 -> R.id.widget_tab1_off
                else -> R.id.widget_tab2_off
            }
            val selected = i == tab
            views.setViewVisibility(onId, if (selected) View.VISIBLE else View.GONE)
            views.setViewVisibility(offId, if (selected) View.GONE else View.VISIBLE)
            views.setOnClickPendingIntent(
                if (selected) onId else offId,
                tabIntent(context, appWidgetId, i)
            )
        }
    }

    private fun bindPage(context: Context, views: RemoteViews, appWidgetId: Int, tab: Int) {
        views.setViewVisibility(R.id.widget_page0, if (tab == 0) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_page1, if (tab == 1) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_page2, if (tab == 2) View.VISIBLE else View.GONE)

        when (tab) {
            1 -> bindNearby(context, views, appWidgetId)
            2 -> {
                bindBills(views)
                // 账单页整页可点 → 进 App 的账单页看明细
                views.setOnClickPendingIntent(
                    R.id.widget_page2,
                    openAppIntent(context, appWidgetId, TAB_BILL)
                )
            }
        }
    }

    /**
     * 附近设备页：读 App 上次扫描存的快照。
     *
     * 小组件扫不了蓝牙，所以显示不了实时结果；但"为什么没有设备"是能判断的——
     * 没权限 / 蓝牙没开 / 扫过但没结果，这三种情况提示完全不同，
     * 一律显示「未扫描到附近设备」会让人以为是 App 的问题。
     */
    private fun bindNearby(context: Context, views: RemoteViews, appWidgetId: Int) {
        val blocker = nearbyBlocker(context)
        val cached = readCache(PrefsHelper.widgetNearbyJson, Array<CachedDevice>::class.java)
        val list = cached.take(2)
        val showList = blocker == null && list.isNotEmpty()

        views.setTextViewText(R.id.widget_near_synced, syncedAgoText())
        views.setViewVisibility(R.id.widget_near_list, if (showList) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_near_empty, if (showList) View.GONE else View.VISIBLE)
        if (!showList) {
            views.setTextViewText(
                R.id.widget_near_empty,
                blocker ?: if (PrefsHelper.widgetNearbyTime > 0L) "未发现热水器" else "未扫描到附近设备"
            )
            return
        }

        val rowIds = arrayOf(
            intArrayOf(R.id.widget_near0_emoji, R.id.widget_near0_name,
                R.id.widget_near0_desc, R.id.widget_near0_signal, R.id.widget_near0_rssi),
            intArrayOf(R.id.widget_near1_emoji, R.id.widget_near1_name,
                R.id.widget_near1_desc, R.id.widget_near1_signal, R.id.widget_near1_rssi)
        )
        val pickIds = intArrayOf(R.id.widget_near0_pick, R.id.widget_near1_pick)

        for (i in 0..1) {
            val d = list.getOrNull(i)
            if (d == null) {
                rowIds[i].forEach { views.setTextViewText(it, "") }
                views.setOnClickPendingIntent(pickIds[i], null)
            } else {
                views.setTextViewText(rowIds[i][0], d.emoji ?: "🚿")
                views.setTextViewText(rowIds[i][1], d.name ?: "")
                views.setTextViewText(rowIds[i][2], d.desc ?: "")
                views.setTextViewText(rowIds[i][3], "●")
                views.setTextColor(rowIds[i][3], signalColor(d.rssi))
                views.setTextViewText(rowIds[i][4], "${d.rssi} dBm")
                views.setTextColor(rowIds[i][4], signalColor(d.rssi))
                val mac = d.mac ?: ""
                views.setOnClickPendingIntent(
                    pickIds[i],
                    if (mac.isNotEmpty()) pickIntent(context, appWidgetId, i, mac) else null
                )
            }
        }
    }

    private fun nearbyBlocker(context: Context): String? {
        if (!ScanPermission.granted(context)) return "请在 App 中开启扫描权限"
        if (!isBluetoothOn(context)) return "请开启蓝牙后重试"
        return null
    }

    private fun isBluetoothOn(context: Context): Boolean = try {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        bm?.adapter?.isEnabled == true
    } catch (_: Exception) {
        false
    }

    /** 账单页：读 App 上次拉取的账单快照 */
    private fun bindBills(views: RemoteViews) {
        val list = readCache(PrefsHelper.widgetBillJson, Array<CachedBill>::class.java)
        val balance = BalanceEstimator.realBalance()
        views.setTextViewText(R.id.widget_balance, BalanceEstimator.format(balance))
        views.setTextViewText(R.id.widget_balance_label, BalanceEstimator.title())

        val rowIds = arrayOf(
            intArrayOf(R.id.widget_bill0_emoji, R.id.widget_bill0_name,
                R.id.widget_bill0_time, R.id.widget_bill0_price),
            intArrayOf(R.id.widget_bill1_emoji, R.id.widget_bill1_name,
                R.id.widget_bill1_time, R.id.widget_bill1_price)
        )
        for (i in 0..1) {
            val b = list.getOrNull(i)
            if (b == null) {
                views.setTextViewText(rowIds[i][0], "—")
                views.setTextViewText(rowIds[i][1], if (i == 0) "在 App 里刷新账单" else "—")
                views.setTextViewText(rowIds[i][2], "")
                views.setTextViewText(rowIds[i][3], "")
            } else {
                views.setTextViewText(rowIds[i][0], b.emoji ?: "🚿")
                views.setTextViewText(rowIds[i][1], b.name ?: "")
                views.setTextViewText(rowIds[i][2], b.timeText ?: "")
                views.setTextViewText(rowIds[i][3], MoneyFormat.billAmount(b.moneyText?.removePrefix("-¥ ")))
            }
        }
    }

    private fun <T> readCache(json: String, cls: Class<Array<T>>): List<T> = try {
        if (json.isBlank()) emptyList() else gson.fromJson(json, cls)?.toList() ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * 「上次扫描」距今多久，跟在「附近设备」后面。
     * 小组件扫不了蓝牙，页面上看到的永远是快照——不标出来会被当成实时数据。
     * 还没扫过时返回空串，不留一个空的括号。
     */
    private fun syncedAgoText(): String {
        val t = PrefsHelper.widgetNearbyTime
        if (t <= 0L) return ""
        val mins = (System.currentTimeMillis() - t) / 60_000L
        val ago = when {
            mins < 1 -> "刚刚"
            mins < 60 -> "$mins 分钟前"
            else -> "${mins / 60} 小时前"
        }
        return "（$ago）"
    }

    /** 信号强度配色，与 App 首页的强/中/弱一致 */
    private fun signalColor(rssi: Int): Int = when {
        rssi >= -70 -> COLOR_IDLE      // 强
        rssi >= -85 -> COLOR_WARN      // 中
        else -> COLOR_DANGER           // 弱
    }

    private fun lastConsumeText(snCode: String): String {
        val money = PrefsHelper.lastConsumeFor(snCode)
        return if (money > 0f) MoneyFormat.withSymbol(money.toDouble()) else "¥ —"
    }

    /** 早期版本写进去的是「热水器 / 洗手台 / 饮水机」这种简写，认出来就用 emoji 重推一遍 */
    private val BARE_TYPE_NAMES = setOf("热水器", "洗手台", "饮水机")

    /**
     * 副标题（卫生间热水器 / 洗手台热水器 / 直饮水机 · 冷水…）。
     *
     * `lastDeviceTypeName` 只在**开始洗澡**时才写入，所以老用户升级上来存的还是旧值。
     * 这里发现是简写就按 emoji 反推，不用等下一次开阀。
     */
    private fun deviceDesc(): String {
        val stored = PrefsHelper.lastDeviceTypeName
        if (stored.isNotEmpty() && stored !in BARE_TYPE_NAMES) return stored
        return when (PrefsHelper.lastDeviceEmoji) {
            "🪥" -> "洗手台热水器"
            "❄️" -> "直饮水机 · 冷水"
            "♨️" -> "直饮水机 · 热水"
            else -> "卫生间热水器"
        }
    }

    /**
     * 取完整设备名的最后一个词。
     * 设备名经过 DeviceInfo.formatDeviceName 处理过，分段之间用空格连接
     * （「龙川北苑 3号楼南 320房」），所以按空白取最后一段即可。
     */
    private fun shortName(full: String): String =
        full.trim().split(' ', '　', '-').lastOrNull { it.isNotBlank() } ?: full

    /**
     * 把「挂钟时间戳」换算成 Chronometer 要的基准。
     *
     * Chronometer 用 SystemClock.elapsedRealtime()（开机以来）算差值，而 startedAt 存的是
     * System.currentTimeMillis()（1970 以来），原点不同，必须换算。
     *
     * ⚠️ 关键：换算必须用「**开机那一刻的挂钟时间**」，不能用「现在」。
     * 如果用 `elapsedRealtime() - (now - startedAt)`，那每次重绘算出来的 base 都会
     * 跟着渲染时刻平移——两个小组件渲染相差几百毫秒，base 就差几百毫秒，
     * 而 Chronometer 是按 base 的秒边界跳的，于是两边每秒里有一小段时间显示不同的秒数
     * （点一下侧边栏就会复现）。
     * 改成 `startedAt - bootWallMs` 后 base 只由 startedAt 决定，所有小组件同相位。
     */
    private fun chronometerBase(startedAtMs: Long): Long {
        if (startedAtMs <= 0L) return SystemClock.elapsedRealtime()
        val bootWallMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return startedAtMs - bootWallMs
    }

    /** 操作进行中时按钮要显示成什么 */
    /**
     * @param text      2x2 / 2x4 上显示的文案，放在那条能放一句话的面板里
     * @param shortText 1x1 瓷砖上显示的一行 8sp 小字。默认和 [text] 一样；
     *                  只有 [text] 太长、瓷砖上放不下的才需要单独给一个短的
     */
    enum class DisabledReason(val text: String, val shortText: String = text) {
        STARTING("正在开启…"),
        STOPPING("正在关闭…"),
        REFRESHING("正在刷新…"),
        SWITCHING("正在切换设备…"),

        /**
         * 开阀预算耗尽、状态没对齐时的提示。
         *
         * ⚠️ **不能写成「请重试」**。这个状态下按钮发的是 `ACTION_REFRESH`
         * （见 `actionIntent`），走 `ShowerController.reconcile()` —— 只是**重新查一次
         * 服务端状态**，不会重新开阀。写成"重试"会和按钮行为对不上：用户按下去发现
         * 水没开，只会更困惑。
         *
         * 之所以不干脆改成重开：第一次的 `downRate` 可能还在服务端飞行，
         * 这时 `queryUsing` 查不到订单，再发一次就会**重复下单**。所以这一态刻意只读。
         */
        UNKNOWN("点此刷新"),

        /**
         * 网络不通。
         *
         * 以前这种情况**没有任何提示**：断网点开阀时 `openValve` 第一步请求就抛异常，
         * 冒到接收器被 catch 掉、只落一条日志，卡片上的「正在开启…」闪一下就没。
         * 用户完全不知道刚才那一下为什么没反应。
         */
        NETWORK("网络异常"),

        /**
         * 「选用」时服务端说没有这台设备。
         *
         * 和 [NETWORK] 分开是因为**原因不同**：以前两者共用一句「切换失败，请稍后再试」，
         * 于是"这台设备已经不在服务端了"被说成了网络问题，用户会去查网络——查不出东西。
         */
        DEVICE_NOT_FOUND("设备不存在"),

        /**
         * 想开的设备正被别人用着。
         *
         * 文案刻意短——小组件的忙碌面板只有一行，2x2 上大约只放得下 5 个字。
         * 「可以再点」这个意思靠徽章变成「占用中」+ 按钮仍然可点来传达。
         */
        IN_USE_BY_OTHERS("占用中"),

        /**
         * 开阀失败（服务端拒绝、余额不足之类）。
         *
         * 文案刻意短——桌面上只有一行位置，服务端那句「账户异常，请检查账户信息」
         * 根本放不下，**完整原因由 `Notifier.showOpenFailed` 发横幅通知带出来**。
         * 以前失败只写一行日志，桌面上什么反应都没有，用户以为没点上。
         */
        FAILED("开阀失败");

        /**
         * 是「结果」而不是「过程」——渲染时不转圈，而且**按钮照常可点**。
         *
         * 用户在失败后想再点一次重试是很自然的，把点击清掉会让他以为小组件坏了。
         */
        val isNotice: Boolean
            get() = this == FAILED || this == DEVICE_NOT_FOUND ||
                this == NETWORK || this == IN_USE_BY_OTHERS
    }


    // 与设计稿 CSS 变量一致的状态色
    private const val COLOR_IDLE = 0xFF22C55E.toInt()
    private const val COLOR_USING = 0xFF3B82F6.toInt()
    private const val COLOR_WARN = 0xFFF59E0B.toInt()
    private const val COLOR_DANGER = 0xFFEF4444.toInt()
}
