# JLShell 插件开发规范（Coding Agent 版）

本文供编写、修改和审查 JLShell 插件的 coding agent 使用。目标是让插件遵守当前 SDK 的作用域、生命周期、安全、打包和验证约定。本文不替代 Java 接口定义：遇到差异时，以所依赖的已发布 SDK 和本仓库 `plugin-api/`、`program-api/` 源码为准，并在同一 PR 更新本文。

开始编码前必须阅读：

- [`plugins/README.md`](../plugins/README.md)：工程内插件构建、静态清单和商店发布规范。
- [`docs/plugin-package-spec.md`](plugin-package-spec.md)：JAR 的机器可校验包格式。
- [`docs/plugin-and-external-api-guide.md`](plugin-and-external-api-guide.md)：能力总线及本机 JSON-RPC 使用指南。
- [`program-api/README.md`](../program-api/README.md)：扩展宿主 JSON-RPC 的独立 SPI。
- 至少一个对应作用域的可运行示例：`plugins/plugin-program-demo` 或 `plugins/plugin-session-demo`。

## 1. 先确定扩展边界

| 需求 | 采用的 API | 说明 |
| --- | --- | --- |
| 全局设置、后台任务、账号集成、项目配置、连接前处理 SSH 路由 | `JlShellProgramPlugin` + `ProgramPluginContext` | 程序生命周期，全应用只加载一次；首选的产品插件形态 |
| 为当前 SSH 会话提供终端标签、远程文件/命令操作 | `JlShellPlugin` + `PluginContext` | 会话作用域；仅在确实需要独立 Session 插件时使用 |
| 一个程序插件同时有全局功能和 SSH 会话界面/操作 | Program 插件的 `sessionIntegration()` | 不要为同一个产品再造第二个 Session JAR、插件 ID 或安装步骤 |
| 向 JLShell 本机 `/rpc` 增加 JSON-RPC 方法 | `ProgramApiProvider`（通常与 `JlShellProgramPlugin` 同类实现） | 扩展宿主 JSON-RPC 时才需实现此 SPI |

不要仅因为操作发生在 SSH 会话中，就默认拆成 Session 插件。若功能需要全局设置、登录态、后台 Connector/Agent、项目配置或连接路由，应由一个 Program 插件负责全局生命周期，再通过 `sessionIntegration()` 或其他 Program 扩展点接入会话。

公开 SDK 的 Maven 坐标为 `net.oomn.jlshell:plugin-api` 和 `net.oomn.jlshell:program-api`。本文以 2.2.1 的 Swing 接口为例，页面和设置中心的接入方式见[插件页面指南](plugin-swing-views.md)。独立插件不能通过源码路径依赖桌面端仓库。

```xml
<dependency>
    <groupId>net.oomn.jlshell</groupId>
    <artifactId>plugin-api</artifactId>
    <version>${jlshell.plugin-api.version}</version>
    <scope>provided</scope>
</dependency>
```

`plugin-api` 依赖 `program-api`。直接使用后者的类型时，可显式声明相同版本的 `provided` 依赖。

## 2. 必须遵守的公共契约

### 身份与兼容性

- 插件 ID 使用稳定的小写反向域名，例如 `com.example.deploy-tools`；发布后不得更改。
- 插件版本使用 SemVer。代码 `version()`、`META-INF/jlshell-plugin.json`、JAR Manifest 和商店版本必须一致。
- 作用域只能是 `PROGRAM` 或 `SESSION`，并与 SPI 文件、网站插件记录一致。
- 声明实际支持的 `minHostVersionInclusive()`；在可确定兼容上限时也声明 `maxHostVersionInclusive()`。不要为了消除警告写虚假的宽泛范围。
- 设置页、项目扩展和会话贡献均应适配主题及语言。可实现 `displayName(Locale)`、`description(Locale)` 并使用宿主 i18n。

### ServiceLoader 和静态包清单

每个插件 JAR 都必须包含 UTF-8 文件 `META-INF/jlshell-plugin.json`。清单 `id`、`version`、`scope`、`entrypoint`、`minHostVersion`、`maxHostVersion` 必须与实现及包声明一致。

- `PROGRAM` 插件入口文件：`META-INF/services/com.jlshell.plugin.api.JlShellProgramPlugin`
- `SESSION` 插件入口文件：`META-INF/services/com.jlshell.plugin.api.JlShellPlugin`
- 一个插件包只能声明一种作用域和一个入口实现。Program 插件若还实现 `ProgramApiProvider`，仍只登记 `JlShellProgramPlugin`，不要增加第二个 ServiceLoader 文件。
- JAR 必须是可独立分发的 fat JAR；保留 `META-INF/services` 内容，确保 Shade 使用 `ServicesResourceTransformer`。
- 包格式细节和全部清单字段见 [`plugin-package-spec.md`](plugin-package-spec.md)，构建细节见 [`plugins/README.md`](../plugins/README.md)。

