# Swing 插件页面

## 当前源码契约

Plugin SDK 的页面、设置与项目扩展接口使用 Swing 工厂。开发前请参考[插件开发检查表](plugin-development-agent-guide.md)。排查 0.1.68 Beta 的旧包时，可查阅[历史兼容性说明](legacy-plugin-self-check.md)。

- `PluginView.createView(PluginContext)` 返回 `Supplier<JComponent>`。
- `PluginContext.openTab(String, Supplier<JComponent>)` 委托给 `openSwingTab`。工厂在 EDT 执行，插件激活时可以只登记工厂。
- `JlShellProgramPlugin.settingsView(ProgramPluginContext)` 返回 `Supplier<JComponent>`，没有设置页时返回 `null`。
- `ProjectCreationContribution.createView` 和 `createManagementView` 返回 `Supplier<JComponent>`。
- `themeNameProperty()`、`localeProperty()`、项目名称与描述返回 SDK 自有的只读 `ObservableValue<T>`。通过 `get()` 读取，通过 `subscribe(...)` 订阅。订阅包含初始快照，返回的 `Registration` 用于注销。
- `program-api` 的 RPC、账号与会话接口继续独立于界面技术栈。

这些接口变更涉及二进制兼容性。使用旧页面返回类型或 JavaFX 属性的插件需要迁移并重新编译。仅替换插件的 SDK JAR 无法完成迁移。加载器会记录无法加载的外部插件并继续扫描其他 JAR。

插件激活在后台串行执行，页面工厂与组件更新在 Swing EDT 执行。激活期间登记页面即可提前绘制，网络或文件操作继续异步完成。

## 设置中心的统一操作

Program 插件可通过 `preferencesView(context)` 提供独立页面。宿主按需创建页面，切换分类保留编辑内容，窗口关闭时释放实现了 `AutoCloseable` 的页面。

要使用设置中心的表单样式和底部「应用」「确定」，在页面根组件上通过 `putClientProperty` 设置以下属性。此约定使用 Swing 和 JDK 类型，无需引入宿主实现。

| 属性 | 用途 |
| --- | --- |
| `jlshell.preferences.apply` | 创建页面时设置 `Supplier<CompletableFuture<Boolean>>`。宿主从 EDT 调用，插件在后台保存。返回 true 表示成功，返回 false 时窗口保留并显示出错页面，由插件提示错误。 |
| `jlshell.preferences.dirty` | 编辑后设为 true，加载或成功保存后设为 false。宿主会处理已访问且有更改的页面。 |
| `jlshell.preferences.busy` | 加载、保存等操作期间设为 true，完成后恢复为 false。在此期间宿主禁用「应用」「确定」。 |
| `jlshell.preferences.invalidField` | 校验失败时可设置为本页内的错误控件，宿主会在恢复页面后滚动并聚焦它。修正后清空。 |
| `jlshell.preferences.integrated` | 由支持该约定的宿主在接管保存后设为 true。监听此属性再隐藏插件自己的保存按钮，旧版宿主可继续独立保存。 |

在 EDT 上更新这些属性。取消关闭不会调用保存函数。独立执行的删除等即时操作应在操作前明确提示。多个页面按顺序保存，不提供跨页回滚。

## 页面工厂

```java
@Override
public Supplier<JComponent> createView(PluginContext context) {
    return () -> {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JLabel("Session tools"), BorderLayout.NORTH);
        JButton action = new JButton("Run uptime");
        action.addActionListener(event -> context.sshSession().ifPresent(ssh ->
            ssh.commandExecutor().execute("uptime").whenComplete((output, error) ->
                SwingUtilities.invokeLater(() -> {
                    action.setText(error == null ? output.stdout() : error.getMessage());
                }))));
        panel.add(action);
        return panel;
    };
}
```

网络、磁盘、采样和数据库操作放到后台。工厂与 Swing 控件操作放到 EDT。页面实现 `AutoCloseable` 时，宿主在移除标签或关闭会话时释放资源，页面自身的关闭方法应允许重复调用。

## 状态订阅

```java
Registration subscription = context.themeNameProperty().subscribe(theme ->
    SwingUtilities.invokeLater(() -> applyTheme(theme)));
// 页面关闭时释放订阅，同时在已关闭页面的异步 UI 回调中检查关闭状态。
subscription.close();
```

通知可能来自发布者线程，UI 订阅者需自行调度到 EDT。读取与订阅界面字体和终端字体继续使用 `context.fonts()`，该接口只提供读取与监听。

## 构建与迁移

宿主 SDK 使用 `provided` 作用域。插件 fat JAR 保留自身业务依赖及资源，排除 SDK、OpenJFX、SLF4J 和宿主内部模块。仓库内的脚本片段、Session Demo、Program Demo 和系统监控插件均已使用 Swing。

使用 JDK 25，在桌面仓库执行 `mvn -Pwith-plugins package` 可同时验证 SDK 与内置插件。SDK 的编译目标仍为 Java 21。宿主启动、工作台、设置与对话框已迁移至 Swing，构建及发布脚本使用普通 JDK。
