# 取件身份码集成交付记录

- **分支**：`feat/pickup-identity-codes`（基于 `main` 的 `aa70f8e`；未合并、未推送、未发布）
- **日期**：2026-12-27
- **范围**：在现有 `com.aynuaio.www` 应用内新增「其他」页取件身份码区域；不改包名、不改签名、不升级无关依赖。
- **未做**：没有发布 Release、没有推送远端、没有真机/模拟器现场验证（当前机器无可用 AVD/设备）。

## 1. 界面与交互

- `FloatingPillNavBar` 第 3 项（第 3 个位置、原 `Zap` 图标不变）由「电费」改为「其他」，底栏固定 4 项；`showElectricity` 不再隐藏该入口。
- `MainActivity` 的 tab 3 始终可用；关闭电费开关只隐藏「其他」页里的电费/教务模块，不再把 tab 3 重定向到洗衣页，其他页面不依赖电费可用性。设置项文案同步为「展示电费」。
- 「其他」页 = 电费模块（受开关控制）在上 + 取件码区域在下。
- 电费卡片内「近七天用电（度）」折线图默认折叠，点击标题行展开/折叠（`ChevronDown/Up`）。
- 取件码区域为单张平台卡片 + 底部胶囊切换（仿 `FloatingPillNavBar` 的滑块/强调色动画）：`拼多多`、`淘宝`；首次默认拼多多，选择通过 `PrefsHelper.pickupPlatform` 记忆；同屏只渲染当前平台内容。卡片文案保持简洁。

## 2. 实现路线

### 2.1 淘宝 / 菜鸟：独立实现 IdentityCodeTest v1.2 路线 2（不复制 GPL 代码）

- 登录：`TaobaoLoginWebView` 打开 `https://login.m.taobao.com/login.htm`，用户只在官方页面操作；仅放行 HTTPS 的淘宝/菜鸟/天猫/支付宝域及 `pass.fliggy.com`、`pass.alitrip.com`，首方 HTTP 升级 HTTPS，危险 scheme/未知域/用户信息伪装/非标准端口/下载均阻止；SSL 错误直接 `cancel()`；无 JS Bridge、无文件访问、禁止混合内容。
- 取码：`TaobaoIdentityProvider` 独立实现 `mtop.cainiao.nbpickup.identity.code.mini.app` v1.0 H5 GET（`{"appName":"TAOBAO","positionName":"GUOGUO"}`），从本应用 WebView 的 `h5api.m.taobao.com` Cookie 构造请求并按原型仅执行一次「token 真正变化」的会话重试。
- 校验：只在 HTTP 200 + `ret` 为 `SUCCESS` + `identityCode` 严格匹配 `^CS10[A-Za-z0-9]{16}$`（`CS10` + 16 位 = 20 位，与原型 `CS` + 18 位总长一致）+ `expireTime` 合法未过期时展示；`CS80`/`CS20`/旧 18 位假设等明确报「格式不受支持」；`mobileExists=false` 报需绑定手机号。
- 有效期：沿用原型 `cnExpiry` 语义（秒 1..3600、毫秒 3601..3600000、Unix 秒/毫秒时间戳、上限当前时间 +30 分钟、已过期返回 0）；每秒倒计时，到期/后台恢复后立即隐藏，失败清空旧码。
- 条码：复用 ZXing `Code128Writer` 直接编码服务器原始 CS10，白底黑条、ZXing 自带静区、整数像素缩放到画布，不重编码、不圆角化；放大弹窗全屏白底黑条，临时将弹窗窗口亮度置 1f，退出/切页/进入后台立即恢复 `BRIGHTNESS_OVERRIDE_NONE`（不修改系统亮度），弹窗窗口同样 `FLAG_SECURE`。

### 2.2 拼多多：HandyCode v0.8.8 官方扫码 + 同一官方 WebView 身份码页

