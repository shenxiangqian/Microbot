# OAuth 直登与凭据轮换实现报告

> 分析日期：2026-11-30  
> 目标：Microbot / RuneLite injected-client 1.13.8 认证链  
> 工具链：`javap`、Gradle、JUnit、MockWebServer

## 目标与结论

本次工作为现有 Session 直登增加 OAuth 模式，并保持角色选择仍由 `--character-id` 完成。实现接受 `--access-token`、`--refresh-token` 和 `--character-id`；当 OAuth 与 `--session-id` 同时出现时，OAuth 优先，Session 凭据不会写入或参与登录。

角色凭据按明文保存到：

```text
~/.runelite/oauth-credentials/<character-id>.properties
```

文件只包含：

```properties
JX_ACCESS_TOKEN=<access-token>
JX_REFRESH_TOKEN=<refresh-token>
```

## 协议证据

对 injected-client 的 JVM ABI 和字节码调用链进行核对后，确认了以下接口：

| 用途 | 请求 |
|---|---|
| 验证 access token | `GET https://auth.jagex.com/public/v1/games/YCfdbvr2pM1zUYMxJRexZY/play`，使用 Bearer 认证 |
| 刷新 Token | `POST https://auth.jagex.com/shield/oauth/token`，使用 RuneLite 桌面客户端公开凭据及 refresh-token grant |
| 注入刷新回调 | `OAuthApi.setRefreshTokenRequester(RefreshAccessTokenRequester)` |

这里的 access/refresh token 必须签发给 `com_jagex_auth_desktop_runelite`。refresh token 与 OAuth client 绑定；由 `com_jagex_auth_desktop_launcher` 签发的 Launcher Token 即使刚生成，也会在 RuneLite `/play` 和 refresh 链路返回 `HTTP 400 / invalid_grant`。Launcher Token 要登录游戏必须继续执行 Launcher id-token、game consent、game id-token 和 session-id 链，不能直接当作 RuneLite Token 使用。

原生客户端在同时读取 access/refresh token 后会先触发一次 refresh。为满足“先验证现有 access token”的要求，实现会让第一次原生刷新回调返回已经验证或刷新好的当前 Token；后续刷新才访问 OAuth 刷新接口。

## 凭据选择流程

```mermaid
flowchart TD
  start([OAuth 启动]) --> lock[获取 character-id 独占锁]
  lock --> local_access{本地 access 可用?}
  local_access -- 是 --> persist_local[使用本地 Token]
  local_access -- 否 --> local_refresh{本地 refresh 成功?}
  local_refresh -- 是 --> persist_local_refresh[原子保存轮换 Token]
  local_refresh -- 否 --> cli_access{启动参数 access 可用?}
  cli_access -- 是 --> persist_cli[原子保存启动参数 Token]
  cli_access -- 否 --> cli_refresh{启动参数 refresh 成功?}
  cli_refresh -- 是 --> persist_cli_refresh[原子保存轮换 Token]
  cli_refresh -- 否 --> fail([脱敏失败并保留旧文件])
  persist_local --> client[注入刷新回调并启动客户端]
  persist_local_refresh --> client
  persist_cli --> client
  persist_cli_refresh --> client
  client --> runtime_refresh{运行期需要刷新?}
  runtime_refresh -- 是 --> write_first[先原子落盘]
  write_first --> return_tokens[再把新 Token 返回客户端]
```

严格回退顺序为：

1. 本地 access token。
2. 本地 refresh token。
3. 启动参数 access token。
4. 启动参数 refresh token。

同一角色的锁保持到 JVM 退出。刷新成功后先用同目录临时文件写入并强制刷盘，再执行原子替换；写入失败时不更新内存 Token，也不破坏旧凭据文件。

## 安全与隐私处理

- Token、character ID、代理凭据和账号目录均从启动参数日志中脱敏。
- `JX_ACCESS_TOKEN`、`JX_REFRESH_TOKEN` 等敏感 JVM 属性从 JVM 参数日志中脱敏。
- 认证异常只记录来源、方法和错误类别，不记录 Token 或角色 ID。
- POSIX 环境收紧目录、凭据文件和锁文件权限；Windows 继承当前用户目录 ACL。
- OAuth 模式会关闭 injected-client 自带的非原子凭据导出，避免与角色文件竞争写入。
- 按集成要求，凭据文件本身是可由外部软件读取的明文；启动器和外部软件应避免复制或记录真实 Token。

## 验证结果

```powershell
.\gradlew.bat :client:compileJava
.\gradlew.bat :client:assemble
```

- `:client:compileJava`：通过。
- `:client:assemble`：通过，生成 shaded JAR 与 `Launcher.jar`。
- 目标测试：使用临时 Gradle init script 将 `compileTestJava` 的输入限定为三个 OAuth 相关测试类后，17 个测试全部通过；覆盖 OAuth 优先级、四级回退、Token 轮换、首次原生刷新旁路、原子文件、旧文件保留、角色锁、日志脱敏以及安全 HTTP/OAuth 错误诊断。
- 标准 `:client:runUnitTests --tests ...` 在执行筛选前仍会编译全部测试源码，目前被两个既有、无关的测试编译错误阻塞：`MicrobotPluginListPanel.HubRow` 已不存在，以及旧 `Rs2GameObject` 包路径已不存在。本次实现未修改对应代码。

## 启动示例

```powershell
java -jar .\runelite-client\build\libs\Launcher.jar `
  --access-token '<access-token>' `
  --refresh-token '<refresh-token>' `
  --character-id '<numeric-character-id>'
```

仅支持连字符参数名，不支持下划线别名。
