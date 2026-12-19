# Jagex 登录会话与角色的运行时切换分析

## 结论与适用范围

可以通过插件在同一客户端进程内替换下一次登录使用的 Jagex `sessionId` 和 `characterId`。当前项目已经提供公开 API，现有账号面板、启动参数登录和 Microbot 登录管理器都在使用它，无需为常规 session 登录额外做反射或注入。

这项能力用于退出后重新登录其他角色，不会把已经建立的游戏连接直接变成另一个角色。旧 access/refresh token 同时存在时，底层登录会优先进入 token 刷新分支，不能仅凭 session 替换 API 保证下一次登录使用新角色。

分析范围：当前仓库源码及本机 Gradle 缓存中的 `injected-client:1.13.10`。未运行游戏登录、未请求认证服务、未读取或更改真实账号凭据；本文不声称已通过真实账号集成验证。

## 标识含义

| 字段 | 本项目中的含义 | 处理方式 |
| --- | --- | --- |
| `JX_SESSION_ID` / `sessionId` | Jagex 游戏登录会话 | 使用仍然有效的会话；本地替换不会创建或续期会话 |
| `JX_CHARACTER_ID` / `characterId` | 该会话可访问的具体游戏角色 | 从该会话返回的角色列表选择 |
| `JX_DISPLAY_NAME` / `displayName` | 角色显示名 | 与同一角色一起提交；现有 profile 登录以 profile 名作为此值 |
| `Session.sub` | Jagex 账号主体 | 不是角色 ID；不要直接传入角色参数 |
| `ClientSessionManager.sessionId` / `microbotSessionId` | RuneLite / Microbot 服务会话 | 与游戏登录凭据无关，不参与本方案替换 |

`rs/auth/Account.java:34` 明确将 `accountId` 注释为 character id。`JagexAuthPanel.java:185` 的角色按钮将其转成十进制字符串传给切换方法。`JagexAuthService.switchJagexAccount` 的第二参数虽命名为 `sub`，这里实际需要角色 ID。

## 已有接入点

以下路径均相对仓库根目录。

| 证据 | 作用 |
| --- | --- |
| `runelite-api/src/main/java/net/runelite/api/Client.java:2474` | 公开 `switchJagexAccount(String sessionId, String characterId, String displayName)` |
| `runelite-client/src/main/java/net/runelite/client/rs/auth/JagexAuthService.java:242` | 记录选中角色，再通过 `clientThread.invoke` 调度客户端调用 |
| `runelite-client/src/main/java/net/runelite/client/plugins/jagexauth/JagexAuthPanel.java:185` | 已有 UI 用同一入口切换角色 |
| `runelite-client/src/main/java/net/runelite/client/launcher/JagexLaunchLogin.java:53` | 启动参数登录也用同一入口 |
| `runelite-client/src/main/java/net/runelite/client/plugins/microbot/util/security/LoginManager.java:763` | 登录前重新选择 profile、启动凭据或已保存会话中的角色 |
| `runelite-client/src/main/java/net/runelite/client/plugins/microbot/util/security/LoginManager.java:863` | 等客户端线程执行完成后再记账，失败时停止继续登录 |
| `runelite-client/src/main/java/net/runelite/client/plugins/microbot/ui/MicrobotProfilePanel.java:1208` | 已有 Jagex 凭据文件导入、session 加密及 profile 保存路径 |
| `runelite-client/src/main/java/net/runelite/client/config/ConfigProfile.java:69` | 已有 `jagexSessionId`、`jagexCharacterId` 字段 |
| `runelite-client/src/main/java/net/runelite/client/plugins/microbot/externalplugins/LivePluginManager.java:175` | 本地插件 JAR 的 install / reload 入口 |

插件最小调用方式如下。它只是接入点示例，不是完整切号事务：

```java
@Inject
private JagexAuthService jagexAuthService;

// 前置：已处于 LOGIN_SCREEN，无在途登录，三项来自同一有效角色。
jagexAuthService.switchJagexAccount(sessionId, characterId, displayName);
```