- 入口固定为 `https://m.pinduoduo.net/mdkd/package?tab=ID_CODE`（仅 `m.pinduoduo.net` HTTPS 主框架），与登录页 `https://m.pinduoduo.net/login.html` 共用同一个 WebView 会话/站点上下文，不使用 `mobile.yangkeduo.com`。
- 扫码：改编自 HandyCode v0.8.8 的 `pdd-qr-login.js`，通过官方登录页自身 React store 解锁官方二维码登录入口并驱动官方弹窗；**不自动存图**，仅当用户点击官方弹窗内「保存二维码并打开拼多多扫一扫」时，将一次性 PNG 交给原生层临时存入相册 `Pictures/AynuAio`，随后通过固定包名 `com.xunmeng.pinduoduo` + 精确官方 deep link 打开官方扫一扫；返回本 App、出码、退出、切平台或 5 分钟后删除临时图。API 26–28 才申请 `WRITE_EXTERNAL_STORAGE`（`maxSdkVersion=28`），拒绝权限时保留官方 App 降级。
- 官方登录页返回时序：从官方 App 返回时，若当前仍在官方登录页/验证页，**保留同一个 WebView 文档**，只执行 `onResume` + 官方扫码脚本 `onResume()` + 重新注入只读观察脚本，不重载入口；仅当官方页面自己的 ticket 请求成功（只用布尔值信号，观察脚本不修改/不重放任何请求、不读取 Cookie/令牌）或官方页面自行跳转首页时，才进入身份码入口一次。该修复对应用户反馈的“扫了码之后登录跳转一下又回登录页了”。
- 出码：只加载官方页面；`pdd-same-origin.js`（HandyCode 改编）把官方页面发往 `https://api.pinduoduo.com/api/...` 的请求交给官方同源 `/proxy/api/...`，并保留官方刷新回调挂钩；`pdd-layout.js`/`pdd-section-refresh.js`/`pickup-motion.js`（HandyCode 原样复用）投影官方条码图片或二维码；原生层只读取「官方条码是否可见」的布尔值，不读取/复制/保存码值、Cookie 或令牌；`pdd-qr-verify.js` 的二次验证 ticket/anti-content 重放未迁移；`pdd-auth-observer.js` 仅观察官方页面自身 UI/ticket 完成布尔状态，不读取/不发送/不重放任何凭据或验证请求。
- 防循环：首页 `/`、`/index.html` 每次登录周期最多自动回跳入口一次；二次回跳停止并提示重试/官方 App；不注入短信/密码自动登录；二次验证停留在官方页面由用户操作。失败提示按阶段脱敏（官方登录页/官方验证页/官方身份码页/官方跳转/登录二维码），不包含 URL 参数、Cookie、令牌或码值。
- 降级：卡片底部始终提供「官方 App 身份码」按钮（固定包名、仅精确官方 deep link、仅用户点击触发），失败时回退启动官方 App 并提示手动进入；未安装则 toast 提示。若页面/脚本结构变化或 12 秒内未出现官方条码，进入明确失败态并提供「重试」与官方 App 入口。
- 刷新/退出：卡片底部「刷新」优先点击官方页面自身刷新控件（官方回调），失败则回退重载官方入口；「退出登录」使用 AndroidX WebKit `WebStorageCompat.deleteBrowsingDataForSite` 只清 `pinduoduo.net`/`pinduoduo.com`/`yangkeduo.com`，不调用全局 `removeAllCookies()`。

### 2.3 生命周期、请求隔离、安全与隐私

- `PickupIdentityController` 按平台维护独立状态与 `sessionGeneration`/`requestSeq`：淘宝单飞、3 秒限频、退出/重新登录取消在途请求并作废旧结果；拼多多每次重建 WebView 递增 `generation`，旧回调直接丢弃。
- `OtherScreen` 观察生命周期：进入后台暂停 WebView（`onPause` + 暂停页面投影轮询 + 停止可见性轮询 + flush Cookie），停止淘宝倒计时/取消在途请求；回到前台淘宝按需刷新一次，拼多多重载官方入口一次（含从官方 App 返回的恢复流程）；只有已出码且未过期才保持展示，不持久化任何码值或截图。
- 「其他」页在前台时 Activity 加 `FLAG_SECURE` 防截图/最近任务预览；淘宝登录弹窗与放大弹窗各自窗口再加 `FLAG_SECURE`。
- 不启用 WebView 调试、不注册 JS Bridge；拼多多 WebView 拒绝所有权限请求（定位/相机等），吞掉页面 console，不写入日志。
- 日志脱敏：新增日志仅记录 `platform/stage/http/ret(白名单)/elapsed/session` 六项布尔/枚举信息，不记录 URL 参数、Cookie、账号、码值或原始响应；`pdd-qr-login.js`/`pdd-same-origin.js` 不读取令牌，原生拼多多层不读取 Cookie 值。

## 3. 修改/新增文件清单

