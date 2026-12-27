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
- `OtherScreen` 观察生命周期：进入后台暂停 WebView（`onPause` + 暂停页面投影轮询 + 停止可见性轮询 + flush Cookie），停止淘宝倒计时/取消在途请求；回到前台淘宝按需刷新一次，拼多多在官方登录/验证页保留同一文档并只执行官方 `onResume`/只读观察（身份码页只重查可见性，见第 8 节）；只有已出码且未过期才保持展示，不持久化任何码值或截图。
- 前台截屏按用户新要求放开：取件码功能不再对「其他」页、两平台登录/验证页、条码放大弹窗或拼多多全屏层设置 `FLAG_SECURE`；仅在 Android 13+（API 33+）停留「其他」页时调用 `Activity.setRecentsScreenshotEnabled(false)` 关闭最近任务截图预览，离开时恢复 `true`，不改变其他页面/业务的安全策略。API 26–32 无系统级“仅隐藏最近任务预览”的公开接口，因此这些版本不做最近任务预览保护（限制见第 9 节）。
- 拼多多全屏（r3/r4）：`PddFullscreenHost` 通过原生覆盖层复用并转移同一个 `PddIdentityWebView` 实例（不重建、不 `loadUrl`、不丢失验证页输入/弹窗），顶部使用与淘宝登录/条码放大共用的 Compose `PickupFullscreenTopBar`（52dp），按系统栏与输入法 insets 留白并随键盘缩放，网页在全屏 WebView 内正常滚动；未登录卡片不露网页，点「扫码登录」直接全屏并由官方页面自身弹窗出码；验证页自动全屏，出码后自动回卡片，卡片保留「全屏/放大」手动入口，顶部返回/系统返回可收起并重开同一文档。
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
- `app/src/main/assets/pickup/pdd-card-isolation.js`（r5 Route B：只隔离/显示官方 WebView 内条码元素并实时测量高度；不读取码值/凭据、不落盘/日志/导出）
- `tools/pdd-card-isolation.test.mjs`（r5 合成 DOM 回归脚本，需开发环境 `linkedom`，不随 APK 打包）
- `app/src/main/java/com/aynuaio/www/pickup/PddAuthRecoveryPolicy.kt`（返回前台/跳转/失败阶段脱敏策略）
- `app/src/main/java/com/aynuaio/www/pickup/PddPresentationPolicy.kt`、`PddFullscreenHost.kt`（r3/r4：全屏呈现规则与复用同一 WebView 的原生全屏宿主）
- `app/src/main/java/com/aynuaio/www/pickup/PickupRecoveryPolicy.kt`（r4 验收修复：曾出码提示的自动恢复/失效清理规则）
- `app/src/main/java/com/aynuaio/www/ui/PickupSharedComponents.kt`（r4：淘宝/拼多多共用的 Compose 原生卡片状态行、加载行、操作栏与全屏返回栏）
- `app/src/main/assets/licenses/HandyCode-LICENSE.txt`、`Apache-2.0.txt`
- `licenses/HandyCode-LICENSE.txt`、`Apache-2.0.txt`
- `app/src/test/java/com/aynuaio/www/pickup/` 下 9 个测试类（54 个新用例）
- `THIRD_PARTY_NOTICES.md`、`docs/pickup-identity-delivery.md`

## 4. 构建与测试证据（2026-12-27，本机）

```text
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease --console=plain
BUILD SUCCESSFUL
```