此方法返回 `void`，从后台调用时只是排队；返回并不证明客户端已经执行，更不代表登录成功。现有实现还在排队前更新 `SELECTED_ACCOUNT`。稳健方案应补充执行完成信号，并在客户端成功写入后记录选中角色。

## 底层依赖验证

实际游戏客户端来自运行时依赖：

- `gradle.properties:32` 固定 `runelite.injected-client.version=1.13.10`。
- `runelite-client/build.gradle.kts:455` 声明该 `runtimeOnly` 依赖。
- `ClientLoader.java:194` 加载实际客户端类；仓库未包含对应 mixin 实现源码。

本机依赖：

```text
C:\Users\Administrator\.gradle\caches\modules-2\files-2.1\net.runelite\injected-client\1.13.10\45551880ce1aa0b1bdde8c02ca4e8411d0006a29\injected-client-1.13.10.jar
SHA-256: 61A4E006B3F830073FD4A5830FAA7F430CC1D8BBA4EA4B40E9822CB105C22A94
```

通过 `javap -p -c client` 观察到：

1. `client.switchJagexAccount` 字节码偏移 1 调用 `lm(String)` 写 session 槽，偏移 5 调用 `ib(String)` 写角色槽。
2. 偏移 19 写运行时显示名 `by.dg`；根据 session/角色是否为空更新登录模式，然后偏移 80 调用 `xh(true)` 刷新登录面板。
3. `lm(String)` 写常量池 `#2223` 的 `Dynamic #5` 字符串数组第 0 项；`ib(String)` 写 `#1617` 的 `Dynamic #4` 第 0 项。
4. `client.aem()` 偏移 120–126 先检查 `im(byte)`，成立则走 token 刷新；否则偏移 170–193 检查 session/角色并将上述两个槽传给 `il(String, String, byte)`。
5. `client.il` 构造 `game-session/v1/tokens` 请求，第二参数写入 JSON 的 `accountId`。因此这两个槽会参与实际认证请求，不只是改变 UI。
6. `im(byte)` 检查 access/refresh 两个槽；初始化路径把 `JX_ACCESS_TOKEN` 交给 `dl(String)`，把 `JX_REFRESH_TOKEN` 交给 `de(String)`，分别写 `Dynamic #1` 与 `Dynamic #2`。
7. `switchJagexAccount` 不写上述 token 槽；`xh(true)` 下游 `lr.as(boolean,int)` 在 token 分支直接切换登录面板，未观察到清空 token 的行为。公开 `Client` 及其 `OAuthApi` 未提供清空这两项的接口。
8. `getLauncherDisplayName()` 仍读取启动来源 `JX_DISPLAY_NAME`，不是切换 API 写入的运行时显示名。

这些是该版本字节码证据；混淆方法名、常量池编号与偏移不能作为跨版本稳定接口。

可复查命令（只检查类文件，不运行客户端）：

```powershell
$analysisJar = 'C:\Users\Administrator\.gradle\caches\modules-2\files-2.1\net.runelite\injected-client\1.13.10\45551880ce1aa0b1bdde8c02ca4e8411d0006a29\injected-client-1.13.10.jar'
Get-FileHash -LiteralPath $analysisJar -Algorithm SHA256
& 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot\bin\javap.exe' -classpath $analysisJar -p -c client
& 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot\bin\javap.exe' -classpath $analysisJar -p -c lr
```

## 方案比较

| 方案 | 适用情况 | 代价与限制 |
| --- | --- | --- |
| 直接复用已有凭据导入与 Load profile | 手动管理少量角色 | 基础功能已存在；在线时 Load 不会自动完成登出切号，当前 active profile 更新还有内存刷新问题 |
| 插件只调用 `JagexAuthService` | 登录界面临时替换、下一次手动登录 | 接入最小；自动登录可能重新选择旧 profile，且缺少完成结果 |
| 插件 UI + 应用级切换服务 + profile 凭据 | 长期使用、自动切号 | 推荐；统一凭据、profile、登录互斥和结果观测，需要少量核心协调改造 |
| 补充底层凭据重置能力 | 需要支持已有 access/refresh 的进程 | 需清理旧 token 和在途认证状态，公开接口当前不完整；必须按依赖版本专项验证 |

