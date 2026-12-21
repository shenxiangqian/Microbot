# Microbot 启动包装器改动与交接说明

本文档记录 Microbot 正式启动入口、独立代理参数、异常关闭恢复弹窗处理以及 Jagex 角色启动参数的实现现状。目标是让后续新对话、其他 AI 或维护人员能够直接理解设计边界，避免重复分析或误改 RuneLite 上游入口。

文档中的账号、代理和 session 均为占位符，禁止把真实密码、session id 或其他凭据写入本文档、源码、测试或日志。

## 一、最终设计结论

项目新增了一个很薄的正式启动包装器：

```text
net.runelite.client.MicrobotLauncher
```

包装器只处理 Microbot 自己扩展的启动行为，然后继续调用原来的：

```text
net.runelite.client.MicrobotBootstrap.start(...)
```

当前实现遵守以下边界：

- 不修改 `RuneLite.java` 的参数定义和启动流程。
- 不修改 `ProxyConfiguration.java` 的代理实现。
- 不修改 `LoginManager.java`，Jagex 参数不会自动提交登录。
- 不修改 `JagexCredentials.java`，启动参数不会写入凭据文件或环境变量。
- 原有 RuneLite 参数通常继续转发；正式入口固定归一化 `--noupdate`，并将 `--sessionfile` 替换为本次独立临时目录里尚不存在的 session 路径，以跳过旧 RuneLite 账号会话恢复。
- 敏感的 Jagex 参数在调用 `MicrobotBootstrap.start()` 前移除，避免出现在 RuneLite 的启动参数日志中。
- 独立代理参数会转换成 RuneLite 已支持的单个 `-proxy=` 参数，由原代理实现继续处理。
- `--cpu-limit` 在其他初始化前通过独立 Windows Job Object 限制当前 JVM 的 CPU，
  不传时不加载对应原生接口，也不修改优先级或 CPU 亲和性。

## 二、启动流程

当前正式启动顺序如下：

```text
原始命令行参数
    ↓
CpuLimitLaunchArguments.parse(...)
    ├─ 提取并移除 --cpu-limit，范围 1～100
    └─ CpuLimitLaunchControl：尽早绑定当前进程的 Windows CPU 硬限额
    ↓
IndexLaunchArguments.parse(...)
    ├─ 提取 --index
    └─ 从待转发参数中删除该参数
    ↓
DisableSoundsLaunchArguments.parse(...)
    ├─ 提取 --disable-sounds
    └─ 从待转发参数中删除该开关
    ↓
LowDetailLaunchArguments.parse(...)
    ├─ 提取 --low-detail
    └─ 从待转发参数中删除该开关
    ↓
FpsLaunchArguments.parse(...)
    ├─ 提取动态 FPS 值
    └─ 从待转发参数中删除 --fps
    ↓
JagexLaunchArguments.parse(...)
    ├─ 提取 session/character/display name
    └─ 从待转发参数中删除这三个参数
    ↓
ScriptLaunchArguments.parse(...)
    ├─ 提取 --script 的严格脚本名称
    └─ 从待转发参数中删除 --script
    ↓
MicrobotLauncher.rewriteArguments(...)
    ├─ 提取独立的 --proxy-* 参数
    └─ 转换成 RuneLite 已支持的 -proxy=socks5://...
    ↓
StartupPolicyLaunchControl
    ├─ 确保 --noupdate，不重复添加
    ├─ 用本次临时 session 路径替换原 --sessionfile
    └─ 引导器执行期间跳过 Microbot 在线目录初始化
    ↓
MicrobotBootstrap.start(过滤和转换后的参数)
    ↓
RuneLite 客户端完成初始化并返回
    ↓
解除启动期间的在线目录初始化限制，不自动补拉目录
    ↓
启动后控制
    ├─ IndexLaunchControl：应用窗口标题
    ├─ FpsLaunchControl：配置并启动 FPS Control
    ├─ LowDetailLaunchControl：配置并启动 Low Detail
    ├─ JagexLaunchLogin：仅切换 Jagex 角色，不提交登录
    └─ DeferredExternalPluginsLaunchControl：就绪后加载本地外部 JAR
```

调用顺序不能随意交换。Jagex 参数必须先移除，避免进入通用参数解析。自定义引导器只记录启动参数数量，不记录参数原文或 JVM 参数。Jagex 角色切换必须在 `MicrobotBootstrap.start()` 返回后进行，因为此时 Guice Injector、客户端线程和 Jagex 认证服务才可用。

调用引导器前，启动器关闭托盘图标，并在指定 `--disable-sounds` 时尝试启用 Windows 进程级静音。启动策略不新增用户开关；已有 `--sessionfile` 会被明确替换，`--` 分隔符及后续文本保留。这里处理的 RuneLite 账号会话与 Jagex 游戏登录的 `--session-id` 无关，默认 `.runelite/session` 文件保持不动、不读取，其他本地配置和本地 JAR 继续使用原位置。

