# 外部 JAR 延迟加载与脚本初始化

## 目的

通过正式入口 `MicrobotLauncher` 启动时，先完成客户端主窗口和游戏引擎初始化，再加载外部 JAR。这样外部插件的字段初始化、构造器和依赖注入不会阻塞启动界面的 `Starting plugins`。

实现采用自定义启动引导器、Guice 绑定替换和管理器子类重写，不新增 Agent，不修改上游字节码，也不修改上游源文件。`RuneLite.java`、`RuneLiteModule.java`、`PluginManager.java`、`LivePluginManager.java`、`MicrobotPluginManager.java`、`LocalPluginsPanel.java` 均保留本次功能改动前的版本。项目中原先已有、与本功能无关的用户修改不回滚。

需要配合重新构建外部脚本项目。仅延后 JAR 加载，不能阻止一个仍在 Swing EDT 中同步等待网络的脚本再次卡住主窗口。

## 启动顺序

1. 包装入口设置进程内标记 `microbot.external-plugins.defer-startup=true`，保留原启动参数解析。
2. 自定义 `MicrobotBootstrap` 创建原 `RuneLiteModule`，通过附加的 `DeferredExternalPluginsModule` 将两个原管理器类型绑定到自己的子类，然后调用原 `RuneLite.start()`，不复制核心启动流程。
3. `DeferredMicrobotPluginManager` 重写 `loadSideLoadPlugins()`，把整个父类方法作为回调交给协调器；此时只登记，不执行父类方法。
4. 原客户端完成内置插件启动、关闭启动界面、显示主窗口并解除游戏引擎的启动阻塞。
5. 包装入口应用 `--index`、FPS、Low Detail 和 Jagex 角色选择等已有操作。
6. `DeferredExternalPluginsLaunchControl` 同时确认主窗口可见、游戏线程有响应且游戏状态已离开 `UNKNOWN`/`STARTING`；不要求登录游戏。
7. 协调器在后台执行已登记的父类启动方法，原加载器继续在其生命周期工作线程中加载 JAR。父类原有的私有 metadata 状态也在原来的位置更新，不反射修改字段。
8. 初次加载完成后释放统一的启动完成通知，工具栏和 `--script` 再继续运行。

就绪检查采用异步回调和 Swing Timer，不阻塞客户端线程或 EDT。最多等待 60 秒；超时或关闭窗口时取消延期加载。启动引导器返回本身不作为主窗口就绪的唯一判据。

直接使用上游 `RuneLite.main()`、没有设置延期标记时，保留原来的加载路径。正式发行包的入口仍然是 `MicrobotLauncher`。

## 防止其他入口提前加载

初次延期加载完成前，重新扫描、导入、重载等操作等待同一个完成通知，不在生命周期工作线程中阻塞等待。上游 `MicrobotPluginManager` 和 `LocalPluginsPanel` 继续注入原来的 `LivePluginManager` 类型，但实际实例是继承它的 `DeferredLivePluginManager`，由子类的重写方法统一门控，无需修改上游调用处。自定义工具栏也复用同一协调器。

| 原注入类型 | 实际实例 | 职责 |
| --- | --- | --- |
| `LivePluginManager` | `DeferredLivePluginManager` | 重写外部操作入口，将真正操作交给父类 |
| `MicrobotPluginManager` | `DeferredMicrobotPluginManager` | 延后执行整个父类启动加载方法 |

原类型与子类类型必须解析为同一单例。子类通过显式的 `super` 方法回调连接加载、监控及关闭流程，避免协调器调用虚方法后再次进入自身造成递归。Guice 集成测试覆盖循环依赖、单例、未修改的本地插件面板注入及真实原加载器行为。

工具栏等待期间禁用脚本操作按钮。`--script` 请求只在初次加载完成后消费，仍保持大小写敏感的完整匹配、内部名称和显示名称匹配、歧义时不启动、不弹窗等已有规则。控制器关闭后忽略迟到的完成回调。

## 已保存脚本的恢复

- 提供 `--script` 时，不先恢复其他已保存为启用的外部脚本；由显式请求选择目标。
- 没有 `--script` 时，恢复唯一保存为启用的可运行外部脚本。
- 如果多个外部脚本保存为启用，记录歧义错误且都不自动启动，避免违反单脚本运行约定；保留原配置，供用户手动选择。
- 默认关闭、隐藏、作者禁用或要求启动时关闭的脚本，不作为自动恢复目标。
- 安全模式继续禁止外部 JAR 加载。

初次加载部分失败不会关闭客户端。后续可以使用原有刷新、导入和重载入口重试；启动失败或用户关闭窗口造成的取消，不会被迟到的就绪回调重新触发。

`LivePluginManager.java` 保持原版，不包含延期状态或新增启动接口。其子类通过原有 `LoadPolicy` 扩展点转发兼容性检查及失败通知，不使用反射修改加载器内部状态。

