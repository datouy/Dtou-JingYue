# Dtou 静阅 性能优化报告

> 优化范围：Android Root（LSPosed / Vector）模块 + Android 免 Root 过滤 APK。
> 所有数据均在同一台 Windows 机器、同一 JDK 21、同一 JVM 参数下实测；差分正确性对拍全部通过后才记录提速结果。

## 一、最大瓶颈在哪里（按收益从高到低）

### 1. 免 Root 域名解析链路：开启原生 `mapdns` 虚拟 IP 映射缓存

**根因**：`DtouVpnService.buildYaml()` 里配置了 `mapdns.cache-size: 0`。
在 hev-socks5-tunnel 原生代码中，`cache-size: 0` 会**直接不创建 `HevMappedDNS` 映射表**。后果是：
- App 每次 DNS 查询都要穿过 TUN → 原生 UDP 会话 → Java `LocalSocks5Server` → 公共 DNS `223.5.5.5`，等完整公网往返。
- App 拿到真实 IP 后，SOCKS5 网关只看到一个 IP 数字（`ATYP=1`），不知道域名，无法在第一道关口用域名规则拦截广告，只能靠首包 SNI 兜底。
- 原生层发给 Java 的 `cmd=5 (UDP_IN_TCP)` 实际上不会被触发（配置为 `udp: 'udp'`），而旧代码 `if (idMap.size() > 512) idMap.clear()` 在高并发 DNS 查询时会**一次性清空全部在途查询映射**，导致正常域名回包被丢弃、App 卡超时重试。

**修改**：
- 设置 `cache-size: 8192`。普通 A 查询在 C 原生层直接返回 `100.64.x.x` 虚拟 IP（不再上公网），App 连接虚拟 IP 时原生层自动将原始域名作为 `ATYP=3` 传给 Java SOCKS5。
- 非 A（如 AAAA IPv6）查询由原生层立即返回 `ANCOUNT=0` 的 NODATA 应答，App 不再干等 IPv6 DNS 超时，直接走 IPv4，消除首屏和切集的解析等待。
- Java 规则匹配前移到 `startFiltering()` 开头（先加载规则、后启动原生转发），消除启动初期规则未就绪的漏放窗口。
- `idMap` 改为 2048 槽环形表（按重写后的 ID 精确匹配淘汰最旧项），不再出现“全表清空雪崩”。

**实测数据**：
- 本机到 `223.5.5.5` 的真实 UDP DNS 往返延迟：**中位数 26.17 ms**（最小 25.19 ms，最大 86.66 ms）。
- 开启 `mapdns` 后，普通域名解析不再走这段公网 RTT；真正连接时的域名解析走 `DirectDnsResolver` 的 3 分钟 TTL 缓存 + 绑定物理网络直连解析（秒级缓存命中，毫秒级未命中）。广告域名在 SOCKS5 本地内存规则处直接回 `rep=5` 秒拒，零公网往返。

### 2. 免 Root SNI / HTTP 广告拦截：首包“先审后发”，广告字节零外泄

**根因**：原实现收到客户端首包后先 `out.write(buf); out.flush()` **把数据发给上游广告服务器**，再在旁路复制一份字节解析 SNI。广告服务器照样收到了完整 TLS ClientHello / HTTP 请求；且每读一包都要 `ByteArrayOutputStream.toByteArray()` 复制整个缓冲区。

**修改**：
- 上行线程先缓冲最多 4KB 首包（ClientHello / HTTP 头收齐即停），用零拷贝的 `TlsSniExtractor.extractSni(buf, off, len)` / `extractHttp` 在原始数组上解析。
- 命中广告：一个字节都不发给上游，直接关闭两端连接。
- 非广告：把缓冲字节按原顺序原样写入上游后继续纯直通转发（64KB 收发缓冲区减少系统调用）。

**端到端实测（本机回环真实 Socket）**：
- 广告 SNI ClientHello 10 次尝试，到达上游服务器的字节数：**0 字节**（原版为全部发出）。
- 正常流量字节一致性：32MB 随机数据逐字节比对 100% 一致。
- 吞吐：开启首包拦截的情况下，32MB 回环吞吐从基线 **~205 MB/s** 提升到 **~300~333 MB/s**（约 1.5x，主要来自消除旁路缓冲区拷贝和 32KB → 64KB 系统调用减半）。
- 广告域名 SOCKS5 `ATYP=3` 本地拒绝往返：**0.31 ms**（中位数）。

### 3. Root 模块：去掉 130+ 个 Hook 上无差别开启的 `deoptimize(true)`

