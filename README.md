# 安师大杂烩 (aynu-aio)

[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-purple.svg)](https://developer.android.com/jetpack/compose)
[![Version](https://img.shields.io/badge/Version-v1.0.0-orange.svg)](https://github.com/StarYearsl/aynu-aio/releases/latest)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](#-%E8%AE%B8%E5%8F%AF%E8%AF%81)

> 仅支持 Android（Android 8.0+ / `arm64-v8a`），包名：`com.aynuaio.www`

安师大杂烩（`aynu-aio`）是一款基于 Jetpack Compose 构建的 Android 客户端，聚焦校园账单查询、趣智校园余额查看与消费趋势分析，提供简洁流畅的使用体验。

> 本项目基于开源项目 [yehu-imei/linyu](https://github.com/yehu-imei/linyu) 二次开发并定制，特此鸣谢原项目作者与贡献者。

## ✨ 主要功能

### 💰 账单与余额（首页）

- 💳 **趣智校园余额** — 实时展示趣智校园账户余额，内置支付宝趣智校园小程序充值快捷入口，充值返回后自动刷新余额
- 📊 **消费趋势统计** — 按日统计消费总额、消费次数与单次平均金额，支持 **7天 / 30天 / 本月** 切换，支持点击单按钮在 **柱形图 / 折线图** 之间快速切换
- 📋 **消费账单查询** — 合并近三个自然月消费记录，支持查看单笔账单详情（设备名、类型、金额、时间、订单号）
- 🧾 **未支付账单补扣** — 支持对未扣款成功的残留账单发起手动代扣与二次确认

### 👤 账号与设置

- 🔐 **多种登录方式** — 支持短信验证码登录与密码登录（支持本机记住密码及系统自动填充）
- 🪪 **账号信息管理** — 自动获取姓名、学号与学校信息，支持更换手机号和修改密码
- 🎫 **使用码管理** — 支持开关控制、换码预览与领取
- 👥 **挤号检测** — 前台定时心跳检测登录态，账号在别处登录时及时提醒
- 🌓 **深浅主题** — 支持浅色 / 深色模式切换（圆形揭示动画）并自动保存
- 🧩 **卡片与插件管理** — 支持自定义「我的」与「设置」页卡片顺序及显隐，内置 **消费趋势**、**运行日志** 两个插件模块，支持插件管理与开关管理
- 📜 **运行日志** — 记录关键操作与异常信息，自动对手机号、凭证等敏感字段脱敏并支持导出分享
- 🔄 **应用内更新** — 检查 GitHub Releases 并支持应用内下载安装
- 🔒 **加密存储** — 使用 `EncryptedSharedPreferences` 保护本地登录凭证

## 🛠 构建与测试

环境要求：JDK 17 / 21、Android SDK（`compileSdk = 36`、`minSdk = 26`）。

```bash
# 编译 Debug 版本
./gradlew assembleDebug

# 运行单元测试
./gradlew testDebugUnitTest

# 运行 Lint 检查
./gradlew lintDebug
```

## 📄 许可证

```text
MIT License

Copyright (c) 2026 LinYu Contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## ⚖️ 免责声明

本项目仅供学习与研究用途，使用者应自行遵守相关服务的使用条款。