- **全量 JVM 单元测试**：`202 tests, 0 failures, 0 errors`（结果 XML：`app/build/test-results/testDebugUnitTest/`）。其中新增 `/pickup` 测试 54 项：
  - `IdentityCodePolicyTest` 6 项：严格 CS10（`CS10` + 16 位 = 20 位，与原型 `CS`+18 位一致；旧 18 位假设被拒绝）、秒/毫秒/Unix 时间戳到期解析与上限、过期/未知值拒绝、ret 白名单、倒计时格式、日志脱敏。
  - `IdentityUrlPolicyTest` 6 项：淘宝登录域/HTTP 升级/危险 scheme/伪造域/用户信息；拼多多仅精确 `m.pinduoduo.net` HTTPS；官方 deep link 精确匹配；仅拦截官方公开 CDN 路径；safeLocation 只保留协议+主机；两平台退出站点互不交叉。
  - `TaobaoIdentityProviderTest` 9 项：合成 20 位 CS10 fixture 验证路线 2 请求 URL/签名/请求头/Cookie、token 变化才单次重试、无 Cookie 不发网络请求、CS80/CS20/旧 18 位/21 位明确拒绝且拒绝结果与日志不记录码值、缺期限/过期/未绑手机号、验证/风控/5xx/网络/畸形响应分类、Cookie 解析与 MD5。
  - `PickupIdentityPolicyTest` 5 项：仅 READY+未过期+20 位 CS10 可展示、到期边界隐藏、刷新单飞/前台/3 秒限频、放大亮度仅在前台提升/后台恢复、首次默认拼多多与记忆解析。
  - `Code128RoundTripTest` 1 项：合成 20 位 CS10 经 ZXing Code128 编码带静区并可被 ZXing 解码回原文。
  - `PddBundleAdapterTest` 1 项：合成官方组件锚点可局部适配；锚点歧义/变化/已适配/无关 chunk 时 fail-closed。
  - `PddAuthRecoverySequenceTest` 7 项：合成状态序列回归——复现 `WAITING_CONFIRMATION → QR_TEMP_SAVED → 11/13s → LOADING_IDENTITY → 655/735ms → NEED_LOGIN` 旧时序并断言返回前台保持登录页、不重载入口、不回到 NEED_LOGIN；官方 ticket 成功仅进入身份页一次；验证页返回不重载；首页跳转最多一次且二次停止不成环；失败提示按阶段脱敏不含 URL 参数/令牌/码值。
  - `PddPresentationPolicyTest` 8 项：r3/r4 全屏呈现状态回归——验证页自动全屏、出码自动回卡片、手动收起后重复验证状态不强制重开而新验证周期重新自动全屏、扫码入口点击仅对活动拼多多生效、手动全屏/收起不要求重载 WebView、离开平台复位、未登录/验证/加载等卡片不暴露内嵌网页且扫码登录动作固定打开全屏、仅 READY 卡片启用紧凑条码适配区且全屏不启用。
  - `PickupRecoveryPolicyTest` 11 项：r4/r5 合成恢复、切换、过期与会话清理序列——首次未授权不自动加载；持久化曾出码提示在杀进程重开时仅触发一次官方页尝试且绝不把提示当已登录、不自动开二维码/全屏；官方跳回登录页清提示并不再循环；显式退出清提示；代码过期保留提示、重进尝试一次；网络/服务/SSL 失败保留提示且新一轮重试可再次尝试；授权失效后重新登录 READY 恢复提示；全屏/退出中/验证等待等状态不自动重载；切页/切平台重进重置单次守卫；r5 前景平台切换保持同一 WebView 状态且不重置 generation；切回身份码页校验有效直接展示、失效隐藏后刷新一次；会话退出/切账号清提示并需重新 READY。
- **JS 语法检查**：`node --check` 通过全部 7 个 `app/src/main/assets/pickup/*.js`。
- **合成 DOM 隔离测试**：`tools/pdd-card-isolation.test.mjs` 在 linkedom 中通过：合成官方页面含标题/刷新/手机号/提示/取件码/退出/原始页文字，`apply(true)` 后这些节点全部标记隐藏且 shell 可见文本为空、仅保留官方条码元素、返回实时高度；模拟官方刷新替换 DOM 后重新隔离新手机号/提示；`apply(false)` 完整恢复官方控件；缺条码/图片未加载/source-mode/过高内容均 fail-closed 不裁剪。
- **可安装测试 APK（第 5 版 r5，统一界面 + 同一 WebView 切平台保活 + Route B 条码隔离；同一签名、独立文件名）**：
  - 路径：`app/build/aynu-aio-26.12.31-pickup-identity-test-r5.apk`（r4 及更早 APK 已被本版取代）
  - 原始构建产物：`app/build/outputs/apk/release/app-release.apk`
  - 包名 `com.aynuaio.www`，`versionCode=261231`，`versionName=26.12.31`，minSdk 26 / targetSdk 36，大小 2,234,224 字节
  - SHA-256：`5685FCF8A0EED11E0D655B1C288669603632105B784BD0D3387ADC7421887CBD`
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

## 9. 真机反馈修复记录（第 3 版 r3）：拼多多全屏验证与截屏策略调整

### 9.1 用户反馈（r2 真机）

- 淘宝已 `READY` 正常（20 位 CS10）。
- 拼多多 `16:13:59 VERIFICATION`：官方验证页显示在卡片内窗口过小，看不到确认按钮。
- 新要求：点击拼多多扫码登录即全屏；验证页自动全屏；卡片保留手动全屏入口；返回可收起并重新打开；成功出码自动回卡片；全程沿用同一个 WebView，不重载、不丢验证状态。全屏顶部返回栏要紧凑，避让系统栏/键盘，网页正常滚动，无卡片裁切或脚本遮挡验证按钮。同时移除取件码功能对其他页、两平台登录验证与条码放大等窗口的前台防截屏，仅在系统支持时保留独立的最近任务预览保护；不得改动其他业务安全策略或淘宝出码。

### 9.2 实现证据

