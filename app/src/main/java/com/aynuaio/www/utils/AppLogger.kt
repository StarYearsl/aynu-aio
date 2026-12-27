package com.aynuaio.www.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 应用内日志记录器。
 *
 * 解决"没电脑/没 adb 就看不了日志"的问题：
 * - 内存环形缓冲：保留最新 [MAX_MEMORY_LOGS] 条，供界面实时查看
 * - 文件滚动：写入本地文件，超过 [MAX_FILE_SIZE] 自动截断，供导出分享
 * - 自动脱敏：手机号 / password / loginCode / secret 等在写入前打码
 *
 * 全局崩溃堆栈由 [installCrashHandler] 捕获后写入。
 */
object AppLogger {

    private const val TAG = "AynuAio"
    private const val MAX_MEMORY_LOGS = 300
    private const val MAX_FILE_SIZE = 2 * 1024 * 1024L // 2MB
    private const val LOG_FILE_NAME = "aynu_aio_log.txt"
    private const val EXPORT_DIR_NAME = "logs"

    private val memoryLogs = ArrayDeque<String>()
    private val timeFmt = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.getDefault())
    /** 内存、文件、导出清理与写入共用的唯一锁。 */
    private val lock = Any()
    /** 会话代次：注销 clear() 递增后，先前已开始的写入会被丢弃，避免跨过清理写回。 */
    private var session = 0L
    private val exportedUris = LinkedHashSet<String>()

    @Volatile private var logFile: File? = null
    @Volatile private var exportDir: File? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var ready = false

    internal var uriRevokerForTest: ((String) -> Unit)? = null

    fun init(context: Context) {
        if (ready) return
        val app = context.applicationContext
        synchronized(lock) {
            if (ready) return
            appContext = app
            logFile = File(app.filesDir, LOG_FILE_NAME)
            exportDir = File(app.cacheDir, EXPORT_DIR_NAME)
            ready = true
        }
        i("AppLogger 初始化完成")
    }

    fun d(msg: String) = write("D", msg)
    fun i(msg: String) = write("I", msg)
    fun w(msg: String) = write("W", msg)

    fun e(msg: String, tr: Throwable? = null) {
        val full = if (tr != null) "$msg\n${Log.getStackTraceString(tr)}" else msg
        write("E", full)
    }

    private fun write(level: String, msg: String) {
        val startSession = synchronized(lock) { session }
        val line = "${LocalDateTime.now().format(timeFmt)} [$level] ${maskSensitive(msg)}"
        commitLine(line, startSession)
    }

    /** 仅当会话代次仍与开始写入时一致，才把整条日志提交到内存和文件。 */
    internal fun commitLine(line: String, expectedSession: Long): Boolean {
        synchronized(lock) {
            if (expectedSession != session) return false
            memoryLogs.addLast(line)
            while (memoryLogs.size > MAX_MEMORY_LOGS) memoryLogs.removeFirst()
            // 同步打到 logcat（方便有 adb 时看）
            runCatching { Log.println(Log.INFO, TAG, line) }
            appendToFileLocked(line)
            return true
        }
    }

    private fun appendToFileLocked(line: String) {
        val f = logFile ?: return
        runCatching {
            if (f.exists() && f.length() > MAX_FILE_SIZE) {
                val keep = f.readText().takeLast((MAX_FILE_SIZE / 2).toInt())
                f.writeText(keep)
            }
            f.appendText(line + "\n")
        }
    }

    /** 敏感信息脱敏，兼容 form（k=v&）与 JSON（"k":"v"）两种格式，包括被截断的 JSON 字符串 */
    internal fun maskSensitive(s: String): String {
        var r = s
        // 手机号：保留前 3 后 4
        //
        // ⚠️ 前后必须加**数字边界**（`(?<!\d)` / `(?!\d)`）。少了它，任何
        // 「13 开头、后面还有数字」的长串都会被截走 11 位——最典型的就是订单号：
        // `13200000000000000000`（20 位）会被打成 `132****0000000000000`。
        // 那不是脱敏，是把日志里唯一能把订单和账单对上的线索毁掉了：
        // 实测排查结算问题时，日志里的 orderNo 和账单里的 orderNo 因此没法比对。
        r = r.replace(Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")) { m ->
            m.value.take(3) + "****" + m.value.takeLast(4)
        }
        // 敏感字段的值 → ***
        //
        // ⚠️ `code` 前面**必须**加 `(?<![A-Za-z])`。
        //    `QzxyService` 用通用字段名 `code` 传短信验证码（getVerificationCode /
        //    registerAndLogin / updatePhone / forgetPassword 四处），这个词太通用，
        //    不加边界的话 `snCode` / `useCode` 里的 "Code" 也会被吃掉——
        //    设备序列号是排查结算问题时**唯一**能把日志和账单对上的线索，
        //    打码掉等于自断一臂。
        //
        // `useCode`（使用码）单独列出：它是能在物理键盘上开阀的凭证，属于该保护的。
        // `userId` / `accountId` 是账号标识，登录响应体会原样进日志，必须遮。
        val sensitiveKeys =
            "password|passwd|pwd|loginCode|secret|secretKey|apiKey|telPhone|telephone|mobile|smsCode|captcha" +
                "|accessToken|refreshToken|sessionId|sessionid|token|jwt|useCode|userId|accountId" +
                "|cookie|setCookie|set-cookie|idCardNumber|idCard|studentId|userName|realName|studentName" +
                "|(?<![A-Za-z])name|signature|(?<![A-Za-z])sign|authorization|orderInfo|payInfo|(?<![A-Za-z])code"
        r = r.replace(Regex("(?i)Bearer\\s+[^\\s\"',}]+")) { "Bearer ***" }
        // JSON 引号包裹值可能内含转义引号 \" 或 & / = / 空格（如 orderInfo），需整段脱敏；
        // 末尾引号可选，这样响应体在敏感值中间被截断时也能一直遮到日志片段末尾。
        r = r.replace(Regex("(?i)($sensitiveKeys)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"?")) { m ->
            "${m.groupValues[1]}=***"
        }
        // 避免覆盖已脱敏的 "Authorization: Bearer ***" 前缀；未加引号的 form/残缺值遮到换行或分隔符。
        r = r.replace(Regex("(?i)($sensitiveKeys)[\"']?\\s*[:=](?![ \\t]*Bearer\\s+\\*\\*\\*)\\s*[\"']?([^&,\\}\\r\\n]+)")) { m ->
            "${m.groupValues[1]}=***"
        }
        return r
    }

    /** 取内存中的日志（供界面显示） */
    fun getLogs(): List<String> = synchronized(lock) { memoryLogs.toList() }

    /** 导出用的日志文件 */
    fun logFile(): File? = logFile

    /**
     * 文件日志的总行数。
     *
     * 界面显示的是**内存缓冲**（上限 [MAX_MEMORY_LOGS] 条、只含本次运行），
     * 而文件是**累积**的（上限 [MAX_FILE_SIZE]）。两者数量差很多是正常的，
     * 但界面上没有任何说明，很容易让人以为「导出带上了别人的日志」。
     * 所以这个数字要显示在界面上，把差异摆明。
     */
    fun fileLineCount(): Int {
        val f = logFile ?: return 0
        return synchronized(lock) {
            runCatching { f.readLines().size }.getOrDefault(0)
        }
    }

    /**
     * 读文件**末尾** [maxLines] 行——导出优先用这个。
     *
     * ⚠️ 为什么不直接导出整个文件：文件上限 2MB，实测累积几天就有
     * **1.4 万行**，而排查问题基本只看最后几百行。整份导出既慢、又难读，
     * 分享给别人也显得没重点。
     *
     * 读不出来时返回空列表（调用方回退到 [getLogs]）。
     */
    fun tailLines(maxLines: Int): List<String> {
        val f = logFile ?: return emptyList()
        if (maxLines <= 0) return emptyList()
        return synchronized(lock) {
            runCatching {
                val all = f.readLines()
                if (all.size <= maxLines) all else all.takeLast(maxLines)
            }.getOrDefault(emptyList())
        }
    }

    /** 记录通过 FileProvider 导出的 URI，注销时撤销授权。 */
    fun recordExportedUri(uri: String) {
        synchronized(lock) { exportedUris.add(uri) }
    }

    internal fun exportedUriCount(): Int = synchronized(lock) { exportedUris.size }

    internal fun captureSession(): Long = synchronized(lock) { session }

    internal fun configureFilesForTest(log: File?, exports: File?) {
        synchronized(lock) {
            logFile = log
            exportDir = exports
        }
    }

    /** 清空内存、文件日志，并删除应用缓存的导出文件与对应 URI 授权。 */
    fun clear() {
        synchronized(lock) {
            session++
            memoryLogs.clear()
            runCatching { logFile?.delete() }
            clearExportCacheLocked()
        }
    }

    private fun clearExportCacheLocked() {
        exportDir?.let { dir ->
            dir.listFiles()?.forEach { file -> runCatching { file.delete() } }
        }
        if (exportedUris.isEmpty()) return
        val uris = exportedUris.toList()
        exportedUris.clear()
        val revoker = uriRevokerForTest
        val ctx = appContext
        for (raw in uris) {
            runCatching {
                if (revoker != null) {
                    revoker(raw)
                } else {
                    ctx?.revokeUriPermission(Uri.parse(raw), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }

    /**
     * 安装全局未捕获异常处理器：崩溃时先把堆栈写进日志，再交给系统默认处理。
     * 这样用户下次打开 App 就能在日志里看到崩溃原因。
     */
    fun installCrashHandler(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                e("未捕获异常 @ ${thread.name}", throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
