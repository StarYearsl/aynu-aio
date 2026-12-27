# 三方组件与许可证清单（取件身份码功能）

本文件随功能分支 `feat/pickup-identity-codes` 交付，记录本功能新增/复用的三方代码与边界。项目整体许可证见根目录 `LICENSE`（MIT，Copyright (c) 2026 LinYu Contributors）。

## 1. HandyCode v0.8.8（MIT）

- 来源：<https://github.com/xianhe51920/handycode>，标签 `v0.8.8`，提交 `303897d43b6fa410f9a494afd1357b11b7f03bdf`（2026-12-09）。
- 许可证：MIT，Copyright (c) 2026 HandyCode contributors。
- 许可证全文：`licenses/HandyCode-LICENSE.txt`（同时打包在 APK 的 `assets/licenses/HandyCode-LICENSE.txt`）。
- 复用文件与改动说明：
  - `app/src/main/assets/pickup/pdd-layout.js`：原样复用（官方身份码页面 DOM 投影与刷新交互）。
  - `app/src/main/assets/pickup/pdd-section-refresh.js`：原样复用（官方回调注册/单飞刷新）。
  - `app/src/main/assets/pickup/pickup-motion.js`：原样复用（投影内容切换与点击放大动效）。
  - `app/src/main/assets/pickup/pdd-qr-login.js`：改编复用。保留官方登录页自身 React store 的二维码入口解锁与官方弹窗驱动；移除“二维码就绪即自动存图并跳转”的行为，改为仅在用户主动点击“保存二维码并打开拼多多扫一扫”时输出一次性 PNG 给本机原生层；修改全局名与控制台前缀。不包含短信/密码自动登录。
  - `app/src/main/assets/pickup/pdd-same-origin.js`：改编复用。只保留官方 `m.pinduoduo.net` 页面把 `https://api.pinduoduo.com/api/...` 交给官方同源 `/proxy/api/...` 的路由改写，以及官方身份码刷新回调挂钩；删除 HandyCode 中与位置/经纬度/设备信息/取件列表相关的兼容代码。脚本不读取、保存或输出 Cookie/令牌。
  - `app/src/main/java/com/aynuaio/www/pickup/PddBundleAdapter.java`：复制并修改包名（官方公开 CDN 组件的局部回调适配，锚点不匹配时 fail-closed）。
- 未迁移：HandyCode 的其他平台（淘宝/菜鸟/京东）页面、设置、整体 UI、独立应用逻辑；未复制 `pdd-qr-verify.js` 的二次验证 ticket/anti-content 重放逻辑；未复制 `pdd-login-notice.js` 的提示文案。

## 2. IdentityCodeTest v1.2（GPL-3.0，仅作行为参考，未复制代码）

- 来源：附件 `IdentityCodeTest-v1.2-source.zip`（随 GPL-3.0 分发，参考 ParcelDock v1.0.5）。
- 处理方式：先核对现有安师大杂烩为 MIT；为避免 GPL 代码进入 MIT 项目，**未复制** `Probe.java`、`CodePolicy.java`、`LoginPolicy.java`、`MainActivity.java`、`Smoke.java`、`LoginSmoke.java` 的任何实现代码或测试代码。
- 独立实现：`IdentityCodePolicy.kt`、`IdentityUrlPolicy.kt`、`TaobaoIdentityProvider.kt`、`TaobaoLoginWebView.kt` 按方案书列出的路线 2 接口行为（`Probe.cn(ua, 1)` 的请求形状、签名算法、状态码白名单、重试条件、`CodePolicy.cnExpiry` 语义、登录域白名单）从零实现，并使用本仓库自己的合成 fixture 测试；淘宝码格式按本次交付要求收紧为仅 `CS10`，并保持原型 `CS` + 18 位的总长度（`CS10` + 16 位 = 20 位）。
- 署名：路线 2 行为参考 IdentityCodeTest v1.2 及 ParcelDock v1.0.5，不包含其 GPL 代码。

## 3. ZXing（Apache-2.0）

- 来源：<https://github.com/zxing/zxing>；项目通过既有依赖 `com.journeyapps:zxing-android-embedded:4.3.0` 使用 `com.google.zxing:core:3.4.1`。
- 用途：既有二维码扫描；新增淘宝身份码原生 Code 128 编码（`Code128Writer`）与单元测试解码校验（`MultiFormatReader`）。
- 许可证：Apache License 2.0，全文见 `licenses/Apache-2.0.txt`（同时打包在 `assets/licenses/Apache-2.0.txt`）。

## 4. AndroidX WebKit 1.13.0（Apache-2.0）

- 来源：Google Maven `androidx.webkit:webkit:1.13.0`（<https://developer.android.com/jetpack/androidx/releases/webkit>）。
- 用途：`WebStorageCompat.deleteBrowsingDataForSite` 与 `WebViewFeature` 做单站点退出，避免全局清除 Cookie。
- 许可证：Apache License 2.0，全文见 `licenses/Apache-2.0.txt`。

## 5. 既有依赖（未新增，版本不变）

Compose BOM 2025.06.01、Material3、Activity Compose、Lifecycle、Retrofit 2.9.0、OkHttp 4.12.0、Gson、androidx.security:security-crypto、Alipay SDK 15.8.17、Lucide Icons、CommonMark 等均沿用仓库原有版本与既有许可证；本次仅新增 `androidx.webkit:webkit:1.13.0`。