- **同一 WebView 复用**：新增 `PddFullscreenHost`（原生覆盖层，挂在 Activity `android.R.id.content` 上），通过 `removeView/addView` 把已有的 `PddIdentityWebView` 实例在卡片内 `FrameLayout` 与全屏 `FrameLayout` 之间转移；全屏进入/收起/重开/出码回卡片都不创建新 WebView、不调用 `loadUrl`、不重置 generation、不清除 JS/DOM 状态。`PddPresentationPolicy.presentationChangeReloadsWebView()` 固定为 `false` 并由单测锁定。
- **触发规则**：
  - `pdd-qr-login.js` 在官方/兜底「扫码登录」按钮点击时发出只含布尔含义的 `__AYNU_PDD_QR_ENTRY__:1`；原生 `PddIdentityWebView` 收到后回调 `onRequestFullscreen`；官方二维码弹窗打开（`__AYNU_PDD_LOGIN_MODAL__:open`）时也作为兜底请求全屏。因此点击扫码登录即立刻全屏，随后官方弹窗直接在全屏层内显示。
  - 官方页面导航到验证页（`VERIFICATION`）时 `PickupIdentityController.pddOnStage` 经 `PddPresentationPolicy.onStageChanged` 自动进入全屏；若用户已手动收起，同一阶段重复回调不会强制重开（`previous == next` 保持当前状态），新的验证周期（其他阶段→`VERIFICATION`）会重新自动全屏。
  - 官方身份码可见（`READY`）时策略自动关闭全屏，同一 WebView 回到卡片显示身份码；手动在 `READY` 打开全屏不会被同名阶段回调强制关闭。
  - 卡片状态行右侧保留「全屏」手动入口；顶部「‹ 返回」44dp 紧凑栏与系统返回键（Compose `BackHandler`）均只收起全屏，回到卡片后再次点「全屏」重开同一页面。
- **系统栏/键盘/滚动**：全屏根布局按 `WindowInsetsCompat.Type.systemBars()` 与 `ime()` 设置左/上/右/下 padding（底部取导航栏与 IME 较大值），全屏期间切换 `SOFT_INPUT_ADJUST_RESIZE` 并在收起时恢复原值；WebView 直接占据剩余高度且无外层滚动容器，网页由官方页面自身正常滚动；覆盖层不注入任何卡片样式或遮挡元素（`pdd-auth-observer.js` 仅观察 XHR/fetch 完成布尔值，`pdd-layout.js` 仅在 `/mdkd/package` 身份码页运行，验证页只保留官方页面本身）。
- **截屏策略调整**：
  - 删除 `OtherScreen` 的 `FLAG_SECURE` 逻辑，删除淘宝登录弹窗与条码放大弹窗窗口的 `FLAG_SECURE`；拼多多全屏覆盖层也不设置 `FLAG_SECURE`。取件码功能现在允许前台截屏。
  - 在「其他」页处于前台（tab 3 激活）时，若系统为 Android 13+（API 33+），调用 `Activity.setRecentsScreenshotEnabled(false)` 独立关闭最近任务截图预览；离开该页或销毁时恢复 `true`，不影响其他页面的最近任务预览与截屏能力。API 26–32 没有仅关闭最近任务预览的公开 API，因此不做该保护（仅保留前台截屏放开）。
  - 未触碰 `QrScannerActivity`、登录/Token、日志脱敏等其他业务安全策略；淘宝路线 2、CS10 校验、Code128 绘制与放大逻辑未改动（仅按新要求移除其放大弹窗的 `FLAG_SECURE`）。

### 9.3 测试与交付物

- 新增 `PddPresentationPolicyTest`（6 项）合成状态序列测试，覆盖验证自动全屏、出码回卡片、手动收起后重复同阶段不强制重开、新周期自动全屏、扫码入口仅活动拼多多生效、手动全屏/收起不重载、离开平台复位。
- 全量 JVM 单元测试：`189 tests, 0 failures, 0 errors`；`node --check` 通过全部 6 个 JS 资源；`:app:testDebugUnitTest :app:assembleRelease` 成功。
- **r3 APK**：`app/build/aynu-aio-26.12.31-pickup-identity-test-r3.apk`
  - 大小 2,231,907 字节；SHA-256 `CD56611C4B7C4995FBF7D7EC59E44DCCA5B6C5449A373439D4A4727C5045AE11`
  - 包名 `com.aynuaio.www`、`versionCode=261231`、`versionName=26.12.31`、minSdk 26 / targetSdk 36；v2 签名验证通过，证书 SHA-256 `7be933a56d7df985add3796b2d9289336a7c48ad8cac7ba72581e6dc606817d8`（同签名可覆盖安装）。

### 9.4 待真机验证与限制

- 待真机复验：拼多多点击官方「扫码登录」立即全屏并在全屏内展示二维码；扫码后进入验证页自动全屏，确认按钮完整可见且页面可滚动、键盘弹起不遮挡输入/按钮；顶部返回/系统返回收起后卡片显示同一验证页（不重载、输入不丢），再次点「全屏」仍为同一验证页；验证通过/出码后自动回到卡片显示官方身份码；从官方 App 返回、切后台/恢复、横竖屏旋转、进程重建均安全。
- 待真机复验：前台可在「其他」页、两平台登录/验证页、放大弹窗截屏；Android 13+ 最近任务中不出现敏感页面截图预览，离开「其他」页后其他页最近任务预览恢复；Android 8–12 无最近任务预览保护属系统 API 限制。
- 本机无真机/模拟器/AVD，全屏宿主、系统栏/IME insets 与 WebView 重挂载行为仅通过编译、纯策略单测与代码路径检查验证，未进行设备级 UI 自动化。