### 生命周期及错误隔离

- `activate(...)` 只做轻量初始化和注册；不要在调用线程等待网络、SSH、磁盘、进程或长时间计算。
- Program 插件在 `deactivate()` 中关闭所有注册句柄、线程池/子进程、定时任务、事件订阅、会话控制器、网络隧道和本地端口。
- Session 插件在 `deactivate()` 与 `PluginView.onSessionClosed()` 中释放对应会话资源。清理逻辑必须可重复安全调用；不要依赖进程退出替插件清理。
- 保存注册返回的 `Registration`/`AutoCloseable`，停用时调用 `close()`。不要缓存已撤销的 `PluginContext`、`SshSessionContext` 或项目表单上下文。
- 所有外部输入都要校验。异步操作以 `CompletableFuture` 返回并显式处理失败；记录有用的异常上下文，但不记录密码、Token、私钥、完整授权响应或敏感命令输出。
- 插件异常必须限制在插件功能内并通过插件日志 API 记录；不得让设置页、主窗口或其他插件因插件自身故障而不可用。

## 3. 使用 Plugin API 的规则

### Program 插件

`JlShellProgramPlugin.activate(ProgramPluginContext)` 是全局启动点。`settingsView(...)` 与 `preferencesView(...)` 返回 `Supplier<JComponent>`，由宿主在 EDT 创建组件。`ProgramPluginContext` 主要扩展点：

- `capabilityRegistry()` / `capabilityBus()`：注册和调用插件能力。
- `workspace()` 提供跨会话操作。通过稳定的连接与会话 ID 选择目标，避免焦点变化影响操作。
- `sessionIntegration()`：注册本 Program 插件拥有的会话贡献。
- `connectionIntegration()`：连接 SSH 前异步建立本地路由。
- `projectIntegration()`：为新建/管理项目贡献配置 UI 和校验。
- `accountSession()`：读取宿主登录状态，并以当前登录态调用宿主允许的同源 Website API。
- `storage()` / `secureStorage()`：分别保存普通插件私有数据和宿主加密的敏感数据。
- `hostEvents()`：订阅宿主发布的只读事件；保存并关闭订阅句柄。

接口可能返回 `unavailable()` 或旧宿主的 `null`。调用前检查 `available()` 方法或 `null`；功能不可用时向用户展示清晰说明，不要启动半配置状态的连接流程。

### 为新建和编辑连接提供类型

桌面端以插件 ID 和类型 ID 共同标识扩展连接。示例见[连接扩展包](../plugins/plugin-connection-pack/README.md)。开发时使用同一源码树的 `plugin-api`，执行 `mvn -Pwith-plugins verify`。示例插件声明最低宿主版本 0.3.11，旧 SDK 无以下接口。已有插件无需改动，三个方法在 `JlShellProgramPlugin` 上都有默认实现。

- `connectionKinds(Locale)` 返回本地化的 `List<ConnectionKind>`。使用稳定且唯一的小写 ID，端口为 0 时隐藏端口框，按需显示可选用户名。宿主只查询已激活的插件。
- `validateConnection(ConnectionEndpoint, Locale)` 校验类型、目标、端口和用户名。元数据和校验可能在 EDT 调用，不进行 I/O。校验失败抛出带本地化提示的 `IllegalArgumentException`，不得回显敏感输入。
- `connectionView(ConnectionEndpoint, Locale)` 在 Swing EDT 上重新校验输入并为本次连接返回独立的 `JComponent`。网络访问、读写文件和加载原生库在后台执行，界面更新切回 EDT。页面实现 `AutoCloseable`，关闭时取消任务并释放连接。插件停用时也应清理全部页面，允许重复关闭。不要启动外部应用或向宿主传递命令行。

目标和用户名以普通字段保存，并可能随项目导出。密码、令牌、签名链接不得写入目标、错误或日志。认证在页面内完成。该接口不提供 SSH 凭据，也不走 SSH 连接路由。插件缺失或停用时保留原连接，禁止替换成其他提供者。验证保存后重开、非法输入、多页隔离、关页、停用和重新启用。另使用最终分发包与自带运行时验证协议交互，检查打包裁剪和类加载是否影响功能。

### 单一 Program 插件贡献 SSH 会话