修改：
- `gradle/libs.versions.toml`、`app/build.gradle.kts`：仅新增 `androidx.webkit:webkit:1.13.0`。
- `app/src/main/AndroidManifest.xml`：`<queries>` 增加 `com.xunmeng.pinduoduo`；新增仅 API≤28 生效的 `WRITE_EXTERNAL_STORAGE`。
- `app/src/main/java/com/aynuaio/www/MainActivity.kt`：tab 3 常驻并改为「其他」页，不依赖电费开关。
- `app/src/main/java/com/aynuaio/www/ui/FloatingPillNavBar.kt`：电费→其他、固定四栏、图标位置不变。
- `app/src/main/java/com/aynuaio/www/ui/ElectricityScreen.kt`：抽为 `ElectricitySection` 嵌入「其他」页；近七天折线图默认折叠可展开。
- `app/src/main/java/com/aynuaio/www/ui/UserSettingsCards.kt`、`ui/UserScreen.kt`、`ui/theme/Theme.kt`：相关文案/注释同步。
- `app/src/main/java/com/aynuaio/www/ui/MainViewModel.kt`：持有并清理取件身份码控制器。
- `app/src/main/java/com/aynuaio/www/utils/PrefsHelper.kt`：新增非敏感的 `pickupPlatform` 记忆项（默认 `pdd`）。

新增：
- `app/src/main/java/com/aynuaio/www/ui/OtherScreen.kt`
- `app/src/main/java/com/aynuaio/www/ui/PickupIdentitySection.kt`
- `app/src/main/java/com/aynuaio/www/pickup/IdentityCodePolicy.kt`
- `app/src/main/java/com/aynuaio/www/pickup/IdentityUrlPolicy.kt`
- `app/src/main/java/com/aynuaio/www/pickup/PickupIdentityPolicy.kt`
- `app/src/main/java/com/aynuaio/www/pickup/TaobaoIdentityProvider.kt`
- `app/src/main/java/com/aynuaio/www/pickup/TaobaoLoginWebView.kt`
- `app/src/main/java/com/aynuaio/www/pickup/PickupIdentityController.kt`
- `app/src/main/java/com/aynuaio/www/pickup/PddIdentityWebView.kt`
- `app/src/main/java/com/aynuaio/www/pickup/PddQrTempStore.kt`
- `app/src/main/java/com/aynuaio/www/pickup/PddBundleAdapter.java`
- `app/src/main/java/com/aynuaio/www/pickup/SiteDataCleaner.kt`
- `app/src/main/assets/pickup/pdd-layout.js`、`pdd-section-refresh.js`、`pickup-motion.js`（HandyCode v0.8.8 原样，MIT）
- `app/src/main/assets/pickup/pdd-qr-login.js`、`pdd-same-origin.js`（HandyCode v0.8.8 改编，MIT，文件头说明改动）
- `app/src/main/assets/pickup/pdd-auth-observer.js`（本仓库新增：只读观察官方登录页/验证页自身 ticket 成功布尔状态，不读取/发送/重放请求）
- `app/src/main/java/com/aynuaio/www/pickup/PddAuthRecoveryPolicy.kt`（返回前台/跳转/失败阶段脱敏策略）
- `app/src/main/assets/licenses/HandyCode-LICENSE.txt`、`Apache-2.0.txt`
- `licenses/HandyCode-LICENSE.txt`、`Apache-2.0.txt`
- `app/src/test/java/com/aynuaio/www/pickup/` 下 7 个测试类（35 个新用例）
- `THIRD_PARTY_NOTICES.md`、`docs/pickup-identity-delivery.md`

## 4. 构建与测试证据（2026-12-27，本机）

```text
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease --console=plain
BUILD SUCCESSFUL
```