## 10. 界面统一（第 4 版 r4）

### 10.1 用户反馈与目标

- 用户反馈拼多多原独立界面框架与淘宝“有点割裂”：要求去掉拼多多独立界面框架，基于现有淘宝设计抽取共享 Compose 原生卡片、状态、登录按钮、刷新/放大/退出操作和全屏返回栏，做到同一布局、色彩、圆角、按钮层级和简短文案。
- 未登录卡片不露网页，点「扫码登录」直接全屏；保留 r3 同一 WebView、地址验证完整可操作、收起继续、前台截图。
- 已出码卡片仅适配官方条码可见区，避免重复网页标题/菜单/按钮；放大复用同一官方 WebView；官方 App 备用入口低调保留；无法可靠适配时可全屏查看原官方页面。
- 严守原约束：不提取/不重绘拼多多码值，不复制凭据，不修改/不重放认证请求或跳过验证；保留必要授权组件与许可证；无可信倒计时不伪造；淘宝业务及电费不变。

### 10.2 实现差异

- **共享 Compose 组件**：新增 `PickupSharedComponents.kt`，抽出 `PickupStatusRow`（状态行）、`PickupLoadingRow`（加载行）、`PickupActionBar`（统一主按钮/次级文字按钮/低调备用入口/退出按钮层级）与 `PickupFullscreenTopBar`（52dp 全屏返回栏）。
  - 淘宝卡片改用共享状态/加载/操作栏；淘宝登录全屏页与淘宝身份码放大页改用共享全屏返回栏（`取消`/`完成登录`、`返回`），条码内容、CS10 校验、路线 2、有效期与亮度逻辑不变。
  - 拼多多卡片移除原有独立状态行/OutlinedButton 备用入口/独立网页区域布局，改用同一套共享组件与相同 `BaseCard`、强调色、12dp 圆角条码容器、10dp 内容间距和按钮层级；拼多多全屏顶部返回栏改由 ComposeView 承载同一个 `PickupFullscreenTopBar`，与淘宝全屏栏同一实现（白底深字匹配官方白色页面）。
- **未登录不露网页、点击即全屏**：`PddPresentationPolicy.showInlineWeb(stage, fullscreen, loggingOut)` 仅在 `READY` 卡片返回 true；拼多多 WebView 在卡片未出码时高度为 0 且不加载官方页面（首次加载延后到全屏打开时），卡片只显示「使用拼多多扫一扫登录」与主按钮「扫码登录」。点击「扫码登录」立即全屏并调用官方页面自身 `AynuPddQrLogin.open()`（即官方 `showQRCodeLoginPopup()`，不修改认证）——页面加载中会重试等待官方登录页就绪，失败时全屏官方登录页仍保留官方「扫码登录」按钮可手动点击。验证页自动全屏、收起后卡片显示状态与「继续验证」主按钮、重开仍是同一 WebView 文档（0 高度内嵌期间不 reload、不销毁）。
- **已出码仅适配官方条码可见区**：同一官方 WebView 在 `READY` 卡片中启用 `html.aynu-card-adapted` 样式：隐藏 `pdd-layout` 投影的标题/刷新栏（`.hc-pdd-heading`）、手机号/提示（`.hc-pdd-phone`/`.hc-pdd-tips`）、隐藏拼多多取件码卡片/退出/手机号管理（原有规则）；去掉网页外层背景/内边距/卡片边框，只保留官方 WebView 内由官方页面自身生成的条码图片/SVG 可见区（116px 高，卡片容器 124dp 高、12dp 圆角白底），不提取、不重绘、不重编码、不保存码值。卡片不再出现重复网页标题、菜单、刷新按钮或提示；不显示任何倒计时/有效期（以官方页面为准）。
- **放大复用同一官方 WebView**：PDD READY 卡片的「放大」与淘宝同名按钮同级（与「刷新」「退出登录」同一操作栏；官方 App 入口为 `12sp` 次要色文字按钮「官方 App」低调保留）。点击 PDD「放大」仅关闭紧凑适配类并把同一 `PddIdentityWebView` 移入全屏宿主，显示官方页面自身的身份码区与刷新/提示控件；顶部共享返回栏/系统返回只收起回卡片，不重载、不丢状态。`DEGRADED`（脚本适配失败/身份码超时）主按钮为「全屏查看」并提供「重试」，网络/SSL/过期等状态在状态行保留「全屏」文字入口，可全屏查看同一 WebView 中的官方页面；始终保留低调整官方 App 备用入口。
- **未改动项**：`pdd-same-origin.js`、`pdd-auth-observer.js`、`pdd-layout.js`、`pdd-section-refresh.js`、`pickup-motion.js` 的官方请求/观察/投影逻辑与许可证不变；`pdd-qr-login.js` 仅增加官方 `open()` 复用与入口布尔事件（不读取/复制凭据、不改认证请求）；淘宝路线 2/CS10/有效期/Code128、电费页、其他页面与业务安全策略未改动。