**根因（对照 LSPosed / Vector / LSPlant 源码确认）**：
- libxposed 官方文档：`deoptimize(B)` 取消的是 **B 内部调用的 inline**；要防止调用方 A 内联 B，官方建议 deoptimize A。
- LSPlant `DoHook`：在 hook 时已经对目标方法执行 `SetNonCompilable()`、备份原方法体并将入口点替换为 trampoline，目标方法自然会被回调拦截。
- 项目额外调用 `module.deoptimize(B)`（底层 `lsplant::Deoptimize` → `ClassLinker::SetEntryPointsToInterpreter`）的唯一效果，就是把 **`chain.proceed()` 调用的原方法体强制推进解释器执行**。挂在 `Gson.fromJson`、View `onMeasure` / `dispatchChildAttached`、各业务方法上的这一操作让宿主白白用解释器跑原本已编译好的代码，拖慢 JSON 解析和界面测量，而对拦截生效毫无必要。

**修改**：`HookManager.installExecutable()` 默认不再对目标方法调用 `module.deoptimize()`，保留所有 Hook 拦截逻辑与 `PROTECTIVE` 异常保护。

### 4. 无障碍文案识别：去正则、单次扫描、节点句柄零泄漏

**根因**：
- `AdPromptMatcher` 每次扫描每个文本节点要跑最多 7 个带 `.*` 回溯的 `java.util.regex.Pattern`；200 节点界面上每 260~500ms 扫一次，基线单次扫描文本分类耗时 **218 µs ~ 340 µs**。同一字符串还会分别进入 `matchDetail` / `isExplicitRewardFlowText` / `isSkipLabel` / `isAdCtaText` 重复去空白和 `indexOf`。
- `AdSkipAccessibilityService.scanPrompts` 中，从 `node.getChild(i)` 取出的子节点用完**从不调用 `recycle()`**。这些对象背后是跨进程 Binder 句柄，每 260ms 扫数百个节点长期运行会累积句柄与内存压力；同时每次 `getArgs` / `new Rect()` 也带来大量堆分配。

**修改**：
- 手写与全部 7 个正则严格等价的无回溯字符扫描器；只有遇到正则特殊换行终止符（`\r`、NEL 等，注意普通空白在第一步已被删除）才回退原始正则。
- 新增单次扫描入口 `AdPromptMatcher.inspect(value, TextSignals)`：基于 64K 字符属性表一次循环判定“滑/秒/后/跳/关”等必要锚点，99% 普通剧情字幕直接短路，不分配任何新对象（`MatchResult` 全部预缓存复用）。
- 扫描逻辑抽成纯 Java 类 `PromptTreeScanner`，供 JUnit 直接测试：复用 `TextSignals` 与坐标数组；所有非按钮子节点检查后立即 `recycle()`，未访问完的队列残余节点在 `finally` 中回收，选中的跳过/关闭按钮在 `ScanResult.release()` 中统一回收。顺带修复了 `performNodeClick` 中 `getParent()` 链未回收的问题。

**实测与对拍**：
- 200 节点文本分类：**~7~9 µs/次**（基线同输入 **218~340 µs**，**约 34~50 倍**，且零对象分配；Android 设备上单次 `scanPrompts` 更显著的收益来自省去大量 Binder 句柄泄漏与 GC 压力）。
- 对拍正确性：**1,320 万组**覆盖边界长度、5 种换行符、激励短语、数字组合的文本与原版结果 **0 差异**。
- 界面树对拍：**8,000 棵随机界面树、3,010,578 个节点**，扫描结果与原版 **100% 一致**，且每个节点**恰好被 recycle 一次**（0 次漏回收、0 次重复回收）。

### 5. 规则匹配与反射 Hook 热路径

**域名规则 (`DomainFilter` / `AdBlockRules`)**：
- 消除 `endsWith("." + domain)` 字符串拼接、`String.matches()` 正则现场编译、80+ 后缀串行循环；改为扁平开放寻址哈希表（后缀哈希一次扫描全部算出）+ 2,000 条外部规则的 Bloom 位图预筛 + 内置静态规则小表短路。
- 对拍 **2,258,432 组**输入（含大小写、端口、IPv6 括号、末尾点、连续空标签等畸形边界）与原版 **0 差异**；`enhanced=false` 开关状态同样通过 5 万组对拍。
- 混合域名判定从基线 **609 ns** 降至 **~93~105 ns**（同 JVM 同台对比 4.7x~5.7x），且热路径零字符串分配。
- `SocksRequest.isDomain()` / `resolveProtected()` 的 IPv4 判断去正则（`String.matches` → 纯字符扫描）：**~230 ns → ~31 ns**（约 7.5 倍），**277 ns → ~49 ns**。

**Gson 配置 Hook (`GsonAdConfigHooks`)**：
- 参数读取改用 `chain.getArg(1)`（Vector 的 `chain.getArgs()` 每次都会执行 `Collections.unmodifiableList(args.toMutableList())` 拷贝数组并创建两个 List 对象）。
- 非广告配置：类型检查结果用 `ConcurrentHashMap<Class<?>, Boolean>` 缓存，首次判定后 99% 普通 JSON 只花一次哈希查询就返回编译后的原方法，不再对非广告对象图做 `getFields()` 反射遍历。
- 广告配置：为每个类预编译 `booleanFields[]` 与 `childFields[]` 的 `ClassPlan` 缓存，缓存字段查找结果与无参构造器 `Constructor<?>`，不再每次拼 `类名#字段名` 字符串 key 或现场反射查构造器。嵌套模型补齐逻辑（`getOrCreate`）、深度 3 / 预算 256 遍历与字段开关语义保持 100% 一致（5,000 个随机对象图对拍完全一致）。
- 实测广告配置清理耗时：完整 Hook 流程从 **3,110 ns 降到 160 ns（19.4 倍）**；`disableAdConfig` 方法本身从 5,282 ns 降至 543 ns（9.7 倍）；非广告对象不再进入反射树扫描。