- **全量 JVM 单元测试**：`183 tests, 0 failures, 0 errors`（结果 XML：`app/build/test-results/testDebugUnitTest/`）。其中新增 `/pickup` 测试 35 项：
  - `IdentityCodePolicyTest` 6 项：严格 CS10（`CS10` + 16 位 = 20 位，与原型 `CS`+18 位一致；旧 18 位假设被拒绝）、秒/毫秒/Unix 时间戳到期解析与上限、过期/未知值拒绝、ret 白名单、倒计时格式、日志脱敏。
  - `IdentityUrlPolicyTest` 6 项：淘宝登录域/HTTP 升级/危险 scheme/伪造域/用户信息；拼多多仅精确 `m.pinduoduo.net` HTTPS；官方 deep link 精确匹配；仅拦截官方公开 CDN 路径；safeLocation 只保留协议+主机；两平台退出站点互不交叉。
  - `TaobaoIdentityProviderTest` 9 项：合成 20 位 CS10 fixture 验证路线 2 请求 URL/签名/请求头/Cookie、token 变化才单次重试、无 Cookie 不发网络请求、CS80/CS20/旧 18 位/21 位明确拒绝且拒绝结果与日志不记录码值、缺期限/过期/未绑手机号、验证/风控/5xx/网络/畸形响应分类、Cookie 解析与 MD5。
  - `PickupIdentityPolicyTest` 5 项：仅 READY+未过期+20 位 CS10 可展示、到期边界隐藏、刷新单飞/前台/3 秒限频、放大亮度仅在前台提升/后台恢复、首次默认拼多多与记忆解析。
  - `Code128RoundTripTest` 1 项：合成 20 位 CS10 经 ZXing Code128 编码带静区并可被 ZXing 解码回原文。
  - `PddBundleAdapterTest` 1 项：合成官方组件锚点可局部适配；锚点歧义/变化/已适配/无关 chunk 时 fail-closed。
  - `PddAuthRecoverySequenceTest` 7 项：合成状态序列回归——复现 `WAITING_CONFIRMATION → QR_TEMP_SAVED → 11/13s → LOADING_IDENTITY → 655/735ms → NEED_LOGIN` 旧时序并断言返回前台保持登录页、不重载入口、不回到 NEED_LOGIN；官方 ticket 成功仅进入身份页一次；验证页返回不重载；首页跳转最多一次且二次停止不成环；失败提示按阶段脱敏不含 URL 参数/令牌/码值。
- **JS 语法检查**：`node --check` 通过全部 6 个 `app/src/main/assets/pickup/*.js`。
- **可安装测试 APK（第 2 版，含两项真机修复，同一签名、不同文件名）**：
  - 路径：`app/build/aynu-aio-26.12.31-pickup-identity-test-r2.apk`（旧 `...-test.apk` 已被本版取代）
  - 原始构建产物：`app/build/outputs/apk/release/app-release.apk`
  - 包名 `com.aynuaio.www`，`versionCode=261231`，`versionName=26.12.31`，minSdk 26 / targetSdk 36，大小 2,231,779 字节
  - SHA-256：`8A88372BC5C0CC1550E21ECA98125F7074C057D1F183CC1AAD5AAD5F1DAA8115`
  - 签名：APK Signature Scheme v2 验证通过，证书 DN `CN=AYNU, OU=Dev, O=AYNU, L=Anyang, ST=Henan, C=CN`，证书 SHA-256 `7be933a56d7df985add3796b2d9289336a7c48ad8cac7ba72581e6dc606817d8`，与已有 `app/build/check-261231.apk` 相同（同包名/同证书，可覆盖安装）。
- **说明**：本机 `PATH` 中存在一个带引号的异常项，Gradle Test Executor 启动测试 JVM 时会被 `java.library.path` 参数影响；测试运行前在命令行清理了该环境项（未修改仓库或系统配置）。本机无 emulator 可执行文件、无 system image、`adb devices` 为空，因此未运行 UI 自动化/WebView 真机/模拟器验收。

## 5. 真机待验收清单（必须由本人在真机执行）

1. 淘宝首次登录：官方页面完成登录 → 点击「完成登录」→ 路线 2 得到 CS10 → 条码可被扫码器解出与屏幕显示码一致。
2. 淘宝续期：验证 `expireTime` 对应剩余有效期、过期即隐藏；刷新拿到新码；接口失败不保留旧码为“有效”。
3. 拼多多扫码：点击官方登录页的扫码登录 → 保存二维码并打开拼多多扫一扫 → 官方 App 本人确认（含二次验证场景）→ 返回本 App 显示真实官方身份码。
4. 拼多多双端共存：登录前后官方 App 可正常浏览个人页；切回本 App 可刷新；跨至少一次码有效期与 App 重启再次验证。
5. 拼多多二次验证/扫码失败/拒绝/超时：官方验证页正常呈现；可退出或点「重试」，无无限跳转/重复登录；可改用「官方 App 身份码」。
6. 离线/弱网/服务器异常：错误提示明确；不泄露敏感信息；不自动轰炸请求；不展示失效码。
7. 单平台退出/切换：淘宝退出仅清淘宝/菜鸟/相关登录域，拼多多可继续用；拼多多退出仅清拼多多域，淘宝与现有业务可继续用；旧异步结果不复活。若系统 WebView 不支持单站点删除，应出现“不支持单站点退出，未清除登录态”提示而不是全局清除。
8. 生命周期：后台无自动刷新；旋转/进程重建不展示持久化旧码；从后台恢复刷新一次；放大弹窗切页/返回/进后台后亮度恢复、系统亮度不被修改。
9. HTTPS/来源/日志：伪造域/恶意跳转/无效证书被拒；运行日志与导出日志不含 Cookie、账号、码值或二维码。
10. 驿站现场：本人分别用两平台当前身份码真实过闸并识别到自己的包裹（最终验收）。
11. 建议覆盖 Android 37 真机与项目最低 Android 8.0（API 26，尤其 API 26–28 的相册临时二维码权限流程）。