### 10.3 回归与交付

- 新增/更新 `PddPresentationPolicyTest` 至 8 项（新增：未登录/验证等卡片不暴露内嵌网页、登录动作必开全屏；紧凑适配模式仅在 READY 卡片启用且全屏关闭）。
- 全量 JVM 单测：`191 tests, 0 failures, 0 errors`；`node --check` 6 个 JS 资源通过；`:app:testDebugUnitTest :app:assembleRelease` 成功。
- **r4 APK**：`app/build/aynu-aio-26.12.31-pickup-identity-test-r4.apk`
  - 大小 2,231,959 字节；SHA-256 `DBE213D5788EEB25201C759F557543132549FFAD76FF62CE68FF37713D6FB175`
  - 包名 `com.aynuaio.www`、`versionCode=261231`、`versionName=26.12.31`、minSdk 26 / targetSdk 36；v2 签名验证通过，证书 SHA-256 `7be933a56d7df985add3796b2d9289336a7c48ad8cac7ba72581e6dc606817d8`（同签名可覆盖安装）。

### 10.4 待真机验证与限制

- 待真机验证：拼多多卡片在未登录/验证页收起时完全不露网页且不提前加载官方页面；点「扫码登录」直接全屏并自动出现官方二维码弹窗（若官方脚本结构变化未能自动弹出，应能在全屏官方登录页手动点「扫码登录」）；验证页全屏完整可操作，收起后卡片显示「继续验证」，重开保留验证输入/页面不重载；出码后卡片只显示官方条码可见区、无重复标题/菜单/按钮/提示；「放大」全屏显示同一官方 WebView 的原官方身份码卡（含官方标题/刷新/提示），返回仍是同一卡片；`DEGRADED` 时「全屏查看」可看原官方页面；淘宝卡片/登录/放大/条码与电费页回归正常。
- 限制：拼多多紧凑卡片依赖 `pdd-layout` 生成的官方 DOM 类名（`.hc-pdd-heading`/`.hc-pdd-code`/`.hc-pdd-barcode` 等）及 116px 可见区高度；官方页面改版导致结构变化时可能裁切或不适配，此时通过 `DEGRADED`/状态行「全屏」/「放大」查看完整官方页面或使用官方 App；不伪造倒计时。全屏顶部 ComposeView 的主题固定为浅色以匹配官方白色页面；本机无法在此环境验证 WebView 在 0 高度收起时后台计时器细节，真机需重点复验「收起验证页后继续完成验证」。

### 10.5 验收修复（r4 重构建）：曾出码恢复与 0 高度死锁

- **验收问题**：`PickupIdentitySection.kt` 原先仅在 `fullscreen || showInlineWeb` 时调用 `startInitial()`；杀进程重开或切换平台/页面后，已有有效授权的用户卡片处于 `IDLE`、`showInlineWeb=false`，不会尝试加载官方入口，从而可能一直只看到「扫码登录」，破坏快速出码；同时隐藏/0 高度 WebView 的条码可见性检查依赖视口尺寸，存在 0 高度死锁风险。
- **修复**：
  - `PrefsHelper.pddPickupEverReady` 仅持久化一个非敏感布尔值「曾出码」（不存在码值/账号/凭据）：只在官方页面实际显示身份码（`READY`）时置 `true`；官方页面明确回到登录页（`NEED_LOGIN`，表明会话失效）或用户显式退出拼多多登录时清为 `false`；代码过期/网络/服务/SSL 失败不清除（便于重试/恢复）。清理/失败不会把提示当作已登录。
  - 新增 `PickupRecoveryPolicy`：仅在活跃卡片进入（`active`）、非全屏、非退出中、本轮尚未尝试且处于 `IDLE/EXPIRED/NETWORK_ERROR/SERVICE_UNAVAILABLE/SSL_ERROR/DEGRADED` 时，若提示为真则允许**一次**后台尝试；`PddIdentityWebView.autoRecoverOfficialPage()` 只执行 `startInitial()` 或 `reloadEntry()` 加载官方入口，不自动全屏、不自动调用 `openLoginQr()`/弹二维码、不自动登录；首次从未出码（提示为 false）仍完全不加载官方页，卡片只显示「扫码登录」。
  - `READY` 后提示置真；杀进程重开、切换淘宝/拼多多、切 tab 后重进活跃卡片（非全屏）自动尝试官方页一次：会话仍有效则官方入口直接显示身份码 → `READY` 紧凑卡片；会话失效则官方 302 到登录页 → `NEED_LOGIN` 清提示并回到「扫码登录」按钮，不自动扫码或弹登录。切换到其他 tab 时重置单次守卫。
  - 网络/服务/SSL/身份码过期重试：提示保留；卡片显示失败阶段与「重试」「全屏」；用户点「重试」时，曾出码设备（提示真）创建新 generation 后在活跃卡片后台自动尝试一次；从未出码设备则打开全屏官方页由用户手动操作，不自动弹出二维码。`DEGRADED` 主按钮「全屏查看」复用同一官方 WebView，保留「重试」。
  - 0 高度死锁：原生显式调用 `setHiddenForRecovery(true/false)`，隐藏期间 `VISIBILITY_SCRIPT` 使用非严格 DOM 检查（仅校验官方条码图片已加载、祖先样式可见，不要求视口尺寸/命中测试）；恢复可见后恢复严格视口检查，避免 0 高度视口下永远检测不到官方条码而空白/超时。切换平台/标签后重新进入活跃卡片会重新触发恢复尝试或明确的「扫码登录」按钮，不会空白。
