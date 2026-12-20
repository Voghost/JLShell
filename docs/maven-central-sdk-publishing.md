# JLShell SDK Maven Central 发布

JLShell 使用 JDK 25 构建，对外发布两个 Java 21 字节码 SDK，Maven 坐标与 Java 源码包名相互独立：

```text
net.oomn.jlshell:plugin-api
net.oomn.jlshell:program-api
```

源码仍使用 `com.jlshell.*` 包名。SDK 发布 POM 会在 CI 中扁平化，移除仅供仓库内部
构建使用的 `com.jlshell:jlshell-parent` 父 POM，并保留 Central 所需的许可证、开发者、
SCM 和依赖元数据。

## 一次性准备

1. 登录 <https://central.sonatype.com/>，申请并验证 `net.oomn` 命名空间。
2. 在 Central Portal 生成 User Token，保存其 username 与 password。
3. 创建用于发布签名的 GPG 密钥，并把公钥发布到可公开查询的 keyserver。
4. 在 `Voghost/JLShell` 的 Actions secrets 中配置：

```text
CENTRAL_USERNAME
CENTRAL_PASSWORD
MAVEN_GPG_PRIVATE_KEY
MAVEN_GPG_PASSPHRASE
```

`MAVEN_GPG_PRIVATE_KEY` 必须是 ASCII armored 私钥，可通过以下命令导出后完整复制到
GitHub secret，私钥和密码不得提交到仓库：

```bash
gpg --armor --export-secret-keys <KEY_ID>
```

## 发布步骤

手动运行 GitHub Actions 工作流 `Publish JLShell SDK to Maven Central`：

- `sourceRef` 默认 `main`。支持已合入 `main` 的提交或标签，也支持明确选择的完整 40 位提交 SHA。
  后者用于独立发布已验证的 SDK 候选代码，工作流核对检出结果与该 SHA 完全一致。
  只上传 SDK，不因此合并或发布同一提交中的桌面改动。分支名仍必须通过 `main` 祖先校验。
- `sdkVersion` 为两个模块指定同一未发布的语义版本。本次补丁为 `2.2.1`。
- 发布前构建两个 SDK 的主包、源码包和 Javadoc 包，检查 Java 21 字节码、扁平化 POM 和
  `plugin-api` 对同版本 `program-api` 的依赖。选择完整 SHA 时请使用包含这些检查脚本的候选提交。
- `autoPublish`：首次发布保持 `false`。工作流会上传并等待 Central 校验，通过后由维护者
  在 Portal 中检查并手动 Publish。确认流程稳定后才可选择 `true` 自动公开。

工作流只发布 `plugin-api` 和 `program-api`，不会上传桌面端其他模块，也不会触发
JLShell 产品安装包发布。Maven Central 已公开的版本不可删除、覆盖或修改。

## 本地验证

常规 API 测试：

```bash
mvn -pl plugin-api,program-api -am test
```

没有中央仓库凭据和正式 GPG 密钥时，可以跳过签名与上传，在本地验证扁平化 POM、
sources JAR 和 javadoc JAR 的生成流程：

```bash
mvn -B -ntp -pl plugin-api,program-api -Pcentral-release \
  -Dgpg.skip=true -Dcentral.skipPublishing=true package
python3 .github/scripts/verify_sdk.py "$(mvn help:evaluate -Dexpression=project.version -q -DforceStdout)"
```

## SDK 2.2.1 文件范围读取与通知

两个 SDK 保留 2.2.0 的 Java 方法签名。程序插件的 `file.readRange` 发现信息明确了
`offset` 和 `length` 是非负整数字节数，默认分别为 0 和 65536。单次最多读取 4 MiB，
文件末尾允许短读。跟踪日志时请按实际返回的字节数推进偏移，检测到文件缩短后重新定位。

会话插件和程序插件的 `showNotification` 文档明确了消息可能出现在通知中心或系统通知中。
仅发送适合展示的短摘要，避免包含凭据、文件内容和命令输出。通知是否展示由宿主实现和用户偏好决定。

## SDK 1.6.0：Swing 插件视图

本次仅提取已在 0.1.68 Beta 验证的公共 API，桌面 Beta 的 UI 实现仍保留在 beta 分支。
同时发布 plugin-api 和 program-api 1.6.0，保持两者依赖版本一致；program-api 本身没有新增接口。

PluginContext 新增两个 default 方法：

- `supportsSwingViews()`：上下文未实现原生 Swing 视图时返回 false。
- `openSwingTab(String, Supplier<JComponent>)`：支持它的宿主在 EDT 调用组件工厂；默认实现抛出 UnsupportedOperationException，且不执行工厂。

新增 default 方法保持现有插件和 PluginContext 实现的兼容性。插件调用 1.6.0 新方法时，应将
最低宿主版本设为 0.1.68，并在调用 openSwingTab 前检查 supportsSwingViews。
早于 1.6.0 的宿主 SDK 根本没有这些方法，不能靠调用新方法来探测该旧宿主的能力。

Maven 坐标：

```xml
<dependency>
    <groupId>net.oomn.jlshell</groupId>
    <artifactId>plugin-api</artifactId>
    <version>1.6.0</version>
    <scope>provided</scope>
</dependency>
```

显式声明 program-api 时同样使用 1.6.0、provided。SDK 发布与桌面安装包发版独立，
本次不触发桌面 Release，也不修改已发布的 v0.1.68 标签。


## 发布工具兼容性

Central 发布插件使用 0.12.0，修复 Maven 3.10 在暂存目录产生 maven-metadata-local.xml / _remote.repositories、导致 Central 报 Bundle has content that does NOT have a .pom file 的问题。升级依据：https://central.sonatype.org/publish/publish-portal-maven/#0120-13-oct-2026 。


## SDK 1.7.0：只读宿主字体

Session、Program 和 Program 会话贡献通过 `context.fonts()` 读取终端、界面字体，
并使用 `onTerminalFontChanged` / `onUiFontChanged` 订阅变更。不提供写入宿主字体的 API。
`FontSpec` 为 UI 技术栈无关的不可变配置；订阅的首个值、排序与生命周期约定见
[`plugin-fonts.md`](plugin-fonts.md)。

同时发布 `net.oomn.jlshell:plugin-api:1.7.0` 和 `net.oomn.jlshell:program-api:1.7.0`。
program-api 无新增接口，只保持两包版本及依赖一致。新 SDK 的使用需要包含对应实现的
宿主；SDK 独立发布不代表已有 0.1.71 Beta 已支持该字体能力。

## SDK 2.0.0 与 Java 25

`plugin-api` 和 `program-api` 同时发布 2.0.0。移除 JavaFX 页面、属性及集合契约，
页面使用 Swing 组件工厂，属性变更使用 `ObservableValue` 和可注销的 `Registration`。
1.x 插件需要迁移并重新编译。SDK 保留 Java 21 字节码，宿主与打包运行时使用 Java 25。
已发布的 0.2.2 及更早宿主应继续使用 1.x，新 SDK 需要新版纯 Swing 宿主。

升级 Java 25 的首个桌面安装包必须选择 `update_type=full`，因为旧 Java 21 运行时
无法执行新版宿主字节码。Release 工作流默认完整更新，后续同一运行时的 JAR 更新
需将 `min_launcher_version` 设为首个包含 Java 25 运行时的桌面版本。
