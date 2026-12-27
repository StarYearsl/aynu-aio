package com.aynuaio.www.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 日志脱敏的回归测试。
 *
 * `AppLogger.mask` 是「导出日志不泄密」的**唯一**防线（`NetworkModule` 的
 * Release 拦截器会把响应体前 400 字符原样送进来），所以它的边界必须锁死：
 *
 * 1. 验证码（`QzxyService` 用通用字段名 `code` 传）必须被遮
 * 2. `snCode` / `useCode` 这类**含 Code 但不该遮**的，不能被误伤——
 *    设备序列号是排查结算问题时唯一能把日志和账单对上的线索
 * 3. 账号标识、手机号按既有规则处理
 */
class AppLoggerMaskingTest {

    /**
     * 走真实写入路径（`write()` → `mask()` → 内存缓冲），而不是直接调 private 的 mask。
     * 不 `init(context)`：`logFile` 为 null 时 `appendToFile` 会直接返回，
     * 内存缓冲照常工作，单测里不需要文件系统。
     */
    private fun masked(msg: String): String {
        AppLogger.clear()
        AppLogger.i(msg)
        return AppLogger.getLogs().last()
    }

    @Test
    fun `sms code field is masked`() {
        val line = masked("resp: {\"code\":\"481920\"}")
        assertTrue(line.contains("code=***"))
        assertFalse(line.contains("481920"))
    }

    @Test
    fun `sms code in form body is masked`() {
        val line = masked("req: telephone=19112342082&code=481920&typeId=3")
        assertTrue(line.contains("code=***"))
        assertFalse(line.contains("481920"))
    }

    @Test
    fun `device serial is NOT masked`() {
        val line = masked("open valve snCode=AABBCCDDEEFF")
        assertTrue(line.contains("AABBCCDDEEFF"))
    }

    @Test
    fun `order number is NOT masked`() {
        val line = masked("settle orderNo=13200000000000000000")
        assertTrue(line.contains("13200000000000000000"))
    }

    @Test
    fun `use code IS masked because it can open a valve`() {
        val line = masked("{\"useCode\":\"87654321\"}")
        assertTrue(line.contains("useCode=***"))
        assertFalse(line.contains("87654321"))
    }

    @Test
    fun `account identifiers are masked`() {
        val line = masked("{\"userId\":991234,\"accountId\":556677}")
        assertFalse(line.contains("991234"))
        assertFalse(line.contains("556677"))
    }

    @Test
    fun `password and loginCode are masked`() {
        val line = masked("{\"password\":\"abc123\",\"loginCode\":\"xy7788\"}")
        assertFalse(line.contains("abc123"))
        assertFalse(line.contains("xy7788"))
    }

    /**
     * 手机号出现在 `telephone=` 之类**字段名**后面时，整值替换成 `***`——
     * 字段级规则优先于号码级规则，这是对的：既然知道它是手机号字段，
     * 就没必要再留前 3 后 4。
     */
    @Test
    fun `phone inside a known field is fully masked`() {
        val line = masked("telephone=19112342082")
        assertTrue(line.contains("telephone=***"))
        assertFalse(line.contains("19112342082"))
    }

    /** 裸手机号（不在已知字段名后）才走「保留前 3 后 4」 */
    @Test
    fun `bare phone keeps first three and last four`() {
        val line = masked("用户手机号 19112342082 已登录")
        assertTrue(line.contains("191****2082"))
        assertFalse(line.contains("19112342082"))
    }

    @Test
    fun `ujing bearer token captcha and mobile are masked`() {
        val line = masked("Authorization: Bearer eyJhbGciOi.abc.def {\"mobile\":\"13800138000\",\"captcha\":\"654321\",\"token\":\"jwt_secret\"}")
        assertTrue(line.contains("Bearer ***"))
        assertTrue(line.contains("mobile=***"))
        assertTrue(line.contains("captcha=***"))
        assertTrue(line.contains("token=***"))
        assertFalse(line.contains("eyJhbGciOi"))
        assertFalse(line.contains("13800138000"))
        assertFalse(line.contains("654321"))
        assertFalse(line.contains("jwt_secret"))
    }

    @Test
    fun `payment and signature fields including ampersand orderInfo are masked`() {
        val line = masked(
            "{\"orderInfo\":\"app_id=2021&biz_content=secret_biz&sign=rsa_sig_123\"," +
                "\"payInfo\":\"alipays://pay?a=1&b=2\",\"signature\":\"hmac_val\",\"sign\":\"s99\"," +
                "\"authorization\":\"Basic dXNlcjpwYXNz\",\"assign\":\"keep_me\"}"
        )
        assertTrue(line.contains("orderInfo=***"))
        assertTrue(line.contains("payInfo=***"))
        assertTrue(line.contains("signature=***"))
        assertTrue(line.contains("sign=***"))
        assertTrue(line.contains("authorization=***"))
        assertTrue(line.contains("keep_me"))
        assertFalse(line.contains("secret_biz"))
        assertFalse(line.contains("rsa_sig_123"))
        assertFalse(line.contains("alipays://pay"))
        assertFalse(line.contains("hmac_val"))
        assertFalse(line.contains("s99"))
        assertFalse(line.contains("dXNlcjpwYXNz"))
    }