成功启动后，本次临时 session 目录保留整个进程，手动登录 RuneLite 账号只写入该临时文件；启动失败或进程正常退出时清理本次私有文件。`DeferredMicrobotPluginManager` 仅在启动范围内跳过 `init()`，之后 Plugin Hub 手动刷新仍可联网。完整边界见 [外部脚本启动流程中的启动在线策略](EXTERNAL_PLUGIN_STARTUP_ZH.md#启动阶段的在线工作策略)。这不关闭全部联网，也不保证特定 CPU 降幅。

## 三、正式入口和构建配置

### 3.1 Gradle 和发布 JAR

`runelite-client/build.gradle.kts` 中以下入口已经从 `net.runelite.client.RuneLite` 改为 `net.runelite.client.MicrobotLauncher`：

- `:client:run`
- `:client:runDebug`
- `:client:runTest`
- shaded/release JAR Manifest 的 `Main-Class`

`RuneLite` 仍然是可直接调用的上游兼容入口，但直接调用它会绕过本文档中的独立代理参数、恢复弹窗关闭、Jagex 启动参数和本次临时 RuneLite 会话等包装策略。

### 3.2 IDE 运行配置

以下 IntelliJ 运行配置也已经切换到 `MicrobotLauncher`：

- `.run/Microbot.run.xml`
- `.run/Runelite with proxy.run.xml`

这两个文件的 `PROGRAM_PARAMETERS` 也有本地调整。参数中可能包含代理凭据，因此本文档不记录具体值。维护时不得把真实代理密码或 session 复制进文档、测试输出或聊天记录；提交前也应检查运行配置是否意外包含敏感信息。

## 四、异常关闭后的恢复弹窗

`MicrobotLauncher.main()` 在调用 RuneLite 前执行：

```java
System.setProperty("microbot.recovery.prompt", "false");
```

效果是：客户端上一次非正常关闭时，第二次通过正式包装入口启动不会显示 `Microbot recovery` 选择弹窗，而是按正常模式继续启动。

该设置只关闭交互弹窗，不删除或绕过整个恢复系统：

- `StartupRecovery` 仍会记录当前 session 是否正常结束。
- 显式传入的 `--safe-mode` 仍然有效。
- 已存在的“下次使用安全模式”请求仍然有效。
- 启动恢复日志和 shutdown hook 仍然保留。

如果绕过正式入口，直接运行 `RuneLite.main()` 或 `MicrobotBootstrap.start()`，包装器设置不会执行，恢复弹窗行为仍按对应入口的当前逻辑决定。

## 五、独立代理参数

### 5.1 参数接口

支持以下参数：

```text
--proxy-type socks5
--proxy-host proxy.example
--proxy-port 1080
--proxy-user example-user
--proxy-pass "example-password"
```

也支持等号形式：

```text
--proxy-type=socks5
--proxy-host=proxy.example
--proxy-port=1080
```

规则如下：

- `--proxy-type`、`--proxy-host`、`--proxy-port` 在使用独立代理参数时必填。
- `--proxy-type` 只接受 `socks` 或 `socks5`，两者最终都转换成 `socks5://`。
- 端口必须为 `1` 到 `65535`。
- 用户名和密码必须同时提供或同时省略。
- 每个独立代理参数只能出现一次。
- 不允许把独立 `--proxy-*` 参数与原有 `-proxy`/`--proxy` 参数混用。
- IPv6 主机在生成 URI 时会自动补方括号。

### 5.2 转换结果

包装器最终生成 RuneLite 原来已经支持的参数：

```text
-proxy=socks5://example-user:example-password@proxy.example:1080
```

用户名和密码不是直接拼接。实现会按 UTF-8 字节对 URI user-info 中非 RFC 3986 unreserved 字符进行百分号编码，因此 `!`、`@`、`#`、冒号、非 ASCII 字符等不会破坏 URI 结构。

转换后的参数仍由 RuneLite 的 `ProxyConfiguration.setupProxy(...)` 处理，所以没有复制或分叉上游代理逻辑。

### 5.3 代理功能的已知安全边界

- 包装器不会把原始的五个独立参数继续传给 RuneLite，但合成后的 `-proxy=socks5://user:pass@host:port` 仍包含代理凭据，并且 RuneLite 当前会记录收到的启动参数。因此，现阶段代理凭据仍可能出现在 RuneLite 日志中。这是为了保持 `RuneLite.java` 和 `ProxyConfiguration.java` 不变而接受的已知限制。
- 操作系统进程列表、IDE 运行配置或启动脚本也可能暴露命令行中的代理凭据。
- 若后续需要更高安全性，建议新增凭据文件、标准输入或其他秘密注入方式，而不是把真实密码长期保存在 `.run` 文件中。

## 六、Jagex 角色启动参数

按角色隔离 Jagex 本地文件并共享游戏资源缓存，见 [账号目录隔离 Agent](ACCOUNTS_AGENT_ZH.md)。该功能使用独立的启动 Agent 和 `--accounts-root`，保留本节现有的初始化后角色选择流程。

### 6.1 参数接口

支持以下参数：

```text
--session-id <Jagex session id>
--character-id <角色 id>
--display-name "<角色名>"
```

其中：

- `--session-id` 必填。
- `--character-id` 必填。
- `--display-name` 可选。
- 支持 `--参数 值` 和 `--参数=值` 两种形式。
- 每个参数只能出现一次。
- 只提供 `--display-name` 或只提供两个必填参数中的一个会被拒绝。

### 6.2 角色名补全

如果提供了 `--display-name`，包装器直接使用该值，不额外查询角色列表。

如果省略 `--display-name`，`JagexLaunchLogin` 会在 RuneLite 初始化完成后：

1. 从 Injector 获取 `JagexAuthClient`。
2. 使用 `session-id` 调用 Jagex accounts API。
3. 按 `character-id` 匹配 `Account.accountId`。
4. 取得对应的 `displayName`。
5. 调用 `JagexAuthService.switchJagexAccount(sessionId, characterId, displayName)`。

`JagexAuthService` 会把真正的客户端操作调度到客户端线程，包装器本身不会直接跨线程修改客户端。

### 6.3 登录行为边界

本功能只选择 Jagex 角色并停留在登录界面，明确不执行以下行为：

当启动参数包含 `--character-id` 时，包装器还会在调用 `MicrobotBootstrap.start()` 前设置
`microbot.hwid.character-id` JVM 属性。已通过 `-javaagent` 附加的 `hwid-agent`
会优先使用该值作为 `jx/<character-id>` 身份键，为不同角色隔离设备 ID 和
`random.dat`；`session-id` 不会传递给 Agent。未附加 Agent 时该属性没有副作用。

- 不调用 `LoginManager.login()`。
- 不模拟 Enter 或鼠标点击。
- 不自动选择世界。
- 不自动进入游戏。
- 不把 session 导入账号存储或配置 profile。
- 不写入 `credentials.properties`。

如果项目中原本启用的自动登录插件随后接管登录，那属于插件既有行为，不是 `JagexLaunchLogin` 主动提交。

### 6.4 当前未实现的错误策略

当前需求假定 session 和 character id 都有效，因此没有加入完整的用户界面错误处理、重试或回退策略：

- session 失效时，Jagex API 异常按当前调用链向上传播。
- 省略角色名且找不到 character id 时，抛出不包含凭据的 `IllegalArgumentException`。
- 不会回退到已保存的其他 Jagex 账号。
- 不会自动改用 legacy 用户名/密码登录。

后续若增加错误策略，应保持错误消息不包含 session id，并明确决定是继续停留在普通登录界面还是终止启动流程。

### 6.5 已知限制

- 不要把新 Jagex 参数和 RuneLite 原有的 `--character` 参数同时使用。原有 `setCharacter()` 会异步从保存的 Jagex session 中选择角色，与包装器的角色选择存在竞态；当前没有增加冲突检测。
- 命令行中的 session id 仍可能被操作系统进程查询工具看到。包装器只能保证它不会继续进入 RuneLite 的启动参数日志。
- `--display-name` 省略时需要网络访问 Jagex accounts API，查询发生在 RuneLite UI 初始化完成之后。
- 当前凭据只保存在本 JVM 内存中，不会成为后续自动重登的持久账号来源。

## 七、FPS 启动参数

### 7.1 参数接口

支持以下两种形式：

```text
--fps 10
--fps=10
```

FPS 值是动态的，允许范围与 FPS Control 插件配置一致，为 `1` 到 `360`。重复参数、非整数或超出范围的值会在 RuneLite 启动前被拒绝。不传 `--fps` 时完全保持原有 FPS Control 状态。

### 7.2 启动后行为

`FpsLaunchArguments` 会在调用 `MicrobotBootstrap.start()` 前移除 `--fps`，避免 RuneLite 因未知参数而拒绝启动。RuneLite 初始化完成后，`FpsLaunchControl` 会：

1. 从 Injector 获取 `ConfigManager` 和 `PluginManager`。
2. 从已加载的核心插件中找到 `FpsPlugin`。
3. 持久写入以下配置：

```text
fpscontrol.limitFps=true
fpscontrol.maxFps=<启动参数值>
fpscontrol.maxFpsUnfocused=<启动参数值>
```

4. 将 FPS Control 插件标记为启用。
5. 在 Swing EDT 上启动插件；如果插件已经运行，配置变更事件会立即重新加载目标 FPS。
6. 调用 `ConfigManager.sendConfig()`，确保插件启用状态和 FPS 数值保存到当前配置。

同步写入 `maxFpsUnfocused` 是为了防止用户原本启用了未聚焦限帧时，窗口失焦后切换到旧数值。不会修改 `limitFpsUnfocused` 或 `drawFps`，因此未聚焦开关和 FPS 指示器显示偏好保持不变。

该参数表示最高目标帧率。硬件或系统无法达到目标时，FPS Control 不能保证实际帧率精确等于设置值。

### 7.3 实现边界

- 不修改 `FpsPlugin.java`、`FpsConfig.java` 或 RuneLite 核心入口。
- 插件启停遵守 `PluginManager` 的 EDT 约束。
- 配置通过正常 `ConfigManager` API 写入并持久化。
- 后续不带 `--fps` 启动时，仍会保留上一次写入的插件启用状态和 FPS 数值。

## 八、Low Detail 启动参数

### 8.1 参数接口

Low Detail 使用无值开关：

```text
--low-detail
```

不支持 `--low-detail=true` 或其他带值形式。重复提供该开关会在 RuneLite 启动前被拒绝。不传参数时完全保持用户当前的 Low Detail 配置和插件启用状态。

### 8.2 启动后行为

界面中名为 “Low Detail” 的核心插件实际类名是 `LowMemoryPlugin`。RuneLite 初始化完成后，`LowDetailLaunchControl` 会：

1. 从 Injector 获取 `ConfigManager` 和 `PluginManager`。
2. 从已加载的核心插件中找到 `LowMemoryPlugin`。
3. 持久写入 `lowmemory.lowDetail=true` 和 `lowmemory.hideLowerPlanes=true`。
4. 将 Low Detail 插件标记为启用。
5. 在 Swing EDT 上启动插件。
6. 调用 `ConfigManager.sendConfig()`，立即保存配置和插件启用状态。

该开关同时启用低细节和“隐藏较低楼层”，对齐 `D:\MicrobotNew` 的参数效果。
如果插件已经运行，`ConfigChanged` 会让插件通过客户端线程应用低细节模式；楼层裁剪
继续由原插件在 `BeforeRender` 中处理。

### 8.3 实现边界

- 不修改 `LowMemoryPlugin.java` 或 `LowMemoryConfig.java`。
- 插件启停遵守 `PluginManager` 的 EDT 约束。
- 实际游戏客户端的内存模式修改继续由原插件通过 `ClientThread` 执行。
- 后续不带 `--low-detail` 启动时，仍会保留本次持久写入的插件启用状态、
  `lowDetail=true` 和 `hideLowerPlanes=true`。用户可以通过 Low Detail 配置手动调整。

## 九、Disable Sounds 启动参数

### 9.1 参数接口

整个客户端的进程声音使用无值开关关闭：

```text
--disable-sounds
```

不支持 `--disable-sounds=true` 或其他带值形式。重复提供会在 RuneLite 启动前被拒绝。
不传该参数时，包装器不启动进程静音控制器。

### 9.2 静音范围

`DisableSoundsLaunchControl` 在 RuneLite 初始化前启动 Windows Core Audio 进程静音，
覆盖当前 JVM 的游戏声音、RuneLite 通知声音及直接使用 Java/系统音频接口的插件声音。
音频设备正常时，控制器在客户端启动前创建默认音频会话并将其静音。

该功能只关闭声音，不关闭桌面通知、弹窗或其他可视提醒；不会持久修改游戏音量或
RuneLite 通知配置。具体实现见本文的“Windows 进程级静音”小节。

### 9.3 实现边界

- 当前仅支持 Windows，静音作用于当前 JVM 进程，不影响其他客户端或系统音量。
- 不修改 `RuneLite.java`，不再注册声音事件拦截器，也不把游戏内三类音量归零。
- 静音属于当前进程的运行控制，需要每次启动继续传入 `--disable-sounds`。
- 启动器最多等待首次静音初始化 3 秒。设备或音频服务不可用时，客户端立即继续启动，控制器在后台重试。静音生效前可能短暂出声。

## 十、源码和测试文件清单

### 10.1 新增源码

```text
runelite-client/src/main/java/net/runelite/client/MicrobotLauncher.java
runelite-client/src/main/java/net/runelite/client/launcher/CpuLimitLaunchArguments.java
runelite-client/src/main/java/net/runelite/client/launcher/CpuLimitLaunchControl.java
runelite-client/src/main/java/net/runelite/client/launcher/WindowsProcessCpuLimitController.java
runelite-client/src/main/java/net/runelite/client/launcher/DisableSoundsLaunchArguments.java
runelite-client/src/main/java/net/runelite/client/launcher/DisableSoundsLaunchControl.java
runelite-client/src/main/java/net/runelite/client/launcher/FpsLaunchArguments.java
runelite-client/src/main/java/net/runelite/client/launcher/FpsLaunchControl.java
runelite-client/src/main/java/net/runelite/client/launcher/JagexLaunchArguments.java
runelite-client/src/main/java/net/runelite/client/launcher/JagexLaunchLogin.java
runelite-client/src/main/java/net/runelite/client/launcher/LowDetailLaunchArguments.java
runelite-client/src/main/java/net/runelite/client/launcher/LowDetailLaunchControl.java
runelite-client/src/main/java/net/runelite/client/launcher/WindowsProcessAudioMuteController.java
```

职责：

- `MicrobotLauncher`：正式入口；关闭恢复弹窗；协调 Jagex 参数过滤、代理参数转换、RuneLite 启动和启动后角色选择。
- `CpuLimitLaunchArguments`：解析并移除 `--cpu-limit`，校验整数 `1～100`。
- `CpuLimitLaunchControl`：尽早应用限额并持有控制器到 JVM 退出。
- `WindowsProcessCpuLimitController`：创建独立匿名 Windows Job，核验 CPU 硬限额后绑定当前进程。
- `DisableSoundsLaunchArguments`：解析并移除无值的 `--disable-sounds` 开关。
- `DisableSoundsLaunchControl`：根据参数启动并持有 Windows 进程静音控制器，处理控制器启动失败。
- `FpsLaunchArguments`：解析并移除 `--fps`，校验 `1–360` 的动态数值。
- `FpsLaunchControl`：持久写入 FPS Control 配置，并在 EDT 上启用和启动插件。
- `JagexLaunchArguments`：只负责 Jagex 参数解析、组合校验和生成过滤后的参数副本；`toString()` 不输出 session 或角色名。
- `JagexLaunchLogin`：启动后补全角色名并调用现有 Jagex 角色切换服务；不提交登录。
- `LowDetailLaunchArguments`：解析并移除无值的 `--low-detail` 开关。
- `LowDetailLaunchControl`：持久启用低细节和下层隐藏，并在 EDT 上启动 `LowMemoryPlugin`。
- `ScriptLaunchArguments`：解析并移除 `--script`，保留脚本名称的原始大小写。
- `ScriptLaunchControl`：把一次性脚本启动请求交给默认启用的 Minimal Microbot Toolbar。
- `WindowsProcessAudioMuteController`：尝试在启动前创建静音会话，处理后台重试并维护当前进程后续音频会话的静音。

### 10.2 新增测试

```text
runelite-client/src/test/java/net/runelite/client/MicrobotLauncherTest.java
runelite-client/src/test/java/net/runelite/client/launcher/DisableSoundsLaunchArgumentsTest.java
runelite-client/src/test/java/net/runelite/client/launcher/DisableSoundsLaunchControlTest.java
runelite-client/src/test/java/net/runelite/client/launcher/WindowsProcessAudioMuteControllerTest.java
runelite-client/src/test/java/net/runelite/client/launcher/FpsLaunchArgumentsTest.java
runelite-client/src/test/java/net/runelite/client/launcher/FpsLaunchControlTest.java
runelite-client/src/test/java/net/runelite/client/launcher/JagexLaunchArgumentsTest.java
runelite-client/src/test/java/net/runelite/client/launcher/JagexLaunchLoginTest.java
runelite-client/src/test/java/net/runelite/client/launcher/LowDetailLaunchArgumentsTest.java
runelite-client/src/test/java/net/runelite/client/launcher/LowDetailLaunchControlTest.java
runelite-client/src/test/java/net/runelite/client/launcher/ScriptLaunchArgumentsTest.java
runelite-client/src/test/java/net/runelite/client/launcher/ScriptLaunchControlTest.java
```

覆盖范围：

- 带认证和不带认证的 SOCKS5 参数转换。
- Disable Sounds 开关过滤、重复和带值形式校验。
- 未启用静音参数时不初始化 Windows 音频接口。
- 音频设备缺失、首次初始化超时、退避重试、恢复后再次断开、关闭时中断等待，以及原生错误时继续启动。
- 音频会话通知与缓存的去重、条件静音、失效/停止释放、迟到回调和本地 COM 回调表。
- 代理用户名、密码中特殊字符的百分号编码。
- IPv4/主机、端口、代理类型、参数缺失、重复和混用校验。
- FPS 参数过滤、等号形式、范围边界、重复和非法值校验。
- FPS Control 配置持久化、插件启用和启动调用顺序。
- Jagex 敏感参数从 RuneLite 参数中删除。
- `--display-name` 可选行为。
- 角色名直接使用与按 character id 查询补全。
- 传给 `JagexAuthService` 的 session、character id 和 display name 是否正确。
- `toString()` 不泄露 session 或角色名。
- Low Detail 开关过滤、重复和带值形式校验。
- `lowmemory.lowDetail=true` 与 `hideLowerPlanes=true` 持久写入，以及插件启用和启动顺序。

### 10.3 修改的配置和说明文件

```text
.run/Microbot.run.xml
.run/Runelite with proxy.run.xml
runelite-client/build.gradle.kts
runelite-client/README.md
docs/README.md
docs/INDEX.md
docs/MICROBOT_LAUNCHER_ZH.md
```

其中 `.run` 文件里的具体程序参数属于本地运行配置，不是功能接口的唯一事实来源；参数约定以本文档和启动包装器源码为准。

### 10.4 明确未修改的核心文件

```text
runelite-client/src/main/java/net/runelite/client/RuneLite.java
runelite-client/src/main/java/net/runelite/client/ProxyConfiguration.java
runelite-client/src/main/java/net/runelite/client/plugins/microbot/util/security/LoginManager.java
runelite-client/src/main/java/net/runelite/client/plugins/microbot/util/security/JagexCredentials.java
runelite-client/src/main/java/net/runelite/client/plugins/fps/FpsPlugin.java
runelite-client/src/main/java/net/runelite/client/plugins/fps/FpsConfig.java
runelite-client/src/main/java/net/runelite/client/plugins/lowmemory/LowMemoryPlugin.java
runelite-client/src/main/java/net/runelite/client/plugins/lowmemory/LowMemoryConfig.java
```

后续维护应优先继续通过包装器扩展参数。只有当需求确实需要改变 RuneLite 生命周期、自动登录或持久凭据模型时，才考虑修改这些核心文件。

## 十一、验证记录和常用命令

本次实现已经完成以下验证：

- 启动包装器相关的 36 个定向单元测试通过。
- `:client:compileJava` 通过。
- `:client:checkstyleMain` 通过。
- `:client:assemble` 通过。
- 生成的发布 JAR 已确认包含当前新增的启动包装和控制类。
- JAR Manifest 已确认为 `Main-Class: net.runelite.client.MicrobotLauncher`。

后续修改至少执行：

```powershell
.\gradlew.bat :client:runUnitTests `
  --tests net.runelite.client.MicrobotLauncherTest `
  --tests net.runelite.client.launcher.DisableSoundsLaunchArgumentsTest `
  --tests net.runelite.client.launcher.DisableSoundsLaunchControlTest `
  --tests net.runelite.client.launcher.WindowsProcessAudioMuteControllerTest `
  --tests net.runelite.client.launcher.FpsLaunchArgumentsTest `
  --tests net.runelite.client.launcher.FpsLaunchControlTest `
  --tests net.runelite.client.launcher.JagexLaunchArgumentsTest `
  --tests net.runelite.client.launcher.JagexLaunchLoginTest `
  --tests net.runelite.client.launcher.LowDetailLaunchArgumentsTest `
  --tests net.runelite.client.launcher.LowDetailLaunchControlTest

.\gradlew.bat :client:compileJava :client:checkstyleMain
.\gradlew.bat :client:assemble
```

注意：本项目的 `:client:test` 任务被禁用，定向单元测试必须使用 `:client:runUnitTests`。

## 十二、后续扩展规范

以后新增启动参数时，优先遵守以下规则：

1. Microbot 专用参数放在 `MicrobotLauncher` 或 `net.runelite.client.launcher` 下的独立参数类中。
2. 不要为了增加包装参数而直接扩展 `RuneLite.java` 的 OptionParser。
3. 能转换成 RuneLite 现有参数的功能，继续采用“解析 → 校验 → 转换 → 转发”的方式。
4. 敏感参数必须在调用 `MicrobotBootstrap.start()` 前移除，不得出现在日志、异常文本或对象 `toString()` 中。
5. 参数解析与业务执行分离，保证解析器可以用纯单元测试覆盖。
6. 需要客户端服务的动作必须等 RuneLite 初始化完成，并通过 Injector 获取现有服务。
7. 客户端状态修改必须由 `ClientThread` 或已有服务调度，禁止阻塞客户端线程。
8. 若未来需要自动进入游戏，应新增明确的 opt-in 参数并复用 `LoginManager` 的世界选择、节流和登录界面处理；不要把自动提交偷偷加入当前角色选择语义。
9. 若未来需要可靠的重登，应设计内存凭据桥接或 profile 集成，而不是临时写明文 `credentials.properties`。
10. 新增参数后同步更新本文档和对应单元测试。

## 十四、外部脚本自动启动参数

支持以下两种形式：

```text
--script "脚本显示名称"
--script=脚本内部名称
```

行为规则：

- 参数值采用区分大小写的完整匹配，不支持前缀、包含或模糊匹配。
- 同时匹配 `PluginDescriptor.name` 和 `PluginDescriptor.internalName`。
- 当 `internalName` 为空时，使用插件类的简单类名作为内部名称，与脚本列表现有显示规则一致。
- 只匹配从外部 JAR 加载、`isExternal=true` 且未隐藏的脚本。
- 客户端主窗口可见、游戏引擎就绪且启动参数应用完成后，才统一加载外部 JAR，再使用新 ClassLoader 中的插件实例进行匹配。加载期间不会提前消费 `--script` 请求。
- 匹配成功后直接使用已经保存的脚本配置启动，不打开配置界面，也不等待登录完成。
- 找不到脚本时只记录警告并保留客户端；多个脚本精确匹配时记录歧义错误并且一个都不启动。
- 外部 JAR 扫描失败、需要重启才能加载或插件启动失败时只记录错误，不显示弹窗，也不关闭客户端。
- 如果其他外部脚本已经处于活动状态，为避免同时运行多个脚本和工具栏接管错误，本次自动启动会记录错误并放弃启动。
- 启动请求只消费一次，不会在工具栏刷新或插件状态同步时重复启动。

实现不修改上游启动、管理器或本地插件面板源码。`MicrobotLauncher` 移除 `--script` 后交给自定义 `MicrobotBootstrap`，通过 Guice 将原管理器类型绑定到继承实现，仍复用原 `RuneLite.start()`；一次性脚本请求通过 `ScriptLaunchControl` 交给 `ExternalScriptLaunchController`。

外部 JAR 的延迟加载、保存启用状态恢复、失败处理和外部脚本初始化约定，见 [外部脚本启动流程](EXTERNAL_PLUGIN_STARTUP_ZH.md)。

## 十五、隐藏右侧列表中的外部脚本

默认启用的 Minimal Microbot Toolbar 会隐藏右侧 Microbot 脚本列表中从 JAR 加载且 `PluginDescriptor.isExternal=true` 的脚本行。

实现位置：

```text
runelite-client/src/main/java/net/runelite/client/plugins/microbot/minimaltoolbar/ExternalScriptListVisibilityController.java
```

实现边界：

- 不修改 `MicrobotPluginListPanel` 或 `MicrobotPluginListItem` 上游源码。
- 从当前 Swing 布局容器中移除外部脚本行，但不从内部插件列表模型删除脚本。
- 监听列表组件的动态新增，JAR 热更新、列表重建或配置档案切换后创建的新行会继续隐藏。
- 初次发现后缓存组件并监听容器增删；只处理新增子树，不再定时重复扫描完整列表。
- 外部脚本行已从 `DynamicGridLayout` 容器移除，因此不会留下空白占位。
- 插件关闭时解除组件监听，并调用现有 `rebuildPluginList()` 恢复完整列表。
- 内部模型保留，因此外部脚本选择弹窗、配置界面、`--script`、启动、暂停、停止、重启和 JAR 热更新功能保持不变。
- 搜索和筛选的内部统计仍可能包含不可见的外部脚本；这是避免修改上游列表模型所接受的边界。

## 十三、交接检查清单

后续 AI 或维护人员开始工作前应确认：

- 正式入口仍是 `MicrobotLauncher`。
- `RuneLite.java` 和 `ProxyConfiguration.java` 没有为了这些参数被分叉修改。
- 代理密码经过 user-info 百分号编码。
- `--fps` 仍通过 FPS Control 插件实现，并在 EDT 上启用插件。
- FPS 启动值仍写入全局和未聚焦目标，且持久保存。
- `--disable-sounds` 在 RuneLite 启动前尝试静音当前进程，游戏音量和通知配置由原有设置控制。
- 静音控制器不会修改其他进程的音频会话，停止时正确释放监听和 COM 引用。
- `--low-detail` 同时强制 `lowmemory.lowDetail=true` 和 `hideLowerPlanes=true`。
- Low Detail 插件仍在 EDT 上启动，客户端内存模式仍由原插件通过客户端线程修改。
- Jagex session 参数没有传给 `MicrobotBootstrap.start()`。
- Jagex 角色切换仍然只停留在登录界面。
- 没有把真实凭据加入文档、测试或日志。
- 没有与现有 `--character` 参数形成未处理的竞态。
- 相关单元测试、编译、Checkstyle 和 assemble 均通过。

## `--disable-sounds`：Windows 进程级静音

启用方式：

```text
--disable-sounds
```

实现位置：

- `MicrobotLauncher` 在调用 `MicrobotBootstrap.start(...)` 前启动进程音频静音。
- `DisableSoundsLaunchControl` 按启动参数启动并持有控制器，静音初始化失败时允许客户端继续启动。
- `WindowsProcessAudioMuteController` 使用项目已有的 JNA 调用 Windows Core Audio。
- 控制器先创建并静音当前 JVM 的默认音频会话，再注册新音频会话通知。
  通知到达时按进程 ID 筛选，只缓存并静音属于当前 JVM 的会话。
- 已缓存的会话读取当前静音状态，只有被取消静音时才再次调用 `SetMute(true)`；
  不再每 50 毫秒枚举默认设备的所有进程音频会话、无条件重复写入静音。
- 新会话通知可用时，全量会话枚举降低为每 10 秒一次的补充检查；通知注册失败时
  回退原 50 毫秒发现周期。这个周期只用于已连接设备上的会话发现。
- 会话失效时释放缓存引用；停止时解除通知、释放 COM 引用并终止后台控制循环。
- 整个实现不修改 `RuneLite.java`，也不再修改游戏音量配置、RuneLite 通知配置或消费声音事件。

行为说明：

- 该参数目前仅支持 Windows。
- 首次初始化及时成功时，静音覆盖 Splash、配置加载、游戏加载以及客户端运行阶段。
- 只静音当前客户端进程，不影响系统和其他应用。

### 静音初始化失败与恢复

- 启动器最多等待首次初始化 3 秒。默认播放设备或 Windows 音频服务不可用时，启动器收到失败结果后立即继续启动。等待超时后，原工作线程继续处理尚未完成的初始化。
- 遇到可恢复的失败时，工作线程释放本次申请的音频资源，依次等待 5、15、30、60 秒后重试。持续失败时每 60 秒重试一次。成功后重新静音当前进程并恢复音频会话监听。设备恢复到静音生效之间可能短暂出声。
- 每轮连续失败只记录一次警告，有 Windows 返回码时附带十六进制 `HRESULT`。静音恢复后记录一条 `INFO`。
- JNA 加载失败或发生原生内存访问错误时，控制器停止本次进程的静音尝试，客户端继续运行，此时可能有声音。

## 固定关闭系统托盘图标

`MicrobotLauncher` 启动时会固定执行托盘图标关闭逻辑，不需要额外启动参数。

实现位置：

- `DisableTrayIconLaunchControl` 在 `MicrobotBootstrap.start(...)` 前运行。
- 启动控制器将旧配置和 `microbot-profiles` 下现有配置档案中的
  `runelite.trayIcon` 设置为 `false`。
- 配置文件通过临时文件和原子替换写入，并使用配置档案锁避免与其他客户端同时保存发生冲突。
- 不修改 `RuneLite.java`、`ClientUI.java` 或 RuneLite 的托盘创建逻辑。
- 原有其他配置保持不变；托盘通知会因为没有托盘图标而自动跳过。

该行为是固定启用的。通过 `MicrobotLauncher` 启动的客户端不会创建系统托盘图标。

## 十六、全局自然鼠标速度服务

项目提供隐藏且始终启用的全局自然鼠标速度服务。该服务不修改
`NaturalMouse.java`、`Script.java`、`Microbot.java` 或现有 `Rs2XXX` 工具类。

外部脚本调用：

```java
MouseSpeedService.setSpeed(80);
```

恢复 Microbot 原始自然鼠标速度：

```java
MouseSpeedService.reset();
```

行为规则：

- 速度范围为 `1-100`，数值越大移动越快；范围外的值会抛出
  `IllegalArgumentException`。
- 没有调用 `setSpeed()` 时不设置默认速度，原始 `SpeedManager` 的结果原样返回。
- 显式设置 `50` 时移动持续时间与原始结果相同；`1` 约为原持续时间的八倍，
  `100` 约为原持续时间的 `0.10` 倍。两端采用指数曲线过渡，端点理论持续时间
  相差约八十倍。
- 只调整自然轨迹的持续时间，不改变 Flow、噪声、偏移、overshoot、疲劳或活动强度。
- 设置对整个客户端的 `NaturalMouse` 全局生效，包括通过 `Rs2Inventory`、
  `Rs2Npc`、`Rs2Tile` 和 `VirtualMouse` 等工具间接产生的自然鼠标移动。
- 项目硬性限制同一时间只运行一个脚本，因此公开 API 不需要传入 `Script` 或 `this`。
- 自定义脚本控制器会在启动、停止、重启和关闭控制器时清除旧速度。
- 隐藏插件会监控外部脚本运行状态；脚本自行停止或 JAR 卸载后会自动恢复原始速度。

实现位置：

```text
runelite-client/src/main/java/net/runelite/client/plugins/microbot/mousespeed/
```

实现方式：

- `MouseSpeedPlugin` 是隐藏、always-on 的核心插件。
- 插件启动时将 `Microbot.naturalMouse` 替换为
  `SpeedControlledNaturalMouse`，关闭时恢复原实例。
- `SpeedControlledNaturalMouse` 继承现有 `NaturalMouse`，仅重写公开的
  `getFactory()`，不会复制或修改上游鼠标移动逻辑。
- `DelegatingSpeedManager` 包装每个工厂原本的 `SpeedManager`；活动强度或疲劳变化导致
  工厂重建后，会自动包装新的速度管理器。

## 十七、内嵌日志框定制插件

项目新增默认启用的普通 RuneLite 插件 `Console Customizer`，用于定制客户端下方的
内嵌日志框。插件显示在插件列表中，并提供以下可持久化的配置项：

```text
显示日志等级（默认关闭）
显示日志类名（默认关闭）
启用关键词过滤（默认关闭）
过滤关键词（默认空，每行一个）
区分大小写（默认关闭）
```

默认日志格式为：

```text
14:18:37 ToolbarButtons: 已恢复用户输入。
```

勾选配置后可以分别增加日志等级和产生日志的类名；未被关键词过滤的异常堆栈完整保留。配置变更只
影响后续产生的日志，不重新格式化日志框中已经存在的文本。

关键词过滤的使用方式：

1. 在 `Console Customizer` 配置中填写“过滤关键词”，例如每行分别填写 `Heartbeat`
   和 `周期检查`，输入后点击其他控件，让现有配置面板保存内容。
2. 开启“启用关键词过滤”。日志正文或异常堆栈包含任意一个关键词，就隐藏该条完整
   Logback 事件（包括所有堆栈行）。正文使用参数替换后的内容，因此 `log.info("状态：{}", value)`
   中实际输出的 `value` 也参与匹配；时间、等级和日志类名前缀不参与匹配。
3. 默认忽略大小写；开启“区分大小写”后精确区分。关键词使用普通包含判断，`.*`、
   `[test]` 等按字面文本处理，不是正则表达式；空行和首尾空格忽略。

该过滤只作用于客户端下方日志框中新产生的 Logback 日志，日志文件和终端输出继续保留；
`System.out.println(...)` 暂不处理。修改关键词、切换大小写或关闭过滤后，对之后产生的
日志生效；既有历史文本不重新过滤，已经被过滤的事件也不会补回日志框。

实现位于插件内部的 `ConsoleLogKeywordFilter`。过滤规则通过不可变快照共享给日志线程，
配置变化无需重启插件。`LevelAwarePatternLayout` 在格式化和登记颜色之前判断是否隐藏，
命中时返回空字符串，不产生空白占位，也不残留待匹配的颜色记录。该逻辑没有修改全局
Logger、文件 Appender 或标准输出流；关闭插件会恢复日志框原来的布局。

日志框会根据 Logback 事件的真实等级给整行着色，颜色不依赖日志文本中是否显示
等级字段：

- `TRACE`、`DEBUG`：灰色。
- `INFO`：日志框原本的普通文字颜色。
- `WARN`：橙黄色。
- `ERROR`：红色；同一事件的完整多行异常堆栈（包括所有 `at ...` 行）也保持红色。
- `System.out.println(...)` 等没有 Logback 等级的普通输出：日志框原本的普通文字颜色。

`LevelAwarePatternLayout` 在格式化日志时保留真实等级，
`ConsoleLogColorRegistry` 再把最终格式化文本与 Swing 文档字符范围关联，因此关闭
“显示日志等级”不会影响颜色。日志框裁剪头部内容或执行清空时，颜色范围会同步移动
或清除，不会逐渐错位。

日志文本默认启用自动换行：

- 超出日志框宽度的内容会按单词边界自动换到下一行；中文或无空格长文本也会继续折行。
- 水平滚动条固定关闭，只保留垂直滚动。
- 插件关闭时恢复日志文本框原本的换行方式和水平滚动策略。

窗口尺寸处理：

- 点击 `Show console` 前记录客户端窗口的完整位置和尺寸。
- 点击 `Hide console` 并完成现有隐藏逻辑后，在下一轮 Swing EDT 恢复记录的 bounds。
- 最大化状态下不强制修改 bounds，避免意外退出最大化。
- 插件会重新查找被工具栏重建的日志按钮，并正确解除旧监听器。

实现位置：

```text
runelite-client/src/main/java/net/runelite/client/plugins/microbot/consolecustomizer/
```

该实现不修改 `ClientUI.java`、`ClientPanel.java`、`LogConsolePanel.java` 或
`ConsoleLogAppender.java`。日志格式控制所需的反射被集中封装在
`ConsoleLogFormatController` 中；若上游字段结构变化，插件会安全保留原格式并只记录
一次警告。日志颜色由插件自己的 `ColoredConsoleTextAreaUI` 绘制；插件关闭时会移除
文档监听器，并恢复启动前的日志格式和 Swing 文本 UI。

2026-12-14 着色修复：

- `ColoredConsoleTextAreaUI` 直接使用 `Utilities.drawTabbedText` 按等级分段绘制，避免
  `WrappedPlainView.drawUnselectedText` 将事件颜色覆盖为默认文字颜色；继续保留自动换行、
  Tab 对齐和选中文字的原有颜色。
- 日志面板裁掉缓冲中的大量旧事件后，从整个有界待匹配队列（最多 4096 条）恢复匹配，
  不再因原先 16 条前瞻限制而持续丢失新日志颜色。被裁剪到只剩半条的事件，以及已淘汰
  等级记录的旧文本，保持默认颜色；后续完整事件正常着色，不猜测普通输出的等级。
- 已显示的历史日志不会补色。验证时应观察插件启用后产生的新日志；“显示日志等级”
  开关只影响前缀文本。
- 回归测试直接将 Swing 日志文本绘制到 `BufferedImage` 检查颜色，并覆盖换行、多行异常、
  文本选择、缓冲裁剪、乱序及队列溢出。运行：
  `.\gradlew.bat :client:runUnitTests --tests '*consolecustomizer*'`。

## 十八、登录界面脚本画布补丁插件

项目新增普通 Microbot 插件 `Pre-Login Script Canvas`。插件显示在插件列表中且默认启用。
启用后，当前运行脚本的动态 Overlay 可以在登录、登录中和断线界面继续显示，不需要改动
脚本调用方式，也不需要替换 RuneLite 的原生 Overlay 渲染入口。插件版本为 `1.2.0`。

实现位置：

```text
runelite-client/src/main/java/net/runelite/client/plugins/microbot/preloginoverlay/
├─ PreLoginOverlayPlugin.java
├─ PreLoginOverlayController.java
├─ PreLoginOverlayRenderer.java
├─ PreLoginOverlayWindow.java
├─ PreLoginOverlayPane.java
└─ ScriptOverlayLocator.java

runelite-client/src/main/java/net/runelite/client/ui/overlay/
└─ PreLoginOverlayRenderSupport.java
```

`PreLoginOverlayRenderSupport` 是新增的薄桥接类，只复用 `OverlayManager` 已有的原点换算
和原生优先级比较器。没有修改 `Overlay.java`、`OverlayRenderer.java`、`OverlayManager.java`、
`callback/Hooks.java`、`ClientUI.java` 或任何现有脚本。

自动发现规则：

- 监听 `ScriptStarted`，优先跟踪最近启动且仍在运行的 `Script`。
- 插件在脚本已经启动后才启用时，会扫描活动插件中的 `Script` 字段并检查
  `Script.isRunning()`。
- 外部 JAR 没有把 `Script` 保存在普通字段时，使用 `PluginResources` 按 ClassLoader
  检查是否存在运行中的脚本。
- `ShortestPathPlugin`（Web Walker）被明确排除。它的基础服务循环始终存活，不能单独
  说明用户脚本正在运行。隐藏插件、常驻插件、内部脚本和外部 JAR 脚本仍按运行状态参与
  发现。
- 从 `OverlayManager` 的实时列表中选择当前脚本插件拥有的 `OverlayPosition.DYNAMIC`
  Overlay。归属依据可以是 `Overlay.getPlugin()`、插件持有的 Overlay 字段、外部 JAR 的
  ClassLoader 或相同插件包。
- `OverlayLayer.MANUAL` 依赖 Widget 绘制钩子，透明窗口无法复现这条路径，因此跳过。
  固定位置的信息面板也不会被自动搬到登录界面。

绘制流程：

- 原生 `OverlayRenderer` 在非 `LOGGED_IN` 状态会直接返回。补丁使用自己的通道，只在
  未登录状态绘制，进入 `LOGGED_IN` 后清理并隐藏桥接层，恢复原生 Overlay 绘制。
- `DrawManager` 的每帧回调负责提交刷新。没有独立 Swing 定时器，所以 `--fps 10` 时补丁
  也跟随实际游戏帧，不会额外生成约 30 FPS 的画布。
- 脚本和 Overlay 的发现结果缓存约 250 毫秒。脚本启动、停止、插件变化和游戏状态变化
  会使缓存失效，支持脚本切换和外部 JAR 重载。
- ClientThread 捕获几何信息、发现 Overlay 并调用 `render(Graphics2D)`。每个请求都在
  绘制前后重新捕获几何信息，尺寸或 Canvas 发生变化时拒绝该帧，防止旧坐标画到新画布。
- Renderer 使用 `Client.getRealDimensions()` 创建逻辑尺寸的图片，再在 Swing EDT 按
  `getStretchedDimensions()` 显式拉伸。Swing 自己负责桌面 DPI 变换，避免把游戏拉伸和
  系统 DPI 重复计算。
- 原点位置复用原生 `computeAbsolutePosition()`。位置先按原生规则计算，再按父边界和逻辑
  画布边界夹取。固定模式沿用 viewport 裁剪，其他模式沿用 Canvas 裁剪；绘制完成后恢复
  Overlay 原始 bounds 的位置，避免登录界面的临时夹取污染后续原生布局。
- Overlay 按 layer 和原生动态优先级排序。每个 Overlay 使用独立的 Graphics 副本，某个
  Overlay 抛异常时只跳过当前 Overlay，不会污染后续绘制的变换、裁剪或画笔状态。
- 透明 `BufferedImage` 使用可复用的双缓冲。前缓冲交给 Swing 显示后才回收为后备缓冲，
  后备缓冲先清空再绘制，避免 ClientThread 与 EDT 同时修改正在显示的图片。全部 Overlay
  绘制失败、脚本消失或画布移除时会清空旧帧，不能残留上一帧画面。
- 独立透明 `JWindow` 以 RuneLite 主窗口为 owner，持续跟随 Canvas 的屏幕坐标、尺寸、
  移动、缩放、DPI 和最小化状态。Windows 下通过 JNA 设置分层、鼠标穿透、不激活和工具窗
  样式，输入仍交给游戏 Canvas。

兼容边界：

- 独立透明窗口位于游戏窗口上方，无法精确重现 `ABOVE_SCENE`、`UNDER_WIDGETS` 与游戏
  Widget 内部的遮挡关系。固定模式仍沿用原生 viewport 裁剪规则。
- GPU 渲染使用自己的 scaling、shader 和 viewport。Swing 透明窗口只能复用几何与拉伸
  参数，不能保证与 GPU 路径逐像素一致。
- 多显示器、多 DPI、窗口缩放和 GPU 组合尚未做真实游戏实机验证，本轮验证为离线单元测试。
- 依赖登录前才存在的玩家、场景或 Widget 数据的 Overlay 可能在当前帧失败。实现会跳过
  该 Overlay，并按 Overlay 类型每 60 秒最多记录一条 debug 日志。

回归验证：`.\gradlew.bat :client:runUnitTests --tests '*preloginoverlay*'`，共通过 35 个
画布相关测试。测试覆盖空画布不绘制、游戏帧刷新、双缓冲复用、透明清理、帧请求合并、
原点换算、父边界与 viewport 裁剪、游戏拉伸、Swing DPI 变换、窗口移动和最小化恢复、
几何变化拒绝旧帧、异常隔离、Web Walker 排除、外部资源后备发现以及脚本停止重启。

## 十九、UI 缓存与启动开销优化

为减少与参考客户端之间的额外背景工作，自定义 UI 补丁不再以 250/500 毫秒周期
重复扫描完整窗口或强制触发布局：

- **Minimal Microbot Toolbar**：初次发现工具栏后缓存组件及注册表字段，监听容器
  增删与按钮标签变化；只更新受影响的组件。插件、脚本、外部 JAR 和配置档案变化时
  合并状态更新。组件尚未发现时保留低频发现；管理脚本期间保留轻量状态兜底，兼容
  脚本 API 在没有插件启停事件时直接改变暂停状态，兜底不重新扫描整个窗口。
  原工具栏按完整注册表计算新增按钮的插入索引，因此压缩显示期间使用局部注册表
  适配：在原添加/移除操作前同步恢复完整组件顺序，操作结束后合并一次事件更新再
  恢复白名单显示；停用时还原原注册表并保留期间的增删结果。不会伪造 Map 的大小，
  不会留下隐藏按钮的布局占位。
- **外部脚本列表隐藏**：首次扫描并监听容器变化，只检查新增子树；停止时解除监听，
  再通过原有列表重建恢复完整内容。不会删除脚本模型或影响启动弹窗和 JAR 重载。
- **Hide Microbot Cloud**：缓存容器并监听后续新增子树，Cloud 面板移除后不再
  每 500 毫秒重复寻找。停用时先解除监听，再恢复移除的组件。
- **Console Customizer**：缓存日志按钮、文本框、滚动面板和布局对象；容器结构、
  文档、Look and Feel 或相关属性变化时才重新绑定或恢复定制。稳定时没有周期树扫描
  和强制 `revalidate()`。尚未出现的组件使用有次数上限的发现重试，成功后停止。
- 各控制器在停止时解除监听并使已排队的旧回调失效；自身移除、恢复或重建组件时
  抑制重复更新，避免把事件驱动改成持续刷新循环。

`--low-detail` 同时启用低细节和下层隐藏；`--disable-sounds` 改用会话通知、缓存和
条件写入，具体参数行为见各自小节。以上修改均位于自定义插件与启动包装类，不修改
`RuneLite.java`、`ClientUI.java`、`ClientToolbarPanel.java`、`LowMemoryPlugin.java`
或 Microbot 原生配置面板源码。

验证应覆盖动态新增和替换组件、停用恢复、快速停启、脚本启停及暂停、日志多行颜色/
换行/过滤，以及静音会话去重和资源释放。离线测试用于验证控制流与兼容行为，不能
据此给出真实客户端 CPU 降幅。

相关回归测试可统一运行：

```powershell
.\gradlew.bat :client:runUnitTests `
  --tests 'net.runelite.client.launcher.*' `
  --tests '*minimaltoolbar*' `
  --tests '*consolecustomizer*' `
  --tests '*cloudhider*' `
  --tests '*preloginoverlay*' --max-workers=2
```

2026-12-15 验证：上述 176 项定向测试通过，`checkstyleMain`、`checkstyleTest` 和
`assemble` 通过。插件版本为 Minimal Microbot Toolbar `1.0.4`、Hide Microbot Cloud
`1.1.0`、Console Customizer `1.2.0`。音频测试只使用模拟会话和本地 JNA 回调表，未
访问真实音频设备或改变系统音量；没有启动游戏，实际 CPU 降幅与真实设备通知仍需
在运行客户端中验证。

## 二十、单客户端 CPU 硬限额

通过正式入口启用：

```powershell
java -jar microbot-2.6.74.jar --cpu-limit 20 --fps 10 --low-detail
```

也支持 `--cpu-limit=20`。数值为 `1～100` 的整数，重复参数、缺少值、百分号、
小数及超出范围都会在客户端启动前报错；不传时不设置限额，不持久写入配置。
新解析器保留已知参数的值和 `--` 分隔符之后的文本，避免把脚本名、代理密码等
字面 `--cpu-limit` 误当选项。错误信息不回显输入值。

实现位置：

```text
runelite-client/src/main/java/net/runelite/client/launcher/
├─ CpuLimitLaunchArguments.java
├─ CpuLimitLaunchControl.java
└─ WindowsProcessCpuLimitController.java
```

工作方式：

- `MicrobotLauncher.main()` 首先解析并应用限额，之后才执行其他启动控制及
  `MicrobotBootstrap.start()`，覆盖随后的配置/插件加载、渲染、脚本、JIT 和 GC。
  JVM 启动及 `javaagent premain` 发生在 `main()` 前，这一部分不在覆盖范围内。
- 使用已有 JNA 调用 `CreateJobObjectW`、`SetInformationJobObject`、
  `QueryInformationJobObject`、`AssignProcessToJobObject`；结构信息类为
  `JobObjectCpuRateControlInformation=15`，结构为两个 4 字节字段，设置
  `ENABLE | HARD_CAP`，`CpuRate=参数值×100`。
- 每个 JVM 使用独立匿名 Job，只绑定 `GetCurrentProcess()`，不按进程名搜索、
  不打开其他客户端进程，不创建共享限额组。没有设置 `KILL_ON_JOB_CLOSE`。
  该进程之后创建的子进程默认继承 Job 并共享其额度，独立启动的其他客户端不受此
  Job 限额影响。
- 先创建、设置并读回核验 Job 配置，最后绑定进程。前面任一步失败时释放本次
  创建的句柄并保留 Windows 错误码；显式要求限额而无法应用时终止启动，不静默跳过。
- 控制器持有 Job 句柄到 JVM 退出，不能在引导器返回时关闭。退出时只释放本次
  创建的 Job 句柄，不关闭当前进程伪句柄、不终止其他进程。
- Windows 不支持将运行中的进程从 Job 中移除。关闭句柄不代表撤销限额；本功能
  不提供运行时解除，同 JVM 重复设置同值无操作，不同值拒绝，需要重启更改。

额度口径和兼容边界：

- 当前支持 Windows 8 / Server 2012 及以上。父级 Job、系统策略或启用 DFSS 的
  远程桌面服务环境可能不允许 CPU rate control，以原生调用结果为准。
- 没有受 CPU 限额约束的父 Job 时，`20` 表示整个系统 CPU 算力的约 20%，
  不是某一个逻辑处理器的 20%。例如 8 个逻辑处理器时约相当于 1.6 个逻辑处理器。
  它只设上限，不预留或强制消耗额度。
- 如果进程已在其他 Job 中，启动日志会警告父级配额同样适用。嵌套 Job 的百分比
  相对最近受限父 Job，例如父级 50%、本级 20% 时约为全系统 10%；单次成员检测
  不会声称已获知所有祖先限额。
- Windows 在调度周期内执行硬限额，用完预算后本 Job 的线程等待下一周期。
  任务管理器的瞬时采样可能波动，不保证每个采样点都严格等于或低于参数数字。
- 限额较低会延长启动、登录和脚本响应，原有基于墙钟的超时不会随之延长；本实现
  不修改游戏 tick、服务器时间或脚本超时。建议先试 `20`，再按机器和多开数量调整。
  CPU 限额不限制 GPU、内存、磁盘或网络资源。

定向验证：

```powershell
.\gradlew.bat :client:runUnitTests `
  --tests '*CpuLimit*' --tests net.runelite.client.MicrobotLauncherCpuLimitTest `
  --max-workers=2
```

单元测试通过模拟 Job API 验证参数、调用顺序、配置回读、失败清理、进程隔离和
句柄生命周期，不会把测试 JVM、构建进程或正在运行的客户端加入 Job。

本次验证：

- CPU 新功能及既有启动参数相关的 111 项定向测试通过，`checkstyleMain`、
  `checkstyleTest` 和 `assemble` 通过。
- 使用独立短命 Java 测试进程执行真实 Windows 设置/查询/绑定，在 8 个逻辑处理器
  上运行 8 个合成忙线程，设置 20%，约 5.022 秒墙钟内消耗 7.813 秒进程 CPU 时间，
  折合整机平均约 19.45%。测试进程检测到已有父 Job，未据此推算其所有祖先限额。
- 该测试没有启动游戏，也没有绑定构建进程、当前命令行或其他客户端。数据用于确认
  原生限额可生效，不代表真实脚本性能或所有机器的瞬时峰值。

## `--index`：严格覆盖客户端窗口标题

支持以下两种形式：

```text
--index 12
--index="Account 1"
```

行为说明：

- 参数可选，但提供时必须是任意非空字符串；该值会原样用作最终标题。
- `IndexLaunchArguments` 在 `MicrobotLauncher` 中解析并移除该参数，RuneLite 上游入口不会看到未知参数。
- `MicrobotBootstrap.start(...)` 返回后，`IndexLaunchControl` 在 client thread 等待游戏状态离开 `UNKNOWN` 或 `STARTING`。
- 最长等待 60 秒；超时后停止等待并保留默认标题，与旧实现语义一致。
- 引擎就绪后在 Swing EDT 设置标题，并监听 `title` 属性。登录、配置刷新、Break Handler 或插件尝试修改标题时，会恢复为 `--index` 的原始值。
- 标题采用严格模式，不允许追加角色名、Break 状态或其他后缀。
- 不修改 `RuneLite.java`、`RuneLiteModule.java`、`RuneLiteDebug.java` 或 `ClientUI.java`。
