# 安师大杂烩 (aynu-aio)

[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-purple.svg)](https://developer.android.com/jetpack/compose)
[![Version](https://img.shields.io/badge/Version-v26.12.30-orange.svg)](https://gitlab.com/staryears07/aynu-aio/-/releases/permalink/latest)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](#-%E8%AE%B8%E5%8F%AF%E8%AF%81)

> 仅支持 Android（Android 8.0+ / `arm64-v8a`），包名：`com.aynuaio.www`

安师大杂烩（`aynu-aio`）是一款基于 Jetpack Compose 构建的一体化校园生活 Android 客户端，集成 U净洗衣机状态与订单查询、趣智校园余额/使用码/账单查看与消费趋势分析。

> 本项目基于开源项目 [yehu-imei/linyu](https://github.com/yehu-imei/linyu) 二次开发并定制，洗衣模块接口协议参考开源项目 [43aquarius/DUT-Ujing](https://github.com/43aquarius/DUT-Ujing)，特此鸣谢相关作者与贡献者。

## ✨ 主要功能

### 🧺 洗衣（U净洗衣）

- 📷 **常用洗衣机管理** — 支持竖屏扫码或手动输入 U净洗衣机二维码链接，自动收藏至常用列表，支持单台/全部/下拉刷新状态、重命名与移除
- 🛒 **扫码下单与支付宝支付** — 空闲设备支持选程序、选投放液/附加参数（默认不加洗衣液、不加除菌液、不筒自洁，支持显式「不添加」）、提交订单并通过支付宝原生 SDK / 当面付完成支付
- ⏱ **云端启动、取消与实时倒计时** — 纯联网机型支持云端启动、筒自洁、暂停/继续、启动中 15 秒解锁取消与重新启动；订单详情每 5 秒自动轮询并在运行中展示剩余时长倒计时
- 🧾 **我的订单** — 手动点击查询当前进行中的洗衣订单，支持卡片快捷支付、启动、暂停/继续与二次确认取消

### 🚿 洗澡（趣智校园）

- 💳 **趣智校园余额** — 实时展示账户余额，内置支付宝趣智校园小程序充值快捷入口，充值返回后自动刷新余额
- 📊 **消费趋势统计** — 按日统计消费总额、消费次数与单次平均金额，支持 **7天 / 30天 / 本月** 切换，支持 **柱形图 / 折线图** 快速切换
- 🎫 **使用码管理** — 位于账单记录上方，支持使用码开关控制、换码预览与领取
- 📋 **消费账单查询** — 合并近三个自然月消费记录，支持查看单笔账单详情（设备名、类型、金额、时间、订单号）及未支付账单手动补扣

### ⚡ 电费

- 电费页默认开启，可在设置中关闭。关闭后隐藏电费页和教务账号卡片，保留绑定。
- 教务账号独立绑定，在本机加密保存已验证的学号，不保存密码。可在「我的」换绑或解绑。
- 每天首次进入电费页自动刷新，当天再次进入读取本机加密缓存，也可随时下拉刷新。查询时，仅向完美校园（`xqh5.17wanxiao.com`）发送已通过教务验证的本人学号查询关联宿舍。展示剩余电量、已用电量、电价和近七天用电折线图。关闭电费页会停止查询，解绑或换绑会清空旧读数。

### 👤 我的与设置

- 🪪 **校园服务账号** — 趣智校园账号与 U净账号分为两张独立卡片展示与管理（支持更换手机号、修改密码、登录/切换 U净账号）
- 🔐 **多种登录方式** — 支持短信验证码登录与密码登录（支持本机记住密码及系统自动填充）
- 👥 **挤号检测** — 前台定时心跳检测趣智校园登录态，账号在别处登录时及时提醒
- 🌓 **深浅主题** — 支持浅色 / 深色模式切换（圆形揭示动画）并自动保存
- 🎛 **一体化设置与自定义布局** — 所有功能原生内置（无插件系统），支持自定义「我的」与「设置」页卡片顺序及显隐、电费页开关、运行日志查看/导出（敏感字段自动脱敏）、从 GitLab Release 检查并下载更新、本地 `EncryptedSharedPreferences` 加密存储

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