首版建议明确支持 session 登录模式，并确保客户端未通过环境或启动凭据带入旧 access/refresh token。需要兼容混合模式时，再给底层增加有类型、可验证的重置入口；不要将混淆槽位反射作为默认长期方案。

## 推荐流程与职责

```mermaid
flowchart TD
    A[插件收到完整凭据快照] --> B[后台验证 session 与角色归属]
    B --> C[切换服务串行化请求并协调自动登录]
    C --> D{当前游戏状态}
    D -->|已登录| E[正常退出并等待 LOGIN_SCREEN]
    D -->|登录或重连或换世界中| F[暂缓且有超时]
    F --> D
    D -->|LOGIN_SCREEN| G[更新目标 profile 与活动内存快照]
    E --> G
    G --> H[LoginManager 按目标 profile 选择凭据]
    H --> I[客户端线程完成 session 与角色写入]
    I --> J[提交登录并观察服务端结果]
    J --> K{LOGGED_IN 且身份匹配}
    K -->|是| L[完成并释放协调状态]
    K -->|错误或超时| M[停止当前请求并反馈原因]
```

建议职责拆分：

- `SessionSwitchPlugin`：输入、导入和状态展示；不在事件回调或 Swing 线程阻塞。
- 应用级 `AccountSwitchService`（建议新增）：持有切换事务、串行队列、超时和请求代次；不能随某个 profile 的插件禁用而丢失事务。
- profile 凭据更新入口（建议新增）：在 `ProfileManager.Lock` 下持久化，并同步 `ConfigManager` 的活动对象；不把 session 写入普通插件配置。
- `LoginManager.login(expectedProfile, worldId)`：复用既有 profile 校验、登录互斥、限流与失败停止机制；它内部会完成客户端线程切换，避免额外并发发起第二次切换。
- 临时手动模式：使用同一个切换服务，在客户端线程内检查状态、调用客户端 API、`noteAccountSwitch` 并完成 future；先完成，再允许提交登录。

网络角色查询使用后台 `JagexAuthClient.getAccounts(sessionId)`（`JagexAuthClient.java:78`），确认目标 `accountId` 存在，并从结果取得显示名。`JagexAuthService.getAccounts` 使用的是已加载缓存，任意新导入会话不一定已经在其中。

客户端读写必须放到 client thread；HTTP、文件、锁和等待均留在后台。状态等待使用事件或有界 `sleepUntil`，每次检查返回结果。对于完整切号这种多阶段操作，适合项目现有状态机模式。

## 必须处理的状态问题

### 自动登录重新覆盖

`LoginManager.selectAccount` 每次登录先读取活动 profile 的 `jagexSessionId`，再考虑启动角色和保存的账号会话。仅改客户端字段而不改登录来源，后续 AutoLogin、断线重登或 profile 登录可能切回旧角色。

`LoginManager.setActiveProfile()` 不能独立解决：`getActiveProfile()` 实际读取 `Microbot.getConfigManager().getProfile()`（`LoginManager.java:101`）。应以 ConfigManager 的真实活动 profile 为准。

### 当前 profile 更新后仍有旧内存对象

这是源码推导出的集成隐患，尚未通过运行用例复现：

- `ProfileManager.Lock` 从文件解析 profile 对象（`ProfileManager.java:78`）。
- 凭据导入更新 lock 内对象并写盘，仅重建 UI（`MicrobotProfilePanel.java:1229`）。
- Load 当前 active profile 不走 `switchToProfile`，直接读取 ConfigManager 已持有对象（`:443`、`:460`）。
- 即使传入同 ID 的新对象，`ConfigManager.switchProfile` 也在更新内部 profile 之前提前返回（`ConfigManager.java:161`）。