- **合成回归**：新增 `PickupRecoveryPolicyTest`（8 项），覆盖首次未授权不加载、杀进程重开提示仅触发一次且不认定已登录、登录页回跳清提示、显式退出清提示、过期保留与重进尝试、网络/服务/SSL 失败可重试且不重复轰炸、重新登录 READY 恢复提示、非活跃/全屏/退出/验证等待状态不自动尝试。
- **最终测试与 r4 APK**：`199 tests, 0 failures, 0 errors`；`node --check` 6 个 JS 资源通过；`:app:testDebugUnitTest :app:assembleRelease` 成功；r4 APK（覆盖未交付的旧 r4 文件）大小 2,231,959 字节，SHA-256 `DBE213D5788EEB25201C759F557543132549FFAD76FF62CE68FF37713D6FB175`，v2 签名与证书校验同前。
- **待真机验证**：已授权设备杀进程重开后进入拼多多应自动后台尝试并快速显示身份码卡片（若会话已失效应只显示「扫码登录」且不自动全屏/弹二维码）；切换淘宝再切回拼多多、切 tab 返回应同样恢复；断开网络后应显示阶段失败与「重试」，恢复网络重试可再次出码；显式退出后再进入不再自动尝试；从未出码设备冷启动/切换后不应提前加载官方页面。0 高度隐藏下的官方页面行为、WebView 计时器及真实会话失效判定需真机复验。

## 11. 第 5 版 r5：同一 WebView 切换保活、条码隔离与共享视觉修正

### 11.1 采用路线与依据

- **原生重新渲染（路线 A）评估：不采用**。官方拼多多身份码页面在 WebView 中只把服务端签发结果绘制为图片/SVG（`pdd-layout.js` 复用官方 `.identification-code-img` / `.identification-qr-code-svg` 节点，页面 DOM 中不存在可作为可信来源的码字符串、条码制式声明或真实有效期字段）。若要在原生层重新渲染，只能从图片解码（等同截图/图形识别，明确禁止）、抓取私有接口响应或读取 Cookie/凭据（违反安全约束），或依赖未承诺有效性的页面文本/猜测有效期（明确禁止）。因此在“仅本人授权的官方页面、内存、精确来源/主框架、不读取凭据、不抓包、不改认证、不落盘/日志/导出、不猜有效期、不从截图识别”的约束下，无法可靠满足路线 A。
- **改用已批准备选方案（路线 B）**：仅展示官方页面已经渲染出的官方条码元素。新增 `pdd-card-isolation.js`（随安装包，无日志/存储/网络/导出、不读取码值或图片数据），在同一个 `PddIdentityWebView` 内仅对条码节点保留 `data-aynu-card-keep`，沿条码到 `body` 的路径把所有兄弟元素（标题/刷新栏/手机号/提示/取件码/退出/原始页等）标记隐藏，路径祖先应用零边框零内边距/透明文字样式；`innerText` 层面的所有文字节点均被隐藏或字号清零，只留下官方条码元素本身。隔离后用实时 `scrollHeight`/条码尺寸测量内容高度并返回原生，原生卡片 WebView 高度按该实测值设置（不再使用固定高度裁切网页）；无法测量、图片未完成、source-mode、条码缺失或高度异常（<24 或 >360）时不强行裁剪，进入 `DEGRADED`「条码适配失败…请全屏查看官方页面」，通过主按钮「全屏查看」打开同一 WebView 的完整官方身份码页面（显示官方标题/刷新/提示），并保留官方 App 与重试入口。`apply(false)` 会移除全部隔离标记并恢复原官方 DOM，官方刷新、验证与放大不受影响；页面内容被官方刷新替换时 `MutationObserver` 会重新隔离。
- **卡片刷新/失效恢复**：为彻底避免官方 pdd-layout 刷新失败时恢复旧码造成误判，卡片「刷新」、切回校验失效后的刷新、`DEGRADED`「重试」均只重载官方入口一次（同一 WebView 内）；仍有有效会话时官方页按自身机制签发/展示当前码，会话失准则跳回登录页并清提示，网络失败显示可重试阶段。