## 6. 异常时的恢复步骤

- **拼多多官方页面/接口变化或扫码入口不可用**：本功能停止自动尝试并显示失败文案/重试；直接点「官方 App 身份码」由官方 App 完成取件码展示，不影响淘宝及校园 App 功能。
- **拼多多二次验证后页面未自动返回**：留在官方验证页由用户完成；若仍停留，点卡片底部「重试」重新加载官方入口一次，或退出登录后重新扫码；不进行 ticket/anti-content 重放。
- **拼多多登录二维码残留**：本功能在返回 App、成功出码、退出登录、切换平台或 5 分钟后自动删除 `Pictures/AynuAio/aynu_pickup_qr_*.png`；若进程被强杀导致残留，请在系统相册/文件管理手动删除。
- **单站点退出失败或不支持**：提示“不支持单站点退出，未清除登录态”时不调用全局清除；更新 Android System WebView/Chrome 后重试，或使用对应官方 App 内退出。
- **淘宝登录/验证失败**：按提示回到淘宝官方登录页由用户完成验证/绑定手机号；不要在非官方页面输入凭据；网络错误/服务不可用时稍后点「刷新」。
- **WebView 渲染进程崩溃**：自动重建并回到官方入口；仍失败时点「重试」，或使用官方 App 身份码按钮。

## 7. 已知限制

- 未使用独立浏览器 Profile：淘宝与拼多多共享应用进程的系统 WebView 数据存储，但依赖不同源隔离；单平台退出使用 AndroidX WebKit 按站点删除（不支持时明确拒绝，不全局清理）。应用目前无其他 WebView 业务。
- 拼多多方案依赖官方页面当前 DOM/脚本结构及 `m.pinduoduo.net` 页面自身流程；上游改版时可能失败并降级到官方 App。本 App 不提取、不重编码、不缓存拼多多码值，也不凭空设置倒计时（由仍在运行的官方页面管理有效期）。
- 拼多多临时二维码保存到相册属于受控的短暂外部暴露（需用户点击触发，用于官方 App 相册识别）；完成后尽力删除，但无法阻止用户在删除前自行保留。
- 淘宝仅验收严格 CS10；长度按原型保持 20 位（`CS10` + 16 位）；若平台返回其他格式（含 CS80/CS20/18 位）会明确报不支持，不会回退到未验证路线或离线生成。
- 淘宝不启用后台/定时自动续期；只有进入前台/重新进入平台时按需获取一次，或用户手动刷新；失败即停止自动尝试并提示。
- 未进行真实账号在线接口/授权/双端共存/驿站扫码验证；离线测试全部使用合成 fixture，不代表线上平台当前行为。

## 8. 真机反馈修复记录（第 2 版 r2）

### 8.1 淘宝 `UNSUPPORTED_FORMAT http=200 ret=SUCCESS`（16:02:03 / 16:02:14）

- **现象**：路线 2 已返回 HTTP 200 和 `ret=SUCCESS`，但本机判定 `UNSUPPORTED_FORMAT`，不显示条码。
- **根因证据**：
  - 附件 `IdentityCodeTest-v1.2-source.zip` 的 `CodePolicy.java`：`s.matches("CS[A-Za-z0-9]{18}") && !s.startsWith("CS20")`，即 `CS` + 18 位 = **总长 20 位**。
  - 首版实现错误地把前缀 `CS10` 以外的长度写成 14：`^CS10[A-Za-z0-9]{14}$`，只接受总长 18 位，导致所有真实的 20 位 `CS10...` 码在通过 HTTP/SUCCESS 校验后被判格式不支持；首版测试 fixture 也用了错误的 18 位合成码。
