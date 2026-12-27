package com.aynuaio.www.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.api.ProjectAuthContext
import com.aynuaio.www.api.generateUseCodeSafe
import com.aynuaio.www.api.getAccountInfoSafe
import com.aynuaio.www.api.getBindCardInfoSafe
import com.aynuaio.www.api.getProjectBillListSafe
import com.aynuaio.www.api.getProjectInfoSafe
import com.aynuaio.www.api.getUseCodeSafe
import com.aynuaio.www.api.getWalletSafe
import com.aynuaio.www.api.queryUnpaidBillsSafe
import com.aynuaio.www.api.requestDeductSafe
import com.aynuaio.www.api.setUseCodeSafe
import com.aynuaio.www.api.updateUseCodeStatusSafe
import com.aynuaio.www.data.BillHistoryCache
import com.aynuaio.www.data.ProjectAuthRepository
import com.aynuaio.www.data.UseCodePolicy
import com.aynuaio.www.model.AccountInfo
import com.aynuaio.www.model.BillItem
import com.aynuaio.www.model.UnpaidBill
import com.aynuaio.www.model.UseCodeData
import com.aynuaio.www.model.WalletData
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.UserFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

class MainViewModel : ViewModel() {

    var walletInfo by mutableStateOf<WalletData?>(null)
    var toastMessage by mutableStateOf<String?>(null)
    var kickedOut by mutableStateOf(false)

    private var kickWatchJob: Job? = null

    /**
     * 会话级协程作用域。
     *
     * 所有发请求的任务都挂在这上面，而不是直接挂 viewModelScope——
     * 这样被挤号 / 退出登录时可以把它们整体取消，避免旧会话响应回来干扰新会话。
     */
    private var sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
    private fun sessionScope() = CoroutineScope(viewModelScope.coroutineContext + sessionJob)

    // ── 账单 ──
    var billList by mutableStateOf<List<BillItem>>(emptyList())
    var billHistory by mutableStateOf<List<BillItem>>(emptyList())
    var isLoadingBills by mutableStateOf(false)
    var billRefreshFailed by mutableStateOf(false)
        private set
    private var billLoadJob: Job? = null
    private var billLoadSequence = 0

    fun isDefaultProjectBill(bill: BillItem): Boolean =
        bill.belongsTo(PrefsHelper.projectId, PrefsHelper.accountId)

    var useCodeData by mutableStateOf<UseCodeData?>(null)
        private set

    /**
     * 使用码接口有没有成功拉过一次。
     * 界面靠它区分「还没拉到」与「服务端返回尚未领取」。
     */
    var useCodeLoaded by mutableStateOf(false)
        private set
    private var useCodeQuota by mutableStateOf(PrefsHelper.useCodeQuota())
    val useCodeRemaining: Int? get() = UseCodePolicy.remainingToday(useCodeQuota)
    val useCodeBlockReason: String? get() = UseCodePolicy.blockReason(useCodeData?.resetAvailability, useCodeRemaining)
    var changingUseCodeStatus by mutableStateOf(false)
        private set
    private var generatingUseCode = false
    private var claimingUseCode = false
    private var useCodeLoadSeq = 0
    var useCodeError by mutableStateOf<String?>(null)
        private set

    /**
     * 账号信息（姓名 / 学号 / 绑定状态）。null = 还没拉到。
     */
    var accountInfo by mutableStateOf<AccountInfo?>(null)
        private set
    var accountInfoLoaded by mutableStateOf(PrefsHelper.userName.isNotBlank() || PrefsHelper.userStudentId.isNotBlank())
        private set
    var accountInfoError by mutableStateOf<String?>(null)
        private set
    private var loadingAccountInfo = false
    private var profileLoadSeq = 0

    /** 趣智校园钱包余额（`/account/wallet`）。 */
    var walletBalance by mutableStateOf(PrefsHelper.walletBalance.toDoubleOrNull())
        private set

    /** 当前账号的手机号。 */
    var phone by mutableStateOf(PrefsHelper.telephone)

    /** 学校名（`/project/info/triple` 的 `projectName`）。 */
    var schoolName by mutableStateOf(PrefsHelper.schoolName)
        private set

    internal val electricity = ElectricityState(viewModelScope)
    private var pickupController: com.aynuaio.www.pickup.PickupIdentityController? = null

    fun pickupIdentity(context: android.content.Context): com.aynuaio.www.pickup.PickupIdentityController {
        return pickupController ?: com.aynuaio.www.pickup.PickupIdentityController(context.applicationContext)
            .also { pickupController = it }
    }