### 11.2 同一拼多多 WebView 前台切换保留与校验

- `PickupIdentitySection` 始终保留 `PddPlatformCard` 组合（选中淘宝时置于 0 尺寸容器并传 `active=false`），切换淘宝不再销毁/重建/重载拼多多 WebView，也不重置 `pdd` 状态/generation；`active=false` 时调用 `onBackgroundPaused` 暂停 WebView、停止可见性/校验/放大/二维码重试等全部轮询并停用 `pdd-layout` 定时投影，后台不轮询。
- 切回拼多多（或切 tab 返回、应用回前台）时：`onForegroundResumed` 对身份码页在布局稳定后执行一次严格视口官方当前码校验：
  - 当前码有效（官方条码 DOM 可见且在视口内命中）→ `SHOW_DIRECT` 直接保持 READY 展示，不刷新、不重载、不销毁 WebView。
  - 过期/无效 → `HIDE_AND_REFRESH`：立刻隐藏（`EXPIRED`，清除紧凑隔离、高度归零），再在同一 WebView 重载官方入口一次获取新码；若官方跳回登录页则 `NEED_LOGIN` 清「曾出码」提示，不自动扫码/弹登录；仍失败则进入阶段错误并提供重试/全屏/官方 App。
- 退出拼多多、账号失效、重试/渲染进程重建/切账号时：`logoutPdd` 清提示、递增 generation、释放 WebView/全屏覆盖层（`releaseWeb` + `destroyPage`）、清理临时二维码；ViewModel 释放/页面销毁时 `fullscreenHost.destroy()` 与 generation 清理负责彻底释放；冷启动「曾出码」后台恢复尝试与扫码全屏流程保持不变（r3/r4 行为保留）。
- 全屏验证/登录的同一 WebView 切换语义保持：验证中切到淘宝会暂停并保留同一文档，切回时验证状态仍为 `VERIFICATION` 并自动全屏；不会重新加载。

### 11.3 共享视觉与文案修正

- 去掉拼多多 READY 卡片冗余的「官方身份码」标题/状态行；READY 卡片只显示统一白色圆角条码框与操作栏（等待隔离期间显示简短「正在整理官方条码…」）。
- 新增共享 `PickupBarcodeFrame`（白底、12dp 圆角、垂直 8dp/水平 4dp 静区留白）；淘宝 Code128 与拼多多官方条码隔离区共用同一框架；淘宝代码高度/条码绘制/有效期逻辑未改，电费未改。
- 修复「其他」页浅黄页面强调色导致文字按钮淡黄难辨：`PickupActionBar` 的次级/低调/退出文字按钮与状态行「全屏」、确认弹窗「取消」统一显式使用高对比 `AppColors.TextPrimary`；主按钮仍使用强调色底+深色 Ink 文字的高对比层级；低调「官方 App」保持 12sp 次级层级；拼多多全屏返回栏继续使用共享 Compose `PickupFullscreenTopBar`。

### 11.4 验证证据与 r5 交付物

- 新增/更新 JVM 测试：`PickupRecoveryPolicyTest` 11 项（新增前景切平台不重置/不重载状态、切回有效直接展示/失效隐藏刷新一次及失效跳登录清提示、退出/切账号清理提示）；`PddAuthRecoverySequenceTest` 增加 `ADAPT_FAILED` 脱敏阶段提示断言。
- 新增合成 DOM 回归 `tools/pdd-card-isolation.test.mjs`（linkedom 0.18.12，临时安装运行）：验证隔离后标题/刷新/手机号/提示/取件码/退出/原始页面文字全部隐藏、仅官方条码保留、返回实测高度、官方刷新替换 DOM 后重新隔离新手机号/提示、`apply(false)` 完整恢复、缺条码/图片未完成/source-mode/过高内容 fail-closed、SVG 二维码变体通过。
- 全量 JVM 单测：`202 tests, 0 failures, 0 errors`；`node --check` 全部 7 个 `assets/pickup/*.js` 通过；`:app:testDebugUnitTest :app:assembleRelease` 成功。
- **r5 APK**：`app/build/aynu-aio-26.12.31-pickup-identity-test-r5.apk`
  - 大小 2,234,224 字节；SHA-256 `5685FCF8A0EED11E0D655B1C288669603632105B784BD0D3387ADC7421887CBD`
  - 包名 `com.aynuaio.www`、`versionCode=261231`、`versionName=26.12.31`、minSdk 26 / targetSdk 36；v2 签名验证通过，证书 SHA-256 `7be933a56d7df985add3796b2d9289336a7c48ad8cac7ba72581e6dc606817d8`（同签名可覆盖安装）。

### 11.5 待真机验证与限制

