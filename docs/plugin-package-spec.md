# JLShell 插件包规范 v1

本文定义 JLShellWebsite 可接收的插件包格式，也是 JLShell 客户端安装和加载插件的静态契约。网站只读取 JAR 条目，不加载入口类，也不执行插件代码。

## 基本约束

- 插件包必须是可独立分发的 fat JAR。
- 一个包只能属于 `PROGRAM` 或 `SESSION` 一种作用域，插件创建后不可改变作用域。
- 插件 ID 是全局唯一、不可变的小写反向域名，例如 `com.example.terminal-tools`。
- 版本必须符合 SemVer 2.0，已上传的同名版本不得覆盖。
- 包内不得包含 JLShell Plugin API、JavaFX 或 SLF4J 的宿主类。
- 默认最大包体积为 50 MB，实际限制以服务端配置为准。

## 静态清单

每个 JAR 必须包含 UTF-8 JSON 文件：

```text
META-INF/jlshell-plugin.json
```

完整示例：

```json
{
  "schemaVersion": 1,
  "id": "com.example.terminal-tools",
  "version": "1.2.0",
  "scope": "SESSION",
  "entrypoint": "com.example.terminal.TerminalToolsPlugin",
  "defaultLocale": "zh-CN",
  "displayName": "终端工具箱",
  "description": "为当前连接提供常用终端操作。",
  "translations": {
    "en": {
      "displayName": "Terminal Tools",
      "description": "Common terminal actions for the active session."
    }
  },
  "author": "Example Team",
  "license": "Apache-2.0",
  "website": "https://example.com/terminal-tools",
  "repository": "https://github.com/example/terminal-tools",
  "minHostVersion": "0.2.0",
  "maxHostVersion": "1.0.0"
}
```

字段说明：

| 字段 | 必填 | 规则 |
| --- | --- | --- |
| `schemaVersion` | 是 | 首版固定为 `1` |
| `id` | 是 | 小写反向域名，最长 128 字符 |
| `version` | 是 | SemVer 2.0 |
| `scope` | 是 | `PROGRAM` 或 `SESSION` |
| `entrypoint` | 是 | 完整 Java 类名 |
| `defaultLocale` | 建议 | 默认 `zh-CN` |
| `displayName` | 是 | 默认最长 100 字符 |
| `description` | 是 | 插件公开介绍 |
| `translations` | 否 | locale 到名称/介绍的映射 |
| `author` | 是 | 作者或组织 |
| `license` | 否 | 建议使用 SPDX 标识 |
| `website` | 否 | HTTPS 官网地址 |
| `repository` | 否 | HTTPS 源码仓库地址 |
| `minHostVersion` | 否 | 最低兼容 JLShell SemVer |
| `maxHostVersion` | 否 | 最高兼容 JLShell SemVer |
| `workbench` | 否 | PROGRAM 工作台的左侧入口与导航选项 |

清单 `id`、`version` 和 `scope` 必须与网站中创建的插件及版本声明一致。

## 程序级工作台

实现 `JlShellProgramPlugin.workbenchView(context)` 并返回非空的 Swing 组件供应器，即可获得欢迎页和左上工具栏入口。
如需提供导航树，还应实现带 `navigation`、`reveal` 参数的重载，在创建工作台时将导航组件交给 `navigation.accept(...)`。
工具栏入口由宿主根据已启用的插件清单生成，按插件 ID 区分同名工具，不需要改动 Java SDK。

数据库连接工具可在静态清单根对象中加入以下字段。

```json
{
  "workbench": {
    "icon": "database",
    "order": 100,
    "navigation": "exclusive",
    "acceptsSsh": false
  }
}
```

| 选项 | 声明了 `workbench` 时的默认值 | 作用 |
| --- | --- | --- |
| `icon` | `plugin` | 使用宿主单色图标，如 `database`、`server`、`chat`、`terminal`、`folder`、`monitor`、`computer`。未知名称使用插件图标。 |
| `order` | `500` | SSH 固定在首位，其余工具按整数升序排列，同序按插件 ID 排列。空间不足时可在更多菜单中打开。 |
| `navigation` | `shared` | `shared` 将导航放在 SSH 连接列表下方。`exclusive` 让导航占用整个左栏，点击 SSH 可返回终端。 |
| `acceptsSsh` | `false` | 设为 `true` 且实现 `addWorkbenchConnection` 后可通过 SSH 连接右键菜单添加连接。此设置只控制菜单展示，不授予任何额外权限。 |

旧插件可以省略整个 `workbench` 对象。此时宿主保留会话图标、共享导航和 SSH 右键菜单，排序值为 500。
旧版宿主会忽略可选的 `workbench` 字段。

