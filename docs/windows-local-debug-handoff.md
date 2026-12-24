# JLShell Windows 本机调试交接

- **Git 仓库**　[github.com/Voghost/JLShell](https://github.com/Voghost/JLShell)
- **HTTPS 克隆地址**　`https://github.com/Voghost/JLShell.git`
- **包含本次优化的分支**　[feature/file-preview-plugin](https://github.com/Voghost/JLShell/tree/feature/file-preview-plugin)
- **Windows 本机任务**　优先定位 Win11 毛玻璃窗口连续缩放卡顿，复查最小化再最大化时的漏底、中文和数字渲染、分屏拖动和终端持续输出。保留 Win10 低配置机器的自动实色兼容。

## Windows 首次接手

在 Windows 本地磁盘的项目父目录中打开 PowerShell。安装 Git for Windows 后执行下面的命令。请显式指定交接分支，仓库默认打开的是 `main`。已有离线克隆时直接看下方的「已从 NAS 克隆」。

```powershell
git clone --branch feature/file-preview-plugin https://github.com/Voghost/JLShell.git JLShell-Windows
if ($LASTEXITCODE -ne 0) { throw 'Clone failed' }
Set-Location .\JLShell-Windows
git status -sb
git merge-base --is-ancestor 4a54e9a HEAD
if ($LASTEXITCODE -ne 0) { throw 'Missing Windows handoff commits' }
```

在 Windows 的 ChatGPT Agent 中打开刚克隆的 `JLShell-Windows` 目录，把这段话发给它：

> 请先读 AGENTS.md 和 docs/windows-local-debug-handoff.md，核对 Git 分支与本地改动。你负责桌面宿主的 Windows 专项优化。在本机用隔离数据跑实色与毛玻璃基线，再定位连续缩放掉帧、最小化后最大化漏底和字体问题。保留 Win10 自动兼容、上下实色栏、边框、圆角和中间毛玻璃。每次只改变一个因素，给出同机前后数据、截图和仍未验证的场景。不要改动正式版数据或发布版本。

### Windows 专项开发范围

先读 [桌面界面规范](desktop-design.md)。桌面使用 **Java 25、Maven 3.9+、Swing 和 FlatLaf**。Windows 专有逻辑优先放在现有平台判断和 `Windows*` 实现内。改动共用的 Swing、终端或启动路径时，检查 macOS 和 Linux 的默认行为是否受影响。AI Agent 和数据库插件由独立仓库维护。

先在交接提交上复测。为避免与其他机器同时改写共同分支，建议在 Windows 本地从 `origin/develop` 创建 `feature/windows-performance`，合入交接代码后再改动。下面的操作仅用于工作区干净、尚未创建该分支的情况。若 Windows 已有开发分支或本地修改，先核对并保留已有工作。

```powershell
git fetch origin
if ($LASTEXITCODE -ne 0) { throw 'Fetch failed' }
if (git status --porcelain) { throw 'Local changes found' }
git switch --no-track -c feature/windows-performance origin/develop
if ($LASTEXITCODE -ne 0) { throw 'Check existing branches' }
git merge --no-edit origin/feature/file-preview-plugin
if ($LASTEXITCODE -ne 0) { throw 'Review the merge before continuing' }
```

本地合并可能需要配置 Git 提交身份。后续通过 PR 合回 `develop`，避免强推。这里的 `feature/windows-performance` 是建议的开发分支名，首次下载请用上方的交接分支。

### 已从 NAS 克隆

在原有 `JLShell-Windows` 根目录执行 `git status -sb` 和 `git remote -v`。若只有指向离线文件的 `handoff`，保留它并添加 GitHub。已有 `origin` 时先核对地址，跳过添加命令。

```powershell
git remote add origin https://github.com/Voghost/JLShell.git
git fetch origin
git log --oneline --left-right HEAD...origin/feature/file-preview-plugin
```

确认工作区干净、当前在 `feature/file-preview-plugin` 且没有本地独有提交时，可执行 `git merge --ff-only origin/feature/file-preview-plugin` 更新交接文档。若已经开始修改代码，保留当前分支和修改，先用 `git show origin/feature/file-preview-plugin:docs/windows-local-debug-handoff.md` 读取最新说明。

### 交接基线与离线备用

| Git 提交 | 内容 |
| --- | --- |
| `c1cc758` | 0.3.5 修复基线，与交接时的 develop 合并点 `c64bada` 文件树一致 |
| `c79c5d1` | Windows 启动、文字、窗口、交互动画和终端尺寸更新优化及测试 |
| `a4afe4b` | Windows 本地探针、打包、报告校验与运行说明 |
| [`4a54e9a`](https://github.com/Voghost/JLShell/commit/4a54e9a58e4fd2cd14160a3a105a03b583825a8f) | 首版交接文档，NAS 离线包的最后一个提交 |

共享目录中的 `08ebf680df` 是预览包标识。无法访问 GitHub 时，可将 `JLShell-Windows-08ebf680df.bundle` 复制到本地磁盘后，在该文件所在目录执行以下命令。离线包包含完整的本轮优化与测试代码。首次 Maven 构建仍需下载依赖或使用已有缓存。

```powershell
git clone --origin handoff --branch feature/file-preview-plugin --single-branch .\JLShell-Windows-08ebf680df.bundle JLShell-Windows
if ($LASTEXITCODE -ne 0) { throw 'Clone failed' }
Set-Location .\JLShell-Windows
git status -sb
git log -3 --oneline
git merge-base --is-ancestor 4a54e9a HEAD
if ($LASTEXITCODE -ne 0) { throw 'Wrong revision' }
```

## 从源码启动

设置 `JAVA_HOME` 指向 Windows x64 JDK 25。下列命令在同一个 PowerShell 窗口、仓库根目录执行。首次构建需要 Maven 能下载依赖。快速调试用 `-DskipTests` 保留探针的测试类编译。使用 `-Dmaven.test.skip=true` 会缺少这些类。

```powershell
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
& $java -version
mvn -version
mvn -B -ntp -pl launcher,app -am -DskipTests clean package
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
$jars = @(Get-ChildItem .\app\target\jlshell-app-*.jar -File)
if ($jars.Count -ne 1) { throw 'Expected one shaded app jar' }
$app = $jars[0].FullName
$debugHome = (New-Item -ItemType Directory -Force .\target\debug-home).FullName
$flags = @(
    '-Xms32m', '-Xmx512m', '-XX:+UseG1GC', '-XX:+UseCompactObjectHeaders',
    '--enable-native-access=ALL-UNNAMED',
    '--add-exports=java.desktop/sun.swing=ALL-UNNAMED',
    '--add-opens=java.desktop/sun.swing=ALL-UNNAMED',
    '--add-opens=java.desktop/javax.swing=ALL-UNNAMED',
    '-Djlshell.ui.preview=true', '-Djlshell.ui.renderer=swing', "-Duser.home=$debugHome"
)
& $java @flags -jar $app
```

这个入口把测试配置写在 `target\debug-home` 下。根目录的 `run.bat` 没有隔离用户目录，调试时避免直接调用。不要复制真实连接、私钥或插件凭据。用 IDEA 调试时选 `app` 模块、主类 `com.jlshell.app.Launcher`，将上面的 JVM 参数逐项填入 VM options，给 `user.home` 使用独立绝对路径。性能基线请在断开调试器后采集。

## 复现与测量

1. 先关闭手动启动的调试窗口。保持交互桌面登录、解锁、主屏无遮挡。以下探针会在前台显示绿色背景和 24 个模拟连接，无需连接服务器。不要在普通 SSH 后台会话里直接运行图形测试。
2. 沿用上面的 PowerShell 变量。每次运行创建独立目录，分别记录实际窗口模式、首屏时间、文字与窗口状态、拖动和缩放结果。

```powershell
$cp = "app\target\test-classes;$app"
$out = (New-Item -ItemType Directory -Path "target\probe-$(Get-Date -Format yyyyMMdd-HHmmss)").FullName
foreach ($mode in @('solid','glass')) {
    $log = Join-Path $out "$mode.log"
    & $java @flags -cp $cp com.jlshell.app.WindowsWorkbenchProbe "$out\$mode" $mode 3 *> $log
    $rc = $LASTEXITCODE
    Select-String -Path $log -Pattern 'PROBE (graphics|font|phase|motion|dragSamples|result)'
    if ($rc -ne 0) { Write-Warning "$mode exit=$rc log=$log" }
}
```

退出码 0 表示通过，1 表示检测到异常，2 表示未完成。遇到 2 请检查日志中的遮挡、主屏可用面积、桌面是否锁定或毛玻璃回退。Win10 受限系统两组都显示 `actual=win10-solid` 属于预期。观察到实色回退时不要记录为毛玻璃性能。

3. 启动性能另用独立进程测量。记录 `stage=total event=end outcome=workbench-first-paint` 的三次中位数。工作台探针绕过部分应用初始化，不能替代完整启动时间。

```powershell
foreach ($i in 1..3) {
    $log = Join-Path $out "startup-$i.log"
    & $java @flags -cp $cp 'com.jlshell.app.DesktopStartupSmokeTest$Probe' *> $log
    if ($LASTEXITCODE -ne 0) { throw "Startup probe failed, see $log" }
    Select-String -Path $log -Pattern 'stage=total event=end|DESKTOP_STARTUP_READY'
}
```

4. 提交前在仓库根目录执行 `mvn -B -ntp -pl launcher,app -am test`。窗口相关测试可另外执行以下命令。测试包方式、截图边界、SSH 和报告校验详见 [Windows 工作台说明](windows-workbench-polish.md)。仓库中的 `Run-Windows-Probe.cmd` 需要已解压测试包的运行时和目录结构。

```powershell
mvn -B -ntp -pl launcher,app -am '-Djlshell.ui.smoke=true' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dtest=WindowsRenderingTest,WindowsWindowCornersTest,WindowsWorkbenchPolishTest,SwingInteractionPerformanceTest,WorkbenchIconTest,TerminalResizeCoalescerTest,DesktopStartupSmokeTest' test
```

## 已测结果及边界

PVE 虚拟机，100% 缩放，旧预览 `6a5fb41e15` → 新预览 `08ebf680df`。每组各一轮，以下均为 P95 毫秒，越低越好。完整数据见与预览包同目录的 `JLShell-Motion-08ebf680df.html`。

| 系统与请求 | 实际路径 | 移动间隔 | 缩放间隔 | 侧栏响应 |
| --- | --- | ---: | ---: | ---: |
| Win11 26100 毛玻璃 | glass / drag | 13.92 → 10.47 | 51.37 → 38.93 | 21.08 → 2.73 |
| Win11 26100 实色 | solid / bounds | 10.32 → 10.82 | 33.36 → 25.75 | 1.74 → 0.43 |
| Win10 19044 实色 | win10-solid / drag | 10.03 → 10.31 | 23.79 → 19.99 | 1.31 → 0.35 |
| Win10 19044 毛玻璃 | win10-solid / drag | 10.17 → 10.17 | 23.40 → 23.44 | 1.11 → 0.38 |

- 启动至首屏的三次中位数为 Win11 3309 → 2913 ms、Win10 2880 → 2902 ms。小幅差异可能来自虚拟机负载。新预览的四组各 11 张稳定截图未发现客户区漏底。最外层边框、四角与状态切换中间帧仍需人工观察。
- `drag` 给自绘标题栏和缩放手柄发送鼠标事件，`bounds` 直接改变系统装饰窗口的边界。只在相同路径和环境下比较。每种运动 96 个位置，侧栏 60 次。核对 `updates`、`travelPx`、`totalMs` 和最终尺寸，防止遗漏事件让结果看起来更快。
- `gapP95Ms` 是程序观察到的窗口边界更新间隔，`edtP95Ms` 包含 Swing 消息排队和处理耗时。两者都不能换算成屏幕帧率。尚未验证真机高 DPI、持续终端输出、插件长对话和多屏切换下的帧率。

## 下一轮定位顺序

| 优先级 | 复现与检查 | 代码入口 |
| --- | --- | --- |
| 1 | Win11 毛玻璃下连续拖右下角，比较实色。用 JFR 查看 EDT 耗时、绘制和分配。重点看尺寸事件、原生裁剪和背景层重排，检查松手与失焦后阴影是否恢复。 | `WindowsFrameResizer.setWindowBounds`、`WindowsWorkbenchLayers.layoutLayers`、`WindowsWindowCorners`、`SwingWorkbench` |
| 2 | 最小化 → 最大化 → 最小化 → 最大化 → 还原，检查左右工具条、缝隙、四角和任务栏。Win10 低配环境打开「视图」确认没有双标题栏或灰边。 | `WindowsFrameMode`、`WindowHeaderSupport`、`TerminalBackdrop` |
| 3 | 实色与毛玻璃各测 100%、125%、150%，对比标题菜单、连接树中文与 IP、终端文字。记录 ClearType 状态、显示适配器和本地或远程桌面类型，保存原尺寸截图。 | `SwingTheme`、`WorkbenchBar`、`WindowsTreeLabelUI`、`RefreshableTerminalPanel` |
| 4 | 用本地终端持续输出，拖动分隔条、标签和侧栏，检查输入延迟、最终行列数、关闭标签后定时器是否停下。用不含隐私的长对话另测插件负载。 | `ResizeSplitPane`、`TabDragController`、`SwingLoadingBar`、`TerminalResizeCoalescer` |

Windows 自绘窗口缩放时有意暂时隐藏外阴影，松手后恢复。保留标题栏、状态栏的实色绘制和中间区域的原生毛玻璃，避免把透明但未模糊的画面当作成功。保持用户保存的偏好，不要全局修改系统字体、ClearType 或 GPU 设置。日志、JFR 与截图在本地检查并脱敏，勿提交进仓库。