- 待真机验证：拼多多出码卡片应只显示官方条码（无截断手机号/刷新/提示/标题/退出等残字），高度随官方条码实时测量且无裁切；点「放大」全屏应显示完整官方身份码页（官方标题/刷新/提示可用），返回仍是同一卡片；若官方 DOM 改版则出现「条码适配失败…全屏查看官方页面」且「全屏查看」可用。
- 待真机验证：在拼多多 READY 与淘宝之间多次切换，不出现 WebView 重建/重新加载闪烁；切回时有效码直接展示、过期后隐藏并刷新一次、会话失效能退出到扫码登录且不自动弹二维码/全屏；后台停留不轮询；退出/重登后旧页面和提示清理；验证页切到淘宝再切回仍保留并在全屏继续；截图前台可用。
- 限制：路线 B 依赖 `pdd-layout` 投影后的官方条码节点与 `MutationObserver`；官方页面结构变化时可能 fail-closed 到全屏官方页（不裁切、不伪造）。隔离隐藏通过 DOM 属性/CSS 完成，无法在无真机环境验证 WebView 合成层/字体渲染边界；编写合成 DOM 测试覆盖了 DOM 残字与恢复逻辑，但仍需真机截图复验。切回校验依赖官方页面当前展示的 DOM（不读取凭据或私有接口），若官方页面自身在暂停期间未更新过期状态，仍以切回时官方 DOM 为准。

## 12. 第 6 版 r6（v26.12.33）：修复全屏返回卡片闪刷新

### 12.1 真机反馈与根因

- 反馈：拼多多取件码卡片点「放大」进入全屏后点「返回」，卡片像重新刷新一样闪动（显示「正在整理官方条码…」并短暂闪出整页内容）。
- 根因：
  1. 进入全屏时 `setCompactCardMode(false)` 回调把 `compactHeight` 重置为 0；返回卡片时 `displayInlineWeb` 因高度为 0 变为 false，触发「正在整理官方条码…」加载态并让内嵌 WebView 高度先塌到 0 再恢复。
  2. `AynuPddCard.apply(true)` 每次都先 `restore()` 再重新隔离，而 1.2s 的可见性轮询和返回全屏都会调用它；在 WebView 刚移回卡片、尺寸尚未稳定时若测量失败，会短暂取消隔离并露出完整官方页。
  3. 返回卡片后要等 `evaluateJavascript` 异步回调才重新隔离，期间内嵌 WebView 已经可见，会闪出整页内容。
- 说明：WebView 本身始终是同一个实例、同一份文档，没有 `reload`；用户看到的“刷新”是高度归零/重新隔离闪烁，不是重新请求官方接口。

### 12.2 修复

- `PddPresentationPolicy.compactHeightAfterMetric(previous, isolated, measured)`：只有成功隔离且高度 > 0 时才更新卡片高度；进入全屏/瞬时失败保留上次已测高度，返回卡片不再归零或重播加载态。
- `pdd-card-isolation.js`：已隔离且当前条码未变化时 `apply(true)` 只重新测量、绝不 `restore()` 重建 DOM；瞬时不可测返回 `loading:true` 并保留隔离，过高内容仍 fail-closed。
- `PickupIdentitySection.kt`：新增 `compactIsolated` 状态；内嵌 WebView 仅在卡片已完成隔离时可见（`web.alpha`），全屏返回时先以缓存高度的白底框占位，等隔离回调完成后再显示，整页内容不再闪入卡片。
- 官方码实际失效（`EXPIRED` / 切回校验失败）时的隐藏并刷新一次逻辑保持不变；不会缓存过期码，也不会阻止官方页自身按有效期更新条码。

### 12.3 验证与 v26.12.33 交付物

- JVM 单测：`203 tests, 0 failures, 0 errors`（新增 `compactHeightIsCachedAcrossFullscreenAndTransientFailures`）。
- `node --check` 全部 7 个 `assets/pickup/*.js` 通过；合成 DOM 回归 `tools/pdd-card-isolation.test.mjs`（linkedom 0.18.12 临时安装运行）通过，新增重复 `apply(true)` 幂等与瞬时 0 尺寸不拆除隔离且不露整页文字的断言。
- `:app:testDebugUnitTest :app:assembleRelease` 成功。
- **发布 APK**：`app/build/outputs/aynu-aio-v26.12.33-arm64-v8a.apk`
  - 大小 `2,234,816` 字节；SHA-256 `0f24a2e597503e3160cc62f9ea6e03d112a525243e8deac112e6fa80882eab3c`
  - 包名 `com.aynuaio.www`、`versionCode=261233`、`versionName=26.12.33`、仅 `arm64-v8a`；v2 签名验证通过，证书 SHA-256 与旧版本一致，可覆盖安装。
- 待真机验证：拼多多 READY 卡片点「放大」→「返回」应立即显示原条码卡片，无「正在整理官方条码」、无整页闪现、无重新加载；来回多次切换后条码保持不变直到官方自身到期更新；切平台/切 tab 与失效刷新行为不回退。