### 与终端共用标签及分屏

使用 SDK 2.2.0 的程序插件可在工作台根组件上设置 `jlshell.workspace.tabs.v1 = Boolean.TRUE`。
支持此功能的宿主在挂载时将该属性替换为 `BiConsumer<String, JComponent>`。
调用前请检查实际类型，旧宿主仍由插件自行展示页面。未声明此属性的插件保持独立工作台。

- 通过 `accept("open", page)` 打开新页面，重复传入同一组件会定位已有页面。首次打开业务页时，宿主移除临时的插件欢迎标签。页面必须是尚未加入其他容器的组件。
- 首次打开前可在页面设置 `jlshell.tab.title`、`jlshell.tab.tooltip` 两项纯文本及 `jlshell.tab.icon` 单色 Swing 图标。标题和提示不得含密钥、令牌或连接 URL。
- 用户关闭标签时，宿主调用页面可选的 `jlshell.tab.close`（`BooleanSupplier`）。需要保留草稿时返回 `false`，否则由插件清理业务状态并返回 `true`。
- 插件已自行确认断开连接并清理页面时，可调用 `accept("remove", page)` 直接移除。插件停用后旧回调失效，插件仍应在 `deactivate` 中释放全部资源。
- 宿主将该工作台最近选中的页面写到根组件的 `jlshell.workspace.active.v1`。组件操作在 EDT 进行。页面与终端共享排序、分屏和标签菜单，不会取得终端会话身份。

### 恢复工作台

插件自行保存页面业务状态，宿主通过稳定标识重建标签顺序、各分屏和当前页。以下属性均为可选项。

- 新建或恢复页面时，在 `open` 前将 `jlshell.tab.restoreId` 设置为该页稳定的 UUID 字符串。不要使用连接地址、SQL 或凭据作为标识。重命名时可更新 `jlshell.tab.title`，宿主会同步标签标题。
- 恢复已有页面时，在调用 `open` 期间设置 `jlshell.tab.restoring = Boolean.TRUE`，避免逐个切换焦点。插件上次的活动页可另设 `jlshell.tab.restoreActive = Boolean.TRUE`，供用户切回该插件时定位。
- 异步恢复时，在挂载前将根组件的 `jlshell.workspace.restored` 设置为 `Boolean.FALSE`，完成后改为 `Boolean.TRUE`，失败时也要通知宿主结束等待。
- 根组件可提供 `jlshell.workspace.flushAsync`（`Supplier<CompletableFuture<Void>>`）。宿主在 EDT 调用它以取得快照，插件在后台完成存储后结束这个 Future。未提供时，宿主会调用可选的 `jlshell.workspace.flush`（`Runnable`）。

## SPI 文件

Session 级插件必须提供：

```text
META-INF/services/com.jlshell.plugin.api.JlShellPlugin
```

程序级插件必须提供：

```text
META-INF/services/com.jlshell.plugin.api.JlShellProgramPlugin
```

SPI 文件只能声明一个非注释入口，并且必须与清单 `entrypoint` 完全一致：

```text
com.example.terminal.TerminalToolsPlugin
```

对应 `.class` 必须存在于 JAR 中。一个 JAR 同时包含两种 SPI 文件会被拒绝。

## 服务端静态校验

上传完成后，服务端至少检查：

- 声明大小、实际大小和 SHA-256。
- JAR 是否可读取、清单是否存在及 JSON 是否有效。
- ID、SemVer、作用域、入口类和兼容范围。
- SPI 文件、入口类及清单是否一致。
- 绝对路径、`..`、反斜杠路径、重复条目。
- 条目数量和解压后总体积，避免 ZIP Bomb。
- 是否错误打包 `com/jlshell/plugin/api/`、`javafx/`、`org/slf4j/`。

校验通过只代表结构符合规范，不代表代码可信。首版不执行恶意软件扫描，也不会运行插件测试。

## 构建建议

插件应把自身第三方依赖打入 fat JAR，但将下列依赖设为 `provided` 或等价范围：

- JLShell Plugin API
- JavaFX
- SLF4J API

发布前应在 CI 中验证 JAR 内容、计算 SHA-256，并保留与网站返回值一致的校验值。

## 版本与兼容

- 同一版本永久不可覆盖；修复后发布新的 SemVer。
- 网站升级接口只从已审批、未封禁、兼容当前宿主版本的版本中选择最高 SemVer。
- `maxHostVersion` 为空表示不设上限，`minHostVersion` 为空表示不设下限。
- 已审批版本会保留用于旧客户端，但管理员可因安全原因封禁下载。