因此插件的正式实现需要专门的“更新活动 profile 凭据”入口，同步持久化和内存快照；简单重新导入文件或同 ID 调用 `switchProfile` 都不能作为可靠刷新手段。

### profile 切换与插件生命周期

`ConfigManager.switchProfile` 发布配置变更和 `ProfileChanged`，`PluginManager.java:124` 随后按目标配置重新启停插件。若目标 profile 未启用切换插件，插件可能在切换中途停止。关键事务应由生命周期稳定的应用服务持有，插件停止时明确取消或交接。

真实角色变化还可能触发默认 profile 自动选择（`ConfigManager.java:1797`）。需避免该机制与插件相互覆盖目标。

### 启动身份与伴随状态

`JagexCredentials.fromLaunch()` 成功读取后缓存启动三元组，设计目的就是避免后续文件覆盖改变本进程原启动角色。运行中修改环境变量或凭据文件不是可靠切换入口。

项目还有按角色确定设备相关状态的 `hwid-agent`：启动器在 `MicrobotLauncher.java:103` 写 `microbot.hwid.character-id`，agent 的 `currentIdentifier()` 在 `HwidAgent.java:150` 优先读取该属性。`noteAccountSwitch` 不同步它。动态切号是否要同步这类伴随状态，需要明确策略；登录凭据切换本身不能保证这套状态一起变化。

### 成功确认与失败处理

- `LoginManager.login()` 已登录时直接返回 true（`LoginManager.java:551`），这不证明已经是目标账号。
- 客户端切换方法执行完成、提交登录、服务端接受并登录目标角色，是三个不同阶段。
- 至少等待真实 `LOGGED_IN`，检查本地角色名；若已有目标 account hash 绑定，可再用其交叉核对。account hash 不应直接当作 characterId，也不能只检查 `selectedAccount()` 或 `getLauncherDisplayName()`。
- 遵循已有 `LoginLatch`、登录节流和输入占用机制。过期会话、角色不匹配或人工可修复的失败要停下当前请求，不要无限重试或自动清掉停止状态。
- 请求携带不可变三元组和代次；取消、重载或新请求到来后，旧异步回调不能继续提交凭据或报告成功。
- 已登录角色的银行镜像、RuneScape profile 等状态应随真实登出/登录事件刷新，不伪造游戏状态事件。

### 凭据保存

现有 profile 用 `Encryption.encrypt` 保存 session，但该实现使用内嵌固定密钥，不能等同于操作系统安全凭据库。兼容已有 profile 可复用现有格式；新增独立凭据仓库应优先复用系统凭据存储或仅短期内存持有。session 不进入日志、普通 config、异常详情和诊断输出。

## 后续实现的验证范围

当前只完成源码与依赖字节码检查，没有修改业务代码，没有执行 Gradle 编译/测试或真实登录。

已有相关测试可复用：`LoginManagerJagexAccountTest`、`LoginManagerLaunchModeTest`、`JagexCredentialsTest`、`MicrobotProfilePanelImportFileTest`、`JagexAuthServiceTest`。这些测试的存在不代表本次已运行，也不能证明真实服务端接受新会话。

实现时新增的关键验证应覆盖：

1. 当前 active profile 轮换 session 后，磁盘与 ConfigManager 内存一致，后续登录采用新值。
2. 客户端写入未执行、超时或失败时，禁止继续提交登录，选中角色记账不能提前宣告成功。
3. 连续切换、插件禁用/重载、profile 自动切换时，旧任务不会覆盖新目标。
4. 在线切号先正常退出，登录中/换世界/重连窗口不混入新凭据。
5. session-only 与 access/refresh 共存模式分开验证；后者在补齐重置能力前不宣称支持。
6. 实际登录后身份匹配、过期 session 停止重试，以及必要的伴随状态一致性。

代码落地后执行项目要求的 `./gradlew :client:compileJava` 和对应定向测试；真实账号流程需单独集成验证。
