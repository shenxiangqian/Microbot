# 账号目录隔离 Agent

`--accounts-root` 为每次启动指定的 Jagex 角色分配本地 home，同时用文件级硬链接复用公共游戏资源缓存。它使用独立启动 Agent，只在类加载时适配 `RuneLite.start()` 的一个属性设置调用；上游 Java 源码和磁盘中的客户端 JAR 不会被 Agent 改写。

## 构建与启动

`accounts-agent/` 同时是可独立打开、复制和编译的 Gradle 项目，带自己的 settings、Wrapper 和依赖声明。只编译 Agent 时，在该目录执行 `.\gradlew.bat clean build`；详细步骤见 [独立项目说明](../accounts-agent/README.md)。独立项目默认不需要客户端仓库，真实 RuneLite 类的检查可显式指定 class 文件启用。

在项目根目录执行：

```powershell
.\gradlew.bat :accounts-agent:check :accounts-agent:jar :client:assemble
```

Agent 产物为 `accounts-agent/build/libs/accounts-agent-<microbot.version>.jar`；发布客户端位于 `runelite-client/build/libs/`。将 Agent 与客户端分别部署；Agent 不需要加入客户端 classpath，不要把桥接类复制进客户端 JAR。

```powershell
java "-javaagent:D:/DSBot/accounts-agent-<version>.jar" `
  -jar "D:/DSBot/microbot-<version>.jar" `
  --accounts-root "C:/MicrobotAccounts" `
  --session-id "<有效会话ID>" `
  --character-id "344492934"
```

`-javaagent` 属于 JVM 参数，必须放在 `-jar` 之前；`--accounts-root` 属于应用参数，放在客户端 JAR 之后。会话参数沿用当前客户端的启动角色选择流程，Agent 本身不接收会话令牌。

支持 `--accounts-root <路径>` 和 `--accounts-root=<路径>`，相对路径以进程工作目录为基准。根目录只能出现一次，角色 ID 必须是 ASCII 数字；`--session-id` 和 `--character-id` 仍需成对提供。启用隔离后，不要再给每个角色单独设置 `-Duser.home`。

公共 RuneLite 目录由 JVM 的 `user.home` 决定，通常是 `C:/Users/<用户>/.runelite`，与客户端 JAR 放在哪个盘无关。公共缓存与账号根目录必须在支持硬链接的同一磁盘卷；若公共目录在 C 盘，账号目录也应选择 C 盘。需要统一迁移到 D 盘时，可为所有实例指定同一个 `-Duser.home=D:/MicrobotShared`，同时用 `--accounts-root D:/MicrobotAccounts`。公共 home 的迁移同时影响设置、插件和日志等公共文件。

IDE 使用 `net.runelite.client.MicrobotLauncher` 为主类，将 `-javaagent:<完整Agent路径>` 放在 VM options，将账号参数放在 Program arguments。Gradle 的 `:client:run` 也必须把 Agent 附加到其子 Java 进程；普通 `--args` 或仅配置 Gradle daemon 的 VM options 不能代替客户端 JVM 参数。首选上面的独立 JAR 启动方式或 IDE Application 配置。不要将真实会话令牌写入版本控制中的运行配置。

不提供 `--accounts-root` 时，不要求 Agent 存在；即使附加 Agent，未登记账号计划的属性设置也委托原实现。`--help` 展示该参数简介，不准备账号目录。

## 文件范围

```text
<user.home>/.runelite/                          公共 RuneLite home
├─ plugins/、microbot-plugins/、配置、日志等     保留原有位置
└─ jagexcache/oldschool/LIVE/
   └─ main_file_cache.dat2、main_file_cache.idxN

<accounts-root>/<character-id>/.runelite/       当前角色的 Jagex home
├─ random.dat                                  角色文件，不参与共享
└─ jagexcache/oldschool/LIVE/
   ├─ preferences.dat、preferences2.dat         角色文件，不参与共享
   └─ main_file_cache.dat2、main_file_cache.idxN 与公共缓存为同一底层文件
```

固定准备 `dat2`、`idx0` 至 `idx24`、`idx255` 共 27 个文件，并纳入公共目录和当前账号目录已经存在的其他数字后缀索引。`idx0.bak` 等文件不参与共享。身份/偏好文件不会从公共目录复制到新角色目录，也不会由准备器自动创建。

缓存不存在于公共目录、但已存在于账号目录时，将已有文件提升为公共缓存；两边存在不同文件时，以公共版本为准，先把账号副本复制到同目录的 `<原文件名>.microbot-backup-<随机后缀>`，再替换账号路径的硬链接。备份不参与共享，不自动清理。此策略不比较新旧或合并内容，即使公共文件为空也会采用公共版本。

硬链接不是启动时复制；通过任一路径原地写入都会影响同一底层文件。外部工具若通过删除重建或 rename 替换缓存文件，已有链接可能分叉，需要下一次启动重新准备。

`--clean-randomdat` 配合隔离参数时由启动器消费，在账号目录准备完成后只重新建立该角色的 `random.dat`，并尝试设置只读。未启用隔离时，仍由现有 Bootstrap 处理该参数。`--clean-jagex-launcher` 的公共凭据清理范围保持原有行为。

已存在的账号身份/偏好文件若是符号链接、非普通文件，或与对应公共身份文件指向同一底层文件，准备会失败；不会自动改写这些已有身份文件。该检查不等于拦截游戏所有文件 API。

## 加载与失败处理