用 `ProgramPluginContext.sessionIntegration().register(ProgramSessionContribution)` 注册会话入口。宿主对每个会话调用 `activate(PluginContext)`，返回 `ProgramSessionController`，并在会话结束、插件停用或程序退出时关闭它。

- 每个 Program 插件最多贡献一个入口；多个 SSH 会话可同时各自运行。
- 从传入的 `PluginContext.sshSession()` 获取 `SshSessionContext`，先处理 `Optional.empty()`。
- 通过 API 门面使用命令、交互式命令、文件、日志和服务器状态服务；不要反射或访问 JLShell 内部 SSHJ/Core 类型。
- 每个会话单独维护资源与状态；连接结束后释放本地隧道、交互命令、监听器和 UI。

### 连接前路由

需要把保存的 SSH 连接导向 Link Connector 等本地桥接时，使用 `connectionIntegration()` 注册 `ProgramConnectionRouteContribution`：

- `supports(ConnectionRouteRequest)` 只依据连接 ID、项目 ID、主机、端口、用户名等非敏感字段判断，不把凭据当路由参数。
- `route(...)` 异步返回 `ConnectionRoute`。目标只允许 `127.0.0.1` 或 `::1`；不要尝试绕过宿主限制把用户连接静默改向远程任意地址。
- 将 Connector/隧道资源包装为 `lease`，确保连接失败、连接关闭或插件停用后释放。
- 可用 `gatewayId` 隔离不同 Agent 的主机密钥记录；必须传稳定且有效的 Agent UUID。
- 不存在已配置路由时应返回明确的不可用/配置引导，不要隐式退回可能泄漏或绕过策略的连接方式。

### 项目配置与修复 UI

通过 `projectIntegration()` 注册 `ProjectCreationContribution`。`createView` 和 `createManagementView` 只构建 UI；分别通过 `validate`、`validateManagement` 返回可面向用户的校验说明；保存后用事件更新外部状态。

- 新建项目使用 `ProjectCreationContext`；现有项目配置使用 `ProjectManagementContext`。
- 管理视图应明确显示当前连接/Agent/路由状态，以及修复、重新验证、禁用或移除入口。
- 视图中的临时 `state` 只属于当前对话框，不应当作为持久化配置。持久数据放插件 `storage()`，敏感值放 `secureStorage()`。
- 不可用的项目 API 要允许用户继续使用宿主其他功能；不要让插件创建或修改逻辑阻断主程序项目管理。

### 插件能力总线

用 `Capability.builder("actionName")` 注册插件能力；宿主在注册时注入插件 ID。能力处理器应校验 JSON 参数、访问范围、最大输入、超时和失败状态，并返回异步结果。

- 能力名称简洁且在本插件内唯一；不要在能力名里重复插件 ID。
- 提供 `description` 和适用时的 `inputSchema`，但不能假定宿主会执行完整 JSON Schema 校验。
- `requiresSession(true)` 的能力必须确认 `CapabilityContext.sshSession()` 存在。
- 全局能力用 `sessionId = null`；会话能力必须指定目标会话，不能跨会话隐式访问。
- 不要把插件能力误当成 `program-api` 的 JSON-RPC 方法；两者注册和暴露边界不同。

## 4. 使用 Program API 的规则（仅按需）

当功能需要对 JLShell 本机 `/rpc` 注册 JSON-RPC 2.0 方法时，实现 `ProgramApiProvider` 并向 `ProgramApiContext.registry()` 注册。方法返回 `CompletableFuture<JsonElement>`，名称使用插件专属命名空间（例如 `vendor.feature.status`）。

- 一般的 `JlShellProgramPlugin` 功能不需要实现 `ProgramApiProvider`。
- 如同一实例同时实现两者，插件加载器通过 `JlShellProgramPlugin` 发现它，并分别调用 `activate(ProgramPluginContext)` 和 `activate(ProgramApiContext)`；不要重复登记入口。
- 禁止占用宿主保留方法，包括 `session.*`、`command.run`、`api.token`、`api.methods`、`capability.list`、`capability.invoke`。注册冲突会导致插件激活失败。
- `ProgramApiContext.sessions()` 提供连接/断开/查询/命令执行，调用前必须检查参数并设置合理超时。
- `ProgramApiContext.accountSession()` 是宿主账号网关；优先使用它访问账户服务。访问令牌绝不通过 `AccountSession` 暴露。
- `ProgramApiContext.apiToken()` 属于高权限本机 API 凭据。除非需求确实必须使用，禁止读取；绝不写日志、持久化到普通配置、返回给 RPC 客户端或发送到远程服务。
- 通过 `ProgramApiContext.executor()` 或异步服务执行工作；不要阻塞 API 请求线程，也不要将内部异常堆栈、文件路径、凭据返回给外部调用者。