关闭可以取消尚未开始的任务、解除等待并阻止后续自动启动。原加载器已经执行中的插件构造函数不能被强制中断；协调器会等待原加载结束和清理，不承诺强行终止任意第三方初始化代码。

## 外部脚本项目的配套调整

项目位置：`D:/microbot-example-scripts-standalone`。

原先多个插件的 `startUp()` 同步调用 `MyBot.init()`，而后者在 UDP 接收超时后递归重试。新的初始化控制器让 `startUp()` 快速返回，在后台等待控制端，成功后才回到 EDT 执行原有 UI 注册和脚本启动收尾。

- 初始化受总超时、最大尝试次数和中断取消限制。
- 停止、重启或卸载插件后，旧初始化任务不能迟到启动脚本。
- 初始化失败时通过插件管理器停止本次启动，避免工具栏一直误显示运行。
- UDP 请求先绑定回复端口再发送，避免快速回复发生在监听建立之前；成功、超时和异常均释放 socket。
- 保留控制端地址、端口和消息字段约定，不记录控制端原始回复或登录凭据。
- `PrayerMethod` 的背包、物品和经验查询延后到脚本运行就绪后，避免在 JAR 加载和 Guice 注入阶段访问游戏状态。

## 调试与交接

启动阶段的日志一直写入用户目录下 `.runelite/logs/client.log`，无需进入主窗口才能查看。关注延期登记、窗口和引擎就绪、外部加载开始及完成/失败、脚本后台初始化结果。底层 JAR 诊断继续使用原加载器的日志和失败通知。

涉及源码：

- `MicrobotLauncher.java`：开启延期并在已有启动参数应用后触发就绪检查。
- `MicrobotBootstrap.java`：维护启动参数解析及创建注入器的引导层，复用原 HTTP 客户端构建、原模块和原核心启动方法。
- `launcher/DeferredExternalPluginsModule.java`：只负责将两个原管理器类型绑定到子类单例。
- `launcher/DeferredExternalPluginsLaunchControl.java`：主窗口和引擎就绪、超时及关闭取消。
- `plugins/microbot/externalplugins/DeferredExternalPluginCoordinator.java`：独立管理初次加载完成通知、操作排队、保存状态恢复与取消，转发原加载器功能。
- `plugins/microbot/externalplugins/DeferredLivePluginManager.java`：继承原加载器，重写操作入口及生命周期衔接。
- `plugins/microbot/externalplugins/DeferredMicrobotPluginManager.java`：继承原管理器，只重写启动加载入口。
- `plugins/microbot/externalplugins/LivePluginManager.java`：保持原版，负责原有 JAR 加载、缓存、兼容性检查和热更新。
- `plugins/microbot/externalplugins/MicrobotPluginManager.java`：保持原版，由子类延后调用其原启动方法。
- `plugins/microbot/minimaltoolbar/ExternalScriptLaunchController.java`：等待初次加载再消费启动请求。
- `plugins/microbot/ui/LocalPluginsPanel.java`：保持原版，继续使用原来的注入类型。

`RuneLite.java` 和 `PluginManager.java` 保持原生命周期语义，不把整个插件启动函数搬到后台，也不采用强制终止线程处理不合作的插件。

验证时覆盖启动引导选项兼容、Guice 子类替换、独立协调器、原加载器、Plugin Hub 管理、本地插件面板、启动就绪检查和工具栏交接。原有上游测试不再需要适配协调器依赖。

升级上游时，重点同步 `RuneLite.main()` 中的参数解析和引导步骤。自定义引导器没有复制 TLS/HTTP 实现或 `RuneLite.start()`；命令行兼容契约测试用于及时发现新增、删除或变更的选项。它使用编译期类型和公开/同包 API，不依赖私有字段反射或运行时注入。

检查本次涉及的原有启动和界面文件保持不变：

```powershell
git diff --exit-code HEAD -- runelite-client/src/main/java/net/runelite/client/RuneLite.java runelite-client/src/main/java/net/runelite/client/RuneLiteModule.java runelite-client/src/main/java/net/runelite/client/plugins/PluginManager.java runelite-client/src/main/java/net/runelite/client/plugins/microbot/externalplugins/LivePluginManager.java runelite-client/src/main/java/net/runelite/client/plugins/microbot/externalplugins/MicrobotPluginManager.java runelite-client/src/main/java/net/runelite/client/plugins/microbot/ui/LocalPluginsPanel.java
```

独立协调器及原加载器的定向测试：

```powershell
.\gradlew.bat :client:runUnitTests --tests net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinatorTest --tests net.runelite.client.plugins.microbot.externalplugins.LivePluginManagerTest
```

构建客户端和外部脚本后，应同时使用对应的新产物。仅更换客户端 JAR，旧外部脚本中的同步网络初始化仍可能冻结主窗口。