    @Test
    fun `real name and student id are masked without breaking storeName or projectName`() {
        val line = masked(
            "{\"name\":\"张三\",\"idCardNumber\":\"2023123456\",\"storeName\":\"东区2号楼\",\"projectName\":\"安阳师范学院\",\"workModelName\":\"标准洗\"}"
        )
        assertTrue(line.contains("name=***"))
        assertTrue(line.contains("idCardNumber=***"))
        assertFalse(line.contains("张三"))
        assertFalse(line.contains("2023123456"))
        assertTrue(line.contains("东区2号楼"))
        assertTrue(line.contains("安阳师范学院"))
        assertTrue(line.contains("标准洗"))
    }

    @Test
    fun `escaped quotes inside json sensitive values and base64 bearer tokens are fully masked`() {
        val line = masked(
            "Authorization: Bearer abc+def/ghi=jkl~mno {\"orderInfo\":\"biz_content=\\\"secret_part\\\"&sign=rsa_tail_999\"}"
        )
        assertTrue(line.contains("Bearer ***"))
        assertTrue(line.contains("orderInfo=***"))
        assertFalse(line.contains("abc+def"))
        assertFalse(line.contains("jkl~mno"))
        assertFalse(line.contains("secret_part"))
        assertFalse(line.contains("rsa_tail_999"))
    }

    @Test
    fun `truncated json sensitive value without closing quote is fully masked`() {
        val line = masked("resp: {\"cookie\":\"session=abc def&token=secret_tail_123")
        assertTrue(line.contains("cookie=***"))
        assertFalse(line.contains("session=abc"))
        assertFalse(line.contains("abc def"))
        assertFalse(line.contains("secret_tail_123"))
    }

    @Test
    fun `pwd passwd and cookie form fields and values with spaces are masked`() {
        val line = masked("pwd=first_secret&passwd=second_secret&cookie=third_secret")
        assertTrue(line.contains("pwd=***"))
        assertTrue(line.contains("passwd=***"))
        assertTrue(line.contains("cookie=***"))
        assertFalse(line.contains("first_secret"))
        assertFalse(line.contains("second_secret"))
        assertFalse(line.contains("third_secret"))

        val spaced = masked("token=abc def secret_suffix")
        assertTrue(spaced.contains("token=***"))
        assertFalse(spaced.contains("abc def"))
        assertFalse(spaced.contains("secret_suffix"))
    }

    @Test
    fun `truncated json long orderInfo with ampersand does not leak suffix`() {
        val line = masked("resp: {\"orderInfo\":\"app_id=2021&biz_content=secret_biz&sign=rsa_sig_999")
        assertTrue(line.contains("orderInfo=***"))
        assertFalse(line.contains("secret_biz"))
        assertFalse(line.contains("rsa_sig_999"))
    }

    @Test
    fun `write started before clear cannot commit into next session`() {
        val staleSession = AppLogger.captureSession()
        AppLogger.clear()
        assertFalse(AppLogger.commitLine("stale line", staleSession))
        assertTrue(AppLogger.getLogs().isEmpty())
        val currentSession = AppLogger.captureSession()
        assertTrue(AppLogger.commitLine("current line", currentSession))
        assertEquals(listOf("current line"), AppLogger.getLogs())
        AppLogger.clear()
    }

    @Test
    fun `clear removes log file export cache and revokes exported uris`() {
        AppLogger.clear()
        val root = Files.createTempDirectory("applogger-test").toFile()
        val log = File(root, "aynu_aio_log.txt")
        val exportDir = File(root, "logs").apply { mkdirs() }
        val exported = File(exportDir, "export.txt").apply { writeText("log") }
        AppLogger.configureFilesForTest(log, exportDir)
        try {
            AppLogger.i("hello")
            assertTrue(log.exists())
            AppLogger.recordExportedUri("content://com.aynuaio.www.fileprovider/logs/a.txt")
            val revoked = mutableListOf<String>()
            AppLogger.uriRevokerForTest = { revoked.add(it) }

            AppLogger.clear()

            assertFalse(log.exists())
            assertFalse(exported.exists())
            assertEquals(listOf("content://com.aynuaio.www.fileprovider/logs/a.txt"), revoked)
            assertEquals(0, AppLogger.exportedUriCount())
        } finally {
            AppLogger.uriRevokerForTest = null
            AppLogger.configureFilesForTest(null, null)
            root.deleteRecursively()
        }
    }
}
