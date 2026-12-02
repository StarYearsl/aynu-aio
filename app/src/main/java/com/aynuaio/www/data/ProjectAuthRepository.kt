package com.aynuaio.www.data

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.aynuaio.www.api.*
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private data class ProjectAccountsSnapshot(
    @SerializedName("owner") val owner: String,
    @SerializedName("accounts") val accounts: Map<String, String> = emptyMap()
) {
    fun belongsTo(session: ProjectAuthContext): Boolean = owner == session.owner
}

/** 按登录用户隔离的多项目账单账户映射，不保存 token。 */
object ProjectAuthRepository {
    private val gson = Gson()
    private val refreshMutex = Mutex()
    private var cache: ProjectAccountsSnapshot? = null
    private var lastAttemptToken = ""
    private var lastAttemptAt = 0L

    @Synchronized private fun current(session: ProjectAuthContext): ProjectAccountsSnapshot {
        cache?.takeIf { it.belongsTo(session) }?.let { return it }
        val restored = runCatching {
            gson.fromJson(PrefsHelper.projectRoutingJson, ProjectAccountsSnapshot::class.java)?.takeIf {
                it.belongsTo(session) && it.accounts.all { (p, a) -> p.toLong() > 0 && a.toLong() > 0 }
            }
        }.getOrNull()
        return (restored ?: ProjectAccountsSnapshot(session.owner)).also { cache = it }
    }

    @Synchronized private fun save(value: ProjectAccountsSnapshot, session: ProjectAuthContext) {
        requireCurrent(session)
        cache = value
        if (!PrefsHelper.usingPlaintextFallback) PrefsHelper.projectRoutingJson = gson.toJson(value)
    }

    @Synchronized fun clear() {
        cache = null
        lastAttemptToken = ""
        lastAttemptAt = 0
    }

    fun requireCurrent(session: ProjectAuthContext) {
        if (session.loginCode.isEmpty() || NetworkModule.session().loginCode != session.loginCode ||
            PrefsHelper.loginCode != session.loginCode) throw ProjectAuthException("登录状态已变化，请重新登录")
    }

    suspend fun refreshAccounts(session: ProjectAuthContext = NetworkModule.session()) = refreshMutex.withLock {
        requireCurrent(session)
        val now = System.currentTimeMillis()
        if (lastAttemptToken == session.loginCode && now - lastAttemptAt < 15_000) return@withLock
        lastAttemptToken = session.loginCode
        lastAttemptAt = now
        try {
            val response = NetworkModule.apiService.getUserProjectsSafe(session.fields())
            requireCurrent(session)
            if (response.success && response.data != null) synchronized(this) {
                save(current(session).copy(accounts = projectAccountMap(response.data, session)), session)
                AppLogger.i("项目账户已同步（${response.data.size} 项）")
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { AppLogger.w("项目账户同步失败，保留已有映射") }
    }

    /** 默认账户和同一登录用户已同步的其他项目账户。 */
    fun knownAccounts(session: ProjectAuthContext): List<ProjectAuthContext> {
        requireCurrent(session)
        val accounts = synchronized(this) { current(session).accounts }
        return listOf(session) + accounts.keys.filter { it != session.projectId }.map {
            session.forProject(it, accounts)
        }
    }
}
