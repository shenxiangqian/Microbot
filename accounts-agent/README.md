# Accounts Agent 独立 Gradle 项目

此目录可以单独复制到任意位置，在 IntelliJ IDEA 中直接作为 Gradle 项目打开。编译、打包和本地测试均不需要父目录中的 Microbot 客户端、版本目录或构建脚本。

需要 JDK 17 或更高版本运行 Gradle，编译目标为 Java 11。项目内附 Gradle 8.8 Wrapper，无需预先安装 Gradle；首次构建需要下载 Gradle 和 Maven Central 依赖。

## 编译与测试

Windows PowerShell，在本目录执行：

```powershell
.\gradlew.bat clean build
```

Linux/macOS：

```bash
chmod +x gradlew
./gradlew clean build
```

产物：`build/libs/accounts-agent-2.6.77.jar`。

只编译并打包：

```powershell
.\gradlew.bat jar
```

`jar` 是自包含 Agent 打包任务的入口，实际产物由 `agentJar` 生成；任务列表中 `jar SKIPPED` 不代表未打包。Agent JAR 已包含重定位后的 ASM 和许可声明，不需要额外放置依赖 JAR。

版本号在 `gradle.properties` 的 `agentVersion` 中设置，也可执行 `-PagentVersion=2.6.78` 覆盖。源码、Wrapper 和设置可打包为独立项目：

```powershell
.\gradlew.bat sourceProjectZip
```

输出 `build/distributions/accounts-agent-project.zip`，不含构建缓存或编译输出。

## 可选的真实客户端契约检查

默认测试使用本地构造的启动类及独立 JVM，验证精确适配、失败拒绝、文件隔离、硬链接和真正的 premain 加载。没有提供客户端 class 时，仅跳过真实上游类的可选检查，不需要启动游戏或连接账号。

已有编译后的 `RuneLite.class` 时，可以额外执行：

```powershell
.\gradlew.bat test "-Paccounts.clientClass=D:/client/build/classes/java/main/net/runelite/client/RuneLite.class"
```

显式提供的文件必须存在且满足适配契约，错误会导致测试失败。该工程作为原客户端仓库的 `:accounts-agent` 子项目构建时，仍会自动编译客户端并检查真实 RuneLite 类。

## 使用生成的 Agent

```powershell
java "-javaagent:D:/accounts-agent/build/libs/accounts-agent-2.6.77.jar" `
  -jar "D:/DSBot/microbot-2.6.77.jar" `
  --accounts-root "C:/MicrobotAccounts" `
  --session-id "<有效会话ID>" `
  --character-id "344492934"
```

需要已经接入 `AccountsRootLaunchControl` 桥接握手的客户端启动器。Agent 本身不会让任意原版客户端自动识别 `--accounts-root`。`-javaagent` 放在 `-jar` 前，账号参数放在客户端 JAR 后；公共 RuneLite 缓存和账号目录必须在支持硬链接的同一磁盘卷。

Agent 仅在加载 `RuneLite.start()` 时适配游戏 home 的设置，保存到磁盘的客户端 JAR 不变。RuneLite 配置、插件与日志继续沿用公共目录；该项目的测试不能替代真实游戏文件读写路径验收。

## 可选偏好文件读写日志

在 JVM 参数中增加 `-Daccounts.preferences.trace=true`，位于 `-jar` 之前：

```powershell
java "-javaagent:D:/accounts-agent/accounts-agent.jar" `
  -Daccounts.preferences.trace=true `
  -jar "D:/DSBot/Launcher.jar" `
  --accounts-root "C:/MicrobotAccounts" `
  --session-id "<有效会话ID>" --character-id "344492934"
```

偏好文件读写事件直接显示在客户端内嵌日志框，等级为 **Warning（WARN）**，不创建 `preferences-io-*.log` 或其他专用日志文件。功能默认关闭；只在成功准备账号目录之后、游戏初始化之前开始记录。消息只发送给内嵌日志框的 ConsoleLogAppender，不发送给客户端的 FILE appender，也不回退到标准输出。日志框尚未安装时最多缓存 1024 条，安装后自动重放，超过容量会显示丢弃数量；日志框的显示过滤设置仍然适用。

日志基于 JDK Flight Recorder 的 `jdk.FileRead` 和 `jdk.FileWrite` 事件，记录文件 I/O 事件时间、READ/WRITE、字节数及 EOF，不读取偏好内容，也不记录会话令牌或调用堆栈。路径使用 `ACCOUNT_HOME`、`SHARED_HOME`、`OTHER` 表示根目录，保留已知的 `jagexcache/oldschool/LIVE` 层级和偏好文件名，其他子目录以 `<nested>` 隐去，避免将 Windows 用户名、角色 ID 等写入日志。`OTHER` 表示命中了这两个 home 之外的路径，不能据此假定隔离成功。

事件时间是文件操作开始时间（UTC），异步输出通常延迟约一秒；应用层缓冲、录制刷新和调度也会影响显示时机。退出时会尝试最终刷新，但 JVM/JFR 关闭顺序不确定，最后一轮事件可能丢失；出现 `ACCOUNTS_PREFERENCES_TRACE_FINAL_FLUSH_UNAVAILABLE` 表示最终刷新不可用。强制结束进程也可能丢失尚未输出的事件。它不记录仅打开文件或偏好对象在内存中的修改，也不能覆盖所有 native 或内存映射 I/O。JFR 没有成功/异常字段，失败调用也可能产生零字节事件，不能将每行都解释为成功；正数字节数表示该事件报告了数据传输，不代表数据已持久化到物理磁盘。没有 READ 行不能单独证明游戏没有读取。

当前游戏包装器打开已有偏好文件时，可能先读一个字节再原样写回，因此 READ 1 / WRITE 1 不一定是用户修改设置。跟踪同时匹配 `preferences<数字>.dat`（数字可为空），以及 `jagex_<游戏名>_preferences<数字>.dat` 和 `_rc`、`_wip` 变体，以便发现公共/旧目录回退访问。

需要含 `jdk.jfr` 的 JDK/JRE。若运行环境缺少该模块或录制/日志失败，会给出简短诊断并停用跟踪，保留原客户端文件行为；不能把日志不可用当作隔离验证通过。JFR 内部临时录制会收集进程文件 I/O 元数据，只有目标偏好事件会输出到日志框，临时录制及快照受容量限制并及时删除；它们位于系统临时目录，不是日志文件。该开关适合短期排查，完成后移除。


客户端日志框示例（格式示意，并非真实游戏记录）：

```text
WARN com.dsbot.accounts.preferences - 2026-12-21T07:00:00.100Z READ path=ACCOUNT_HOME/jagexcache/oldschool/LIVE/preferences2.dat bytes=128 eof=false outcome=UNAVAILABLE threadId=24
WARN com.dsbot.accounts.preferences - 2026-12-21T07:00:01.200Z WRITE path=SHARED_HOME/jagex_oldschool_preferences.dat bytes=128 outcome=UNAVAILABLE threadId=24
```

`ACCOUNT_HOME` 指本次角色目录；`SHARED_HOME` 指公共 RuneLite home；`OTHER` 指两者之外的路径。`outcome=UNAVAILABLE` 是 JFR 不提供成功/异常结果的明确标记，不等于操作失败。旧版本已经生成的日志文件不会自动删除。本版本不新增文本日志文件；JFR 窗口约 30 秒、8 MiB，高负载或暂停可能导致事件缺失，因此它是诊断工具，不是完整审计保证。