```text
Agent premain 注册转换器
→ 自定义 Launcher 解析并消费 accounts-root
→ 通过公开 AgentBridge 接口登记账号计划（不创建目录）
→ 加载 RuneLite 但不初始化，并验证该加载器已成功适配
→ 现有 MicrobotBootstrap
→ RuneLite.start 原有 copyJagexCache
→ 原 jagex.userhome 赋值点调用 Agent helper
→ 准备目录与硬链接、可选清理角色 random.dat、设置角色 home
→ 原 client.initialize
→ 现有初始化后角色选择
```

转换器仅匹配 `net/runelite/client/RuneLite.start()V` 中对应属性设置，检查赋值位于旧缓存迁移后、游戏初始化前，且恰好命中一次。替换方法与 `System.setProperty` 具有相同描述符及返回值约定，不增加控制流，不转换 JDK 全局文件 API。

Transformer 抛异常并不能保证 JVM 停止加载原类，因此启动器还有显式 readiness 检查。以下情况会停止本次隔离启动，不会静默退回公共身份目录：

| 错误 | 处理 |
|---|---|
| 未附加 Agent | `ACCOUNTS_AGENT_MISSING`，提示将 `-javaagent` 放在 `-jar` 前 |
| 桥接协议/类加载器不兼容 | `ACCOUNTS_AGENT_INCOMPATIBLE`，要求匹配的客户端与 Agent |
| 目标结构变化、未成功转换 | `ACCOUNTS_TRANSFORM_MISMATCH`，在 Bootstrap 前停止 |
| 目录冲突、别名、无效身份文件 | 在游戏初始化前报错，不自动修改已有身份文件 |
| 跨卷、硬链接不支持、权限或缓存异常 | 在游戏初始化前报存储错误；没有复制降级 |

目录操作不构成整批事务：失败前完成的目录、备份和缓存链接可能保留；临时链接会尽量清理。公共 `.microbot-cache-links.lock` 只串行化链接准备，不保护运行期间所有游戏缓存读写，也不禁止同一角色启动多个进程。

Agent 仅支持启动时 `premain`，不支持动态 attach、类重定义或重转换。一个进程只登记一个角色计划；进程内手动切换游戏角色不会重新打开角色目录，需要退出并以对应角色参数重新启动。与其他 Agent 同时使用时，需要单独验证目标类是否被其他转换器再次修改；readiness 不是对任意第三方 Agent 的最终字节码证明。

## 验证范围

需要排查偏好文件实际读写时间时，可在 `-jar` 前添加 `-Daccounts.preferences.trace=true`，直接查看客户端内嵌日志框的 Warning（WARN）消息，不创建专用日志文件，也不经过公共 FILE appender。这是可选的 JFR 文件 I/O 事件跟踪，输出文件 I/O 事件的时间、方向与字节数，路径用账号/公共/其他位置代号表示，不输出内容或会话信息。具体启用方式、异步延迟和覆盖限制见 [独立项目说明中的偏好日志](../accounts-agent/README.md#可选偏好文件读写日志)。

自动检查覆盖参数消费、缺失 Agent、桥接协议与 readiness、精确字节码契约、真实 JVM 的 premain/类加载、缓存硬链接及双角色偏好独立、冲突备份、旧缓存迁移顺序和账号 random.dat 清理。测试在临时目录进行，不需登录游戏。

本方案设置的是 `jagex.userhome`，不承诺客户端所有读写都在账号目录。只有使用该路径的游戏文件随之迁移；RuneLite 自身配置、插件和日志继续公共存储。实际 injected-client 可能存在其他路径搜索、回退或提前打开的文件，因此完整验收还需记录真实客户端的文件访问，核对首次启动、重启和不同角色启动时的 `random.dat`、`preferences.dat`、`preferences2.dat` 读写路径。单元测试不能替代这项游戏运行验证。


## 本次实现验证（2026-12-21）

在 Windows、JDK 17 下以 Java 11 目标编译，以下命令成功：

```powershell
.\gradlew.bat :accounts-agent:check :accounts-agent:jar :client:compileJava :client:checkstyleMain :client:assemble
```

Agent 模块 29 项测试全部通过：19 项目录/文件测试、3 项真实编译类的字节码契约测试、7 项独立 JVM/打包测试。启动器相关 7 个测试类以实际发布 JAR 为依赖单独编译执行，62 项全部通过，涵盖本次参数/桥接与既有启动器、Bootstrap、Jagex 角色选择和启动策略。

实际发布包还通过以下无登录冒烟检查：加载真实 RuneLite 类并完成 Agent readiness 握手；缺少 Agent 带隔离参数时以退出码 1 明确失败且不创建账号目录；附加 Agent 显示帮助时成功且不创建账号目录。客户端 JAR 内的 RuneLite.class 与原始编译输出逐字节一致，客户端不包含 AgentBridge；独立 Agent 包含私有 ASM 与第三方许可。

完整 `:client:runUnitTests` 和 `:client:checkstyleTest` 的依赖编译受仓库已有 `preloginoverlay` 测试引用缺失类阻断，报错涉及 `PreLoginOverlayRenderer`、`PreLoginOverlayWindow`、`PreLoginOverlayController` 等；未为绕过错误而修改这些文件。上述 62 项启动器测试通过独立编译运行完成，不应描述为完整客户端测试通过。

产物为 `accounts-agent/build/libs/accounts-agent-2.6.77.jar` 和 `runelite-client/build/libs/microbot-2.6.77.jar`。尚未启动真实游戏、验证真实身份/偏好文件回退路径或与现有 hwid-agent 的联合运行；真实读写验收范围见上一节。