## 5. 登录、存储和安全底线

- 插件登录默认复用 JLShell 的 Program 登录态。先查看 `accountSession().snapshot()`，并用 `accountSession().request(AccountRequest)` 请求宿主允许的 Website API；不得自行做密码登录、保存/刷新/复制宿主 JWT 或创建第二套设备态。
- `AccountSession` 是非敏感快照，不包含 access token；不要尝试从 `baseUrl`、日志或内部文件推导 Token。
- 普通偏好设置使用插件隔离的 `PluginStorage`。Token、密钥、Agent 凭据等只使用 `SecureStorage`，且先检查 `available()`；不可用时应阻止需要密钥的操作并说明原因，不能回退为明文文件或普通存储。
- 不得在日志、通知、异常文本、UI 截图、插件清单、示例配置、测试输出、URL 或普通存储中放置秘密。
- 外部 JAR 插件是不可信代码。`PluginAccessPolicyProvider` 只对宿主认可的受信任加载源生效；不能把它作为外部插件提高权限的方案。
- 最小权限原则：只申请实现功能所需的能力，只路由指定连接/目标，只暴露必要的 RPC 方法。
- 插件不应假设 `PluginContext` 扩展在旧 Host 一定存在；检查可选能力并提供兼容提示。不要用反射猜测宿主实现类。

## 6. UI 和并发要求

- Swing 组件创建及更新在 EDT 执行。后台回调使用 `SwingUtilities.invokeLater(...)` 返回 EDT，并确认视图仍然有效。
- 所有网络、SSH/SFTP、文件 I/O、子进程等待、数据库访问和重计算都必须异步，不可在 `activate`、`settingsView`、`supports` 或 UI 事件线程同步等待。
- 禁止无界线程创建。线程池、定时任务和子进程应由插件持有，并在生命周期结束时关闭。
- 对等待、重试和读取设置上限；使用退避，提供取消/停止入口和清楚的忙碌/失败状态。
- 插件 UI 要处理窄窗口、暗色/亮色主题、空状态、离线状态、错误恢复和国际化，不依赖网络成功才能打开设置页。

## 7. 构建、测试与交付门槛

插件应是可独立构建的 Java 21 Maven 工程。API 依赖标记 `provided`。Fat JAR 要包含插件自己的运行时依赖，但不得包含：

- `net.oomn.jlshell:plugin-api`、`net.oomn.jlshell:program-api`
- Gson、SLF4J/Logback 等宿主提供的类。Swing 宿主也不提供 JavaFX 运行时，旧插件应先迁移页面
- JLShell 内部 `com.jlshell.*` 实现类

提交前至少完成：

1. `mvn test`（或对独立插件执行完整模块测试），覆盖参数校验、错误和生命周期清理。
2. `mvn package` 生成 fat JAR；确认 ServiceLoader、静态清单和 Manifest 三方一致。
3. 检查 fat JAR 不包含 SDK/宿主类：

   ```bash
   jar tf target/*-fat.jar | rg '^(com/jlshell/plugin/api|com/jlshell/program/api|javafx/|org/slf4j/)'
   ```

   命令应无匹配；若项目还存在其他宿主包前缀，也必须逐一检查。

4. 在支持范围内的 JLShell 中验证安装/加载、设置页、启用、停用、重启升级和失败恢复。
5. 对 Program 会话贡献，覆盖两个并发 SSH 会话、断开其中一个、插件停用、应用退出均清理隔离正确。
6. 对连接路由，覆盖路由建立失败、SSH 握手失败、会话正常关闭和重复关闭均释放 lease。
7. 对登录和存储，覆盖未登录、登录过期、API 失败、SecureStorage 不可用；不打印或落盘敏感内容。
8. 对商店发行的最终 JAR 计算并核验大小与 SHA-256；同一插件版本永不覆盖。

## 8. Coding Agent 完成任务时的输出

提交代码前，agent 的最终说明至少要给出：

- 插件类型、作用域、稳定插件 ID 和新增/修改的 API 接口。
- 修改文件、运行过的测试命令及结果；未通过或未执行的检查要明确说明。
- 安全敏感面：登录态、秘密存储、子进程、连接路由和权限策略分别如何处理。
- Fat JAR 检查结果、版本兼容范围和商店清单一致性。
- 任何尚未支持的旧 Host API、外部服务或用户配置前置条件。

没有足够证据验证的功能，不得在总结中声称已完成。