**其他 Root 热点**：
- `DragonAdHooks` / `XsFmHooks` 的 `checkAdAvailable` 改用 `ChainBooleanFilter`（走 `getArg` 零数组拷贝），位置计数缓存 `AtomicInteger` 不再每次拼 `"pos:" + position` 字符串装箱；非激励放行位不再无条件更新计数。
- `XsFmHooks` 剩余听书时长 getter 原本先执行 `chain.proceed()`（JNI 调用原方法查 SharedPreferences/数据库）再丢弃返回值，改为直接返回伪装时长常量；`ListenTimeAdFreeInfo` 字段写入缓存 `Field`（`Optional` 包裹支持字段缺失缓存），避免每次遍历继承链 `getDeclaredField`。
- `HongguoViewHooks` 的 `onMeasure` 检查先用 `measuredHeight != 0` 和父容器 ID 快速排除非目标 View，已确认广告类型只打一次日志（原版每次 attach 命中都拼接字符串写日志）。
- `ModuleLog` 状态文件写入从调用线程（常为 UI 主线程）同步 `mkdirs + stat + open/write/close` 改为投递到有界队列（`ArrayBlockingQueue(2048)`），由单独守护线程异步批量落盘，文件长度检查降为每秒一次。

### 6. 主界面与日志 IO

- 免 Root 主界面每秒定时器原本每次都 `Settings.Secure.getString`（跨进程 Binder 调用）+ `split(":")` 并每秒重建按钮 `GradientDrawable`。改为 `onResume` 查询一次无障碍设置、每秒用缓存状态；所有文字、颜色和背景只在内容变化时更新，消除每秒无效重绘和主线程 IPC。
- `LocalSocks5Server` 拦截日志计数仍 100% 精确（`AtomicLong`），但 logcat 输出限制为最多 250ms 一条，防止广告 SDK 疯狂重试打满 Binder log 缓冲区拖慢系统。

## 二、正确性验证汇总

| 验证项目 | 方法 / 规模 | 结果 |
| --- | --- | --- |
| 域名规则等价性 | 225.8 万组新旧对拍（含边界畸形域名、大小写、端口、IPv6 括号、开关切换） | 0 差异 |
| 文案匹配等价性 | 1,320 万组新旧对拍（含多组数字竞争、换行终止符、长度边界） | 0 差异 |
| 界面树扫描与节点回收 | 8,000 棵随机树、301 万节点新旧扫描对拍 + 逐节点回收计数 | 0 差异，每个节点精确 recycle 1 次 |
| Gson 广告配置清理 | 5,000 个随机对象图新旧执行结果与字段值全量比对 | 完全一致 |
| SOCKS5 网络端到端 | 广告域名秒拒、SNI 广告 0 字节外泄、32MB 随机数据逐字节回环、正常 SNI 透传 | 全部通过 |
| 项目单元测试 (JUnit) | `AdPromptMatcherTest` + `AdGuardPolicyTest` + 新增 `DomainFilterAndRulesTest` 共 22 项 | 全部通过 |
| 完整构建 | Root Debug/Release（R8 混淆）+ 免 Root Release（arm64-v8a / armeabi-v7a / x86_64 NDK + Lint） | BUILD SUCCESSFUL |

## 三、复现与边界说明

- 本次构建产物位置：`app/build/outputs/apk/release/app-release.apk` 与 `nonroot/build/outputs/apk/release/nonroot-release.apk`（未覆盖 `dist/` 下的历史发布包，避免破坏现有校验和与已发布文件）。
- 签名：两个 APK 均已用项目 `keystore.properties` 指定的 `dtou-jingyue.keystore`（别名 `androiddebugkey`，SHA-256 `BC:E1:6C:79:...`）正常签名，与该 keystore 之前打出的包签名一致，可直接覆盖安装；若手机上是不同签名的旧包则需先卸载。
- 本机未连接 Android 真机/模拟器（`adb devices` 为空），Root Hook 在手机端的实际帧率提升、以及开 `mapdns` 后的抓包表现，建议在你的手机上覆盖安装实测。Root 版修改 Hook 安装策略后仍需**强制停止宿主 App 再重启**生效。
- `mapdns` 缓存表容量设为 8,192 个域名映射，足够日常使用且内存占用约 1MB 级别；若 App 自身使用 DoH（应用内 HTTPS DNS）或写死 IP 直连，则仍由 SNI 首包嗅探与无障碍看护兜底。
