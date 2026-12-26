# Dtou 静阅 v1.0.0

首个正式版本，同时提供 Android LSPosed 模块与 iPhone 系统级 DNS / 域名过滤包。

## 下载文件

- Android：DtouJingYue-v1.0.0.apk
- iPhone 完整过滤包：DtouJingYue-iOS-v1.0.0.zip
- iPhone 加密 DNS 描述文件：DtouJingYue-AdGuard-DNS.mobileconfig
- 校验文件：SHA256SUMS.txt、SHA256SUMS-iOS.txt

## Android 手机怎么用

1. 手机需要已 root，并安装支持 Modern libxposed API 102 的 LSPosed，系统为 Android 8.0+（arm64）。
2. 安装 DtouJingYue-v1.0.0.apk。
3. 打开桌面上的“Dtou 静阅”，点击“打开 LSPosed 管理器”。
4. 在 LSPosed 中启用“Dtou 静阅”，确认作用域包含 com.dragon.read、com.xs.fm、com.phoenix.read、com.kylin.read。
5. 强制停止目标 App 后重新打开。主界面可开关各项功能，修改后需再次强制停止目标 App。

如果之前装过临时测试版 1.0.1 / 1.0.2，由于版本号已回到 1.0.0（versionCode 1），需要先卸载一次；旧 Dtou 1.0.0 以及今后使用同一签名密钥的 1.0.0 重打包版本都可以直接覆盖安装。签名密钥不随公开仓库发布。

## iPhone 手机怎么用

1. 适用于未越狱 iPhone，iOS 14 及以上；不需要安装 IPA，也不需要越狱。
2. 把 DtouJingYue-AdGuard-DNS.mobileconfig 发到 iPhone 并点开，按提示下载描述文件。
3. 打开“设置 → 通用 → VPN 与设备管理”，选择“Dtou 静阅 - AdGuard 加密 DNS 过滤”并安装，输入锁屏密码确认。
4. 彻底划掉番茄 / 红果相关 App 后台后重新打开。
5. 描述文件未使用 Apple 开发者证书签名，iOS 可能提示“未签名”，个人设备可以继续安装。
6. 卸载：设置 → 通用 → VPN 与设备管理 → 选择该描述文件 → 移除描述文件。

`DtouJingYue-iOS-v1.0.0.zip` 中还包含 NextDNS / AdGuard Home / Surge / Loon / Stash / Quantumult X 规则文件，详细说明见 ios/README.md。

## 重要说明与限制

- Android 版是进程内 hook，可拦截开屏、阅读器、短剧、听书、信息流等广告位；需要 root + LSPosed。
- iPhone 版只做系统级 DNS / 域名过滤，主要拦截字节跳动 / 穿山甲（Pangle）和广点通独立广告域名；不能保证去掉所有信息流广告或服务端下发广告。
- iPhone 版刻意不拦截 fqnovel.com、zijieapi.com 等主站域名，避免影响登录、正文、图片和播放；如果出现加载或登录异常，请直接移除描述文件。
- 番茄免费小说 / 红果免费短剧的核心规则与 FanqieHook 0.9.3 已审计目标一致；番茄畅听、红果漫剧扩展规则尚未逐版本真机 / DEX 复核。
- 仅供学习研究，绕过广告可能违反宿主用户协议，账号风险请自行评估。

## 校验值

Android APK SHA-256：8ca96483d62807139a8bcf6a4d57257d344d9a29fdca3229a0b5355856ad247c

iOS 过滤包 ZIP SHA-256：58cd5e32bdca1d3c22049997337fcbf2d3005f5c8fc54320b856bb062afd3ae5

iOS 描述文件 SHA-256：740ceef573514a2ef1dd4de3677ff308b1ac4c68b1448eb2f96b29d2c4b4ebed
