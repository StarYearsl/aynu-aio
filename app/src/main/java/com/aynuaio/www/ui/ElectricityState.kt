package com.aynuaio.www.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aynuaio.www.api.AcademicAuth
import com.aynuaio.www.api.ElectricityApi
import com.aynuaio.www.data.PowerReading
import com.aynuaio.www.data.PowerSource
import com.aynuaio.www.data.PowerSnapshot
import java.time.LocalDate
import com.aynuaio.www.utils.PrefsHelper
import kotlinx.coroutines.*

internal interface AcademicStorage {
    var visible: Boolean
    var snapshot: PowerSnapshot?
    val verifiedStudent: String?
    fun save(id: String?): Boolean
}

private object LocalAcademicStorage : AcademicStorage {
    override var visible: Boolean
        get() = !PrefsHelper.isInitialized || PrefsHelper.electricityEnabled
        set(value) { PrefsHelper.electricityEnabled = value }
    override var snapshot: PowerSnapshot?
        get() = PrefsHelper.powerSnapshot
        set(value) { PrefsHelper.powerSnapshot = value }
    override val verifiedStudent get() = PrefsHelper.verifiedStudent
    override fun save(id: String?) = PrefsHelper.saveVerifiedStudent(id)
}

internal class ElectricityState(
    private val scope: CoroutineScope,
    private val source: PowerSource = ElectricityApi,
    private val storage: AcademicStorage = LocalAcademicStorage,
    private val today: () -> Long = { LocalDate.now().toEpochDay() }
) {
    var enabled by mutableStateOf(storage.visible)
        private set
    var student by mutableStateOf(storage.verifiedStudent)
        private set
    var readings by mutableStateOf(emptyList<PowerReading>())
        private set
    var loading by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var cached: PowerSnapshot? = null

    private fun reset() {
        job?.cancel()
        job = null
        cached = null
        readings = emptyList()
        loading = false
        message = null
    }

    fun changeVisibility(show: Boolean) {
        if (!show) reset()
        enabled = show
        storage.visible = show
    }

    suspend fun bind(context: android.content.Context, id: String, password: String): String? {
        if (!enabled || PrefsHelper.usingPlaintextFallback) return "本机加密存储不可用，无法绑定"
        try {
            if (!AcademicAuth.verify(context, id, password)) return "请检查校园网连接或检查密码是否正确"
            currentCoroutineContext().ensureActive()
            if (!enabled || !storage.save(id)) return "未能保存教务绑定"
            reset()
            student = id
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: AcademicAuth.Failure) {
            return e.reason
        } catch (_: java.net.SocketTimeoutException) {
            return "连接学校统一认证平台超时，请稍后重试"
        } catch (_: javax.net.ssl.SSLException) {
            return "学校认证连接不安全，请检查网络和设备时间"
        } catch (_: Exception) {
            return "请检查校园网连接或检查密码是否正确"
        }
    }

    fun unbind() {
        reset()
        storage.save(null)
        student = null
    }

    fun onEnter() {
        if (!enabled || student == null || loading) return
        val saved = cached ?: storage.snapshot
        if (saved != null) {
            cached = saved
            readings = saved.readings
            if (saved.attemptedDay == today()) {
                message = status(saved)
                return
            }
        }
        refresh()
    }

    private fun status(snapshot: PowerSnapshot): String? = when {
        snapshot.failed && snapshot.readings.isNotEmpty() -> "刷新失败，显示上次读数，可下拉重试"
        snapshot.failed -> "查询失败，请下拉重试"
        snapshot.readings.isEmpty() -> "当前学号未关联可查询的宿舍"
        else -> null
    }

    private fun record(result: PowerSnapshot) {
        cached = result
        readings = result.readings
        message = status(result)
        storage.snapshot = result
    }

    fun refresh() {
        if (!enabled || student == null || loading) return
        val day = today()
        loading = true
        message = null
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = source.load()
                ensureActive()
                record(PowerSnapshot(day, result, failed = false))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isActive) record(PowerSnapshot(day, readings, failed = true))
            } finally {
                if (job === coroutineContext[Job]) loading = false
            }
        }
        job?.start()
    }
}