    override fun onCleared() {
        super.onCleared()
        stopKickWatch()
        sessionJob.cancel()
        pickupController?.cleanup()
    }

    fun logout(clearUjing: Boolean = true, context: android.content.Context? = null): Boolean {
        if (clearUjing) {
            // 应用级退出同时清除取件平台 WebView 会话与临时二维码；挤号只清趣智时不动取件会话。
            // 门禁未能同步落盘且取件会话未确认清除时，取消本次注销，保留当前会话等待重试。
            val pickup = context?.let { pickupIdentity(it) } ?: pickupController
            val gateOrSessionConfirmed = pickup?.onAppLogout()
                ?: PrefsHelper.setPickupLogoutCleanupPending(true)
            if (!gateOrSessionConfirmed) {
                toastMessage = "无法安全保存取件清理状态，已取消退出，请重试或清除应用数据"
                return false
            }
        }
        stopKickWatch()
        sessionJob.cancel()
        sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])

        toastMessage = null
        kickedOut = false
        resetBillHistory()
        useCodeData = null
        walletInfo = null
        accountInfo = null
        walletBalance = null
        phone = ""
        useCodeLoaded = false
        useCodeLoadSeq++
        changingUseCodeStatus = false
        generatingUseCode = false
        claimingUseCode = false
        useCodeQuota = null
        useCodeError = null
        profileLoadSeq++
        loadingAccountInfo = false
        accountInfoLoaded = false
        accountInfoError = null
        unpaidBills = emptyList()
        deductingConsumeDate = null
        unpaidSeq++
        PrefsHelper.clear(clearUjing = clearUjing)
        AppLogger.clear()
        return true
    }

    // ── 挤号 ──

    private val kickWatchIntervalMs = 25_000L

    /** 开始挤号心跳检测：登录后按生命周期在前后台启停。 */
    fun startKickWatch() {
        if (kickWatchJob?.isActive == true) return
        kickWatchJob = sessionScope().launch {
            while (isActive) {
                delay(kickWatchIntervalMs)
                if (kickedOut) break
                try {
                    val resp = NetworkModule.apiService.getWalletSafe()
                    if (resp.success) {
                        resp.data?.money?.toDoubleOrNull()?.let {
                            walletBalance = it
                            PrefsHelper.walletBalance = it.toString()
                        }
                    } else checkKick(resp.displayMessage)
                } catch (e: Exception) {
                    checkKickEx(e)
                }
            }
        }
    }

    fun stopKickWatch() {
        kickWatchJob?.cancel()
        kickWatchJob = null
    }

    private fun kickOut() {
        if (kickedOut) return
        kickedOut = true
        stopKickWatch()
        resetBillHistory()
        PrefsHelper.clear()
        unpaidBills = emptyList()
        deductingConsumeDate = null
        unpaidSeq++
        sessionJob.cancel()
        sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        AppLogger.clear()
    }

    private fun checkKick(msg: String?) {
        if (msg.isNullOrEmpty()) return
        if (msg.contains("登录") || msg.contains("token") || msg.contains("失效") || msg.contains("过期") || msg.contains("认证") || msg.contains("未登录") || msg.contains("请重新")) {
            kickOut()
        }
    }

    private fun checkKickEx(e: Exception) {
        val m = e.message ?: return
        if (m.contains("401") || m.contains("403") || m.contains("Unauthorized") || m.contains("Forbidden")) {
            kickOut()
        }
    }

    /** 开始一次新会话：登录成功后调用。 */
    fun beginSession() {
        sessionJob.cancel()
        sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        resetBillHistory()
        stopKickWatch()
        kickedOut = false
        phone = PrefsHelper.telephone
        useCodeQuota = PrefsHelper.useCodeQuota()
        useCodeLoadSeq++
        changingUseCodeStatus = false
        generatingUseCode = false
        claimingUseCode = false
        useCodeError = null
        profileLoadSeq++
        loadingAccountInfo = false
        accountInfoLoaded = PrefsHelper.userName.isNotBlank() || PrefsHelper.userStudentId.isNotBlank()
        accountInfoError = null
    }

    fun refreshWallet() {
        sessionScope().launch {
            try {
                val resp = NetworkModule.apiService.getWalletSafe()
                if (resp.success) {
                    walletInfo = resp.data
                    resp.data?.money?.toDoubleOrNull()?.let {
                        walletBalance = it
                        PrefsHelper.walletBalance = it.toString()
                    }
                } else checkKick(resp.displayMessage)
            } catch (e: Exception) {
                checkKickEx(e)
                val msg = e.message ?: ""
                if (msg.contains("Unable to resolve host", ignoreCase = true) ||
                    msg.contains("No address associated", ignoreCase = true) ||
                    msg.contains("Network is unreachable", ignoreCase = true) ||
                    msg.contains("Failed to connect", ignoreCase = true)) {
                    toastMessage = "网络连接失败，请检查网络"
                }
            }
        }
    }

    fun loadUseCode() {
        if (changingUseCodeStatus || claimingUseCode) return
        val seq = ++useCodeLoadSeq
        sessionScope().launch {
            try {
                val resp = NetworkModule.apiService.getUseCodeSafe()
                if (seq != useCodeLoadSeq) return@launch
                if (resp.success && resp.data != null) useCodeData = resp.data
                useCodeLoaded = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (seq == useCodeLoadSeq) useCodeLoaded = true }
        }
    }

    /** 同一时刻只发送一次开关请求；确认成功后更新卡片，失败保留原状态。 */
    fun setUseCodeEnabled(enabled: Boolean) {
        if (changingUseCodeStatus || claimingUseCode || !useCodeLoaded) return
        changingUseCodeStatus = true
        val seq = ++useCodeLoadSeq
        sessionScope().launch {
            try {
                val status = if (enabled) 1 else 0
                val response = NetworkModule.apiService.updateUseCodeStatusSafe(status, NetworkModule.authFields())
                if (seq != useCodeLoadSeq) return@launch
                if (response.success) useCodeData = (useCodeData ?: UseCodeData()).copy(useCodeStatus = status)
                else toastMessage = UserFeedback.message(response.displayMessage, "操作失败，请重试")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (seq == useCodeLoadSeq) toastMessage = "操作失败，请重试" }
            finally { if (seq == useCodeLoadSeq) changingUseCodeStatus = false }
        }
    }

    /**
     * 「换一个」：换出候选使用码，不改变当前生效的码。
     *
     * @param onResult 成功时回调 `(新码, 剩余次数)`；失败回调 null
     */
    fun generateUseCode(onResult: (Pair<String, Int>?) -> Unit) {
        val reason = useCodeBlockReason
        if (reason != null || generatingUseCode || claimingUseCode) {
            useCodeError = reason ?: "请稍候再试"
            onResult(null)
            return
        }
        generatingUseCode = true
        useCodeError = null
        val owner = PrefsHelper.useCodeOwner()
        val requestSession = sessionJob
        sessionScope().launch {
            val r = try {
                val resp = NetworkModule.apiService.generateUseCodeSafe(NetworkModule.authFields())
                if (requestSession !== sessionJob || owner != PrefsHelper.useCodeOwner()) return@launch
                UseCodePolicy.quotaFromResponse(resp.data?.remainTimes, resp.errorCode)?.let {
                    useCodeQuota = it
                    PrefsHelper.saveUseCodeQuota(owner, it)
                }
                val code = resp.data?.useCode
                if (resp.success && !code.isNullOrEmpty()) {
                    code to (resp.data?.remainTimes ?: -1)
                } else {
                    useCodeError = if (resp.errorCode == 79) UseCodePolicy.EXHAUSTED_MESSAGE
                        else UserFeedback.message(resp.displayMessage, "换码失败，请重试")
                    null
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                useCodeError = "换码失败，请重试"
                null
            } finally { if (requestSession === sessionJob) generatingUseCode = false }
            onResult(r)
        }
    }

    /** 「确定领取」：把换出来的候选码设为当前生效的使用码。成功返回 true */
    fun claimUseCode(useCode: String, onResult: (Boolean) -> Unit) {
        if (claimingUseCode || generatingUseCode || changingUseCodeStatus || useCode.isBlank()) {
            onResult(false)
            return
        }
        claimingUseCode = true
        val seq = ++useCodeLoadSeq
        sessionScope().launch {
            val ok = try {
                NetworkModule.apiService
                    .setUseCodeSafe(useCode, NetworkModule.authFields())
                    .success
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                false
            } finally { if (seq == useCodeLoadSeq) claimingUseCode = false }
            if (seq != useCodeLoadSeq) return@launch
            if (ok) {
                useCodeData = (useCodeData ?: UseCodeData()).copy(useCode = useCode, resetAvailability = 0)
                loadUseCode()
            }
            onResult(ok)
        }
    }

    /** 拉账号信息（姓名 / 学号 / 校园卡绑定状态）。 */
    fun loadAccountInfo() {
        if (!PrefsHelper.isLoggedIn || loadingAccountInfo) return
        loadingAccountInfo = true
        accountInfoError = null
        val seq = ++profileLoadSeq
        sessionScope().launch {
            try {
                val response = NetworkModule.apiService.getAccountInfoSafe()
                if (seq != profileLoadSeq) return@launch
                if (!response.success) {
                    accountInfoError = "信息加载失败，点击重试"
                    checkKick(response.displayMessage)
                    return@launch
                }
                response.data?.let {
                    applyIdentity(it.name, it.idCardNumber, it)
                }
                if (PrefsHelper.userName.isEmpty() || PrefsHelper.userStudentId.isEmpty()) {
                    NetworkModule.apiService.getBindCardInfoSafe().data?.let {
                        if (seq != profileLoadSeq) return@launch
                        applyIdentity(it.name, it.idCardNumber, null)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (seq == profileLoadSeq) accountInfoError = "信息加载失败，点击重试" }
            finally {
                if (seq == profileLoadSeq) {
                    accountInfoLoaded = true
                    loadingAccountInfo = false
                }
            }
        }
    }

    private fun applyIdentity(name: String?, studentId: String?, extra: AccountInfo?) {
        val n = name?.takeIf { it.isNotBlank() }
        val s = studentId?.takeIf { it.isNotBlank() }
        if (n != null) PrefsHelper.userName = n
        if (s != null) PrefsHelper.userStudentId = s
        if (n == null && s == null && extra == null) return

        val cur = accountInfo
        val merged = AccountInfo(
            name = n ?: cur?.name,
            idCardNumber = s ?: cur?.idCardNumber,
            telephone = extra?.telephone ?: cur?.telephone,
            genderName = extra?.genderName ?: cur?.genderName,
            cardStatus = extra?.cardStatus ?: cur?.cardStatus,
            cardStatusName = extra?.cardStatusName ?: cur?.cardStatusName,
            gradeName = extra?.gradeName ?: cur?.gradeName,
            className = extra?.className ?: cur?.className
        )
        if (merged != cur) accountInfo = merged
    }

    /** 未支付账单列表。 */
    var unpaidBills by mutableStateOf<List<UnpaidBill>>(emptyList())
        private set

    val deductibleBills: List<UnpaidBill>
        get() = unpaidBills.filter { !it.consumeDate.isNullOrBlank() }

    /** 未支付账单的 `consumeDate` 集合。 */
    val unpaidConsumeDates: Set<String>
        get() = deductibleBills.mapNotNull { it.consumeDate }.toSet()

    /** 正在代扣的那条账单的 consumeDate；非空期间按钮禁用，防止连点重复扣款 */
    var deductingConsumeDate by mutableStateOf<String?>(null)
        private set

    private var unpaidSeq = 0

    private suspend fun fetchUnpaid(): List<UnpaidBill>? = try {
        val resp = NetworkModule.apiService.queryUnpaidBillsSafe(NetworkModule.authFields())
        if (resp.success) resp.data ?: emptyList() else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 拉未支付账单列表。失败保持原样，不清空。 */
    fun loadUnpaidBills() {
        if (!PrefsHelper.isLoggedIn) return
        val seq = ++unpaidSeq
        sessionScope().launch {
            val list = fetchUnpaid() ?: return@launch
            if (seq == unpaidSeq) unpaidBills = list
        }
    }

    // ── 代扣 ──

    sealed interface DeductResult {
        data class Ok(val consumeDate: String) : DeductResult
        data class Failed(val consumeDate: String, val reason: String?) : DeductResult
        data class Unknown(val consumeDate: String) : DeductResult
    }

    private suspend fun deductOnce(consumeDate: String): DeductResult = try {
        val resp = NetworkModule.apiService
            .requestDeductSafe(consumeDate, NetworkModule.authFields())
        if (resp.success) DeductResult.Ok(consumeDate)
        else DeductResult.Failed(consumeDate, resp.displayMessage)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        DeductResult.Unknown(consumeDate)
    }

    private suspend fun reconcileUnpaid(): List<UnpaidBill>? {
        val list = fetchUnpaid() ?: return null
        unpaidSeq++
        unpaidBills = list
        return list
    }

    /** 手动请求代扣（单笔）。 */
    fun requestDeduct(consumeDate: String, onResult: (DeductResult) -> Unit) {
        if (consumeDate.isBlank()) return
        if (deductingConsumeDate != null) {
            onResult(DeductResult.Failed(consumeDate, BUSY_MESSAGE))
            return
        }

        deductingConsumeDate = consumeDate
        sessionScope().launch {
            try {
                val r = deductOnce(consumeDate)
                when (r) {
                    is DeductResult.Ok -> {
                        unpaidBills = unpaidBills.filterNot { it.consumeDate == consumeDate }
                        loadUnpaidBills()
                        loadBills()
                    }
                    is DeductResult.Unknown -> reconcileUnpaid() ?: loadUnpaidBills()
                    is DeductResult.Failed -> Unit
                }
                onResult(r)
            } catch (_: CancellationException) {
                // 会话级取消：清锁即可
            } finally {
                deductingConsumeDate = null
            }
        }
    }

    companion object {
        /** 被另一个代扣挡住时给用户的说法 */
        const val BUSY_MESSAGE = "正在处理另一笔代扣，请稍候"
    }

    /** 拉学校名填进「学校」那一行。 */
    fun loadSchoolName() {
        if (!PrefsHelper.isLoggedIn) return
        sessionScope().launch {
            try {
                val n = NetworkModule.apiService.getProjectInfoSafe().data?.projectName
                if (!n.isNullOrBlank() && n != PrefsHelper.schoolName) {
                    PrefsHelper.schoolName = n
                    schoolName = n
                }
            } catch (_: Exception) {}
        }
    }

    /** 刷新趣智校园钱包余额、使用码、账单与未支付列表。 */
    fun pullRefresh() {
        refreshWallet()
        loadUseCode()
        loadBills()
        loadUnpaidBills()
    }

    // ── 账单 ──
    private fun resetBillHistory() {
        billLoadSequence++
        billLoadJob?.cancel()
        billLoadJob = null
        billList = emptyList()
        billHistory = emptyList()
        billRefreshFailed = false
        isLoadingBills = false
    }

    private data class BillMonthResult(
        val source: ProjectAuthContext,
        val bills: List<BillItem>,
        val refreshed: Boolean
    )

    private suspend fun loadBillMonth(
        session: ProjectAuthContext,
        source: ProjectAuthContext,
        month: YearMonth
    ): BillMonthResult {
        val cacheKey = BillHistoryCache.monthAccountKey(session.owner, source, month)
        val fresh = try {
            val response = NetworkModule.apiService.getProjectBillListSafe(month.toString(), session, source)
            if (response.success) {
                BillHistoryCache.fromProject(response.data.orEmpty(), source)
            } else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 其他项目的权限或接口异常不能使默认账号退出登录。
            if (source == session) checkKickEx(e)
            null
        }
        ProjectAuthRepository.requireCurrent(session)
        val bills = withContext(Dispatchers.IO) {
            if (fresh != null) PrefsHelper.saveCachedBills(cacheKey, fresh)
            fresh ?: PrefsHelper.getCachedBills(cacheKey)
        }
        return BillMonthResult(source, bills, fresh != null)
    }

    fun loadBills() {
        val session = NetworkModule.session()
        if (session.loginCode.isBlank()) return
        val sequence = ++billLoadSequence
        billLoadJob?.cancel()
        billLoadJob = sessionScope().launch {
            isLoadingBills = true
            try {
                val currentMonth = YearMonth.now()
                val months = (0L..2L).map(currentMonth::minusMonths)
                val cachedSorted = withContext(Dispatchers.IO) {
                    val cached = ProjectAuthRepository.knownAccounts(session).flatMap { source ->
                        months.flatMap { month ->
                            PrefsHelper.getCachedBills(BillHistoryCache.monthAccountKey(session.owner, source, month))
                        }
                    }
                    if (cached.isNotEmpty()) BillHistoryCache.newestFirst(cached) else emptyList()
                }
                if (cachedSorted.isNotEmpty() && billHistory != cachedSorted) {
                    billHistory = cachedSorted
                    billList = cachedSorted.take(20)
                }

                ProjectAuthRepository.refreshAccounts(session)
                val accounts = ProjectAuthRepository.knownAccounts(session)
                val results = accounts.flatMap { source -> months.map { source to it } }.chunked(3).flatMap { batch ->
                    coroutineScope {
                        batch.map { (source, month) -> async { loadBillMonth(session, source, month) } }.awaitAll()
                    }
                }
                ProjectAuthRepository.requireCurrent(session)
                val mergedSorted = withContext(Dispatchers.Default) {
                    BillHistoryCache.newestFirst(results.flatMap { it.bills })
                }
                if (billHistory != mergedSorted) {
                    billHistory = mergedSorted
                    billList = mergedSorted.take(20)
                }
                billRefreshFailed = results.any { !it.refreshed }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (NetworkModule.session() == session) billRefreshFailed = true
            } finally {
                if (sequence == billLoadSequence) isLoadingBills = false
            }
        }
    }
}