- **修复**：`IdentityCodePolicy.TAOBAO_CS10` 改为 `^CS10[A-Za-z0-9]{16}$`（`CS10` + 16 位 = 20 位），仍保持严格 CS10、`expireTime` 语义与上限校验、ZXing 原始码 Code128 绘制。
- **测试修正**：合成 20 位成功样本 `CS101234567890ABCDEF`（路由 2 与条码回环）、拒绝旧 18 位假设、CS80/CS20/19/21 位/非法字符；失败分支仅按 `UNSUPPORTED_FORMAT` 等分类记录并断言失败结果与脱敏日志不包含被拒码值。
- **待真机验证**：重新安装 r2 后重试淘宝登录/取码，应得到 `READY` 并显示 20 位 CS10 的 Code128；实际条码可扫性、有效期倒计时与驿站过闸仍需现场确认。

### 8.2 拼多多扫码后“登录跳转一下又回登录页”

- **真机脱敏时序**：`WAITING_CONFIRMATION → QR_TEMP_SAVED → 11/13 秒后 LOADING_IDENTITY → 735/655ms 后 NEED_LOGIN`。
- **根因证据**：
  - 首版 `PickupIdentitySection` 在从官方 App 返回前台（`active` 恢复）时无条件调用 `PddIdentityWebView.onForegroundResumed(forceEntryReload = true)`，该函数立即执行 `reloadEntry()`：先上报 `LOADING_IDENTITY`，再 `loadUrl(ENTRY)`。
  - 此时官方 App 的扫码确认/官方登录页自身的 ticket 回调尚未完成（或正在完成），ENTRY 没有有效登录态便被官方 302 回 `login.html`，约 0.65–0.74 秒后触发 `onPageStarted(login)` → `NEED_LOGIN`。这与两次真机时序（11/13s 后 LOADING_IDENTITY，655/735ms 后 NEED_LOGIN）吻合，即“过早重载”打断了同 WebView 的官方登录流程。
  - 对比固定版 HandyCode v0.8.8 `PddPage.resumePage(active)`：返回前台**不调用 `loadUrl(ENTRY)`**，只执行 `web.onResume()`、在登录页调用 `HandyPddQrLogin.onResume()`、并恢复登录完成检测（其实现用 350ms Cookie 监测；`PddPage` 只在确认登录态变化后才 `loadUrl(ENTRY)`）。
- **修复（遵守原安全约束）**：
  - 新增 `PddAuthRecoveryPolicy`：在官方登录页/验证页返回前台只 `KEEP_AUTH_PAGE`——保留同一 WebView 文档，`onResume` + 注入/调用 `AynuPddQrLogin.onResume()` + 重新注入只读观察脚本；只有在身份码页才 `RECHECK_IDENTITY`，仅空白/错误页才重载入口；后台期间待处理的登录后跳转延迟到前台再执行。
  - 新增只读 `pdd-auth-observer.js`：只监听官方页面自己的 `.success-area` 与官方 `sigerus/auth/ticket` XHR/fetch 完成状态（布尔值）；**不读取 Cookie/令牌、不修改/不发送/不重放任何请求**。仅在官方 ticket 成功信号后导航到 ENTRY 一次（或官方页面自行跳 `home` 时按一次性守卫回跳 ENTRY）；重复/过期页面信号忽略，首页二次跳转停止并提示而不成环。
  - 拼多多登录/验证页仍停留官方页面；二次验证不迁移 `pdd-qr-verify.js` 的 ticket 重放/anti-content 兜底。未新增原生 Cookie 读取。
  - 失败提示改为简洁阶段化脱敏文案（官方登录页/官方验证页/官方身份码页/官方跳转/登录二维码），不含 URL 参数、Cookie、令牌或码值。
- **合成回归**：`PddAuthRecoverySequenceTest`（7 项）覆盖旧时序复现、返回前台保持登录页、无 ticket 不跳转、ticket 成功仅进入一次、验证页返回、首页跳转一次性守卫、失败阶段脱敏。
- **待真机验证**：r2 上重新扫码并在官方 App 确认后返回，本 App 应停留在官方登录页等待完成（不立即重载），官方 ticket 完成后只进入官方身份码页一次；需复验二次验证、双端共存、码刷新及驿站过闸。
