# JLShell Windows 本机调试交接

- **Git 仓库**　[github.com/Voghost/JLShell](https://github.com/Voghost/JLShell)　·　`https://github.com/Voghost/JLShell.git`
- **交接分支**　[feature/file-preview-plugin](https://github.com/Voghost/JLShell/tree/feature/file-preview-plugin)　·　**本轮代码基线**　`f2a293418e698c398f28e4fdaac3e279a4008da5`
- **离线源码**　NAS 共享目录 `Win\jlshell\Windows-Handoff-f2a2934` 中的 `JLShell-Windows-f2a2934.bundle`，含本轮代码和交接文档。`6e50ed8585` 是较早的 Windows 配色预览包编号，不能用于 Git 检出。
- **先做什么**　Win11 先对比白色和深色背景，再做最小化后最大化、连续缩放和字体测试。Win10 虚拟机先确认自动兼容。当前配色已在 Mac 实测，Windows 的新配色和高 DPI 表现仍待本机确认。

## 在 Windows 上取得代码

在本地磁盘的项目父目录打开 PowerShell，安装 Git for Windows。以下三种方式选一种。**先看提交，再运行程序**。旧版 `4a54e9a` 和 `e17bd8c` 均缺本轮配色。新基线已经包含 `charcoal.patch` 的改动，勿重复应用。

### 方式一　从本轮离线包开始

把 `JLShell-Windows-f2a2934.bundle` 和 `SHA256SUMS.txt` 复制到本地同一目录，在该目录执行。首次构建仍需要 Maven 依赖。

```powershell
$bundle = 'JLShell-Windows-f2a2934.bundle'
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $bundle -ErrorAction Stop).Hash
if ((Get-Content .\SHA256SUMS.txt -ErrorAction Stop) -notcontains "$hash  $bundle") { throw 'Bundle checksum mismatch' }
git clone --origin handoff --branch feature/file-preview-plugin --single-branch ".\$bundle" JLShell-Windows
if ($LASTEXITCODE -ne 0) { throw 'Clone failed' }
Set-Location .\JLShell-Windows -ErrorAction Stop
git remote add origin https://github.com/Voghost/JLShell.git
if ($LASTEXITCODE -ne 0) { throw 'Check Git remotes' }
```

### 方式二　从 GitHub 开始

```powershell
git clone --branch feature/file-preview-plugin https://github.com/Voghost/JLShell.git JLShell-Windows
if ($LASTEXITCODE -ne 0) { throw 'Clone failed' }
Set-Location .\JLShell-Windows -ErrorAction Stop
```

如果下方的基线检查失败，说明从远端拉到的版本还不含本轮代码。用方式三在旁边检出离线版本。

### 方式三　保留 Windows 已有改动，在旁边检出新基线

把方式一中校验过的离线包放到现有仓库的父目录，在现有仓库根目录执行。即使已手工应用旧补丁，也可用此方式另开干净的测试目录。原工作区的分支、暂存区和未提交改动保持原样。

```powershell
git status -sb
git remote -v
git fetch --no-tags ..\JLShell-Windows-f2a2934.bundle refs/heads/feature/file-preview-plugin
if ($LASTEXITCODE -ne 0) { throw 'Bundle fetch failed' }
git worktree add --detach ..\JLShell-Windows-f2a2934 FETCH_HEAD
if ($LASTEXITCODE -ne 0) { throw 'Check worktree path' }
Set-Location ..\JLShell-Windows-f2a2934 -ErrorAction Stop
```

### 核对基线

```powershell
git status -sb
git log -3 --oneline
git merge-base --is-ancestor f2a293418e698c398f28e4fdaac3e279a4008da5 HEAD
if ($LASTEXITCODE -ne 0) { throw 'Missing theme baseline. Use the Windows-Handoff-f2a2934 bundle.' }
```

在 Windows 的 ChatGPT Agent 中打开通过检查的目录，发送以下任务。

> 先读 AGENTS.md 和 docs/windows-local-debug-handoff.md，检查当前分支和未提交改动。你负责 JLShell 桌面宿主的 Windows 专项优化。先用隔离目录验证深色主题在白底和深底下的表现，再分别测实色和毛玻璃。优先排查 Win11 最小化后最大化漏底、连续缩放掉帧和中文字体。保留 Win10 自动实色兼容、单标题栏、边框和圆角。不要把 Mac 的透光曲线套用到 Windows。每次只改变一个因素，交付同机前后截图、测量数据和未验证项。不要改正式版数据或发布版本。

### 开发分支

先在交接版本上复测。桌面使用 **Java 25、Maven 3.9+、Swing 和 FlatLaf**。修改界面前阅读[桌面界面规范](desktop-design.md)。Windows 专有改动优先放在 `Windows*` 实现和现有平台分支内。AI Agent 和数据库插件由独立仓库维护。

能访问 GitHub 后，先用 `git remote -v` 核对 `origin`。只有离线远端 `handoff` 时，执行 `git remote add origin https://github.com/Voghost/JLShell.git`。以下步骤仅适用于干净的基线目录且尚未创建 Windows 开发分支的情况。已有 Windows 开发分支时保留原工作，先比较差异。方式三的独立工作树在分支创建前处于分离头指针状态，仅用于复测。

```powershell
if (git status --porcelain) { throw 'Local changes found' }
$handoff = git rev-parse HEAD
git fetch origin refs/heads/develop:refs/remotes/origin/develop
if ($LASTEXITCODE -ne 0) { throw 'Fetch failed' }
git switch --no-track -c feature/windows-performance origin/develop
if ($LASTEXITCODE -ne 0) { throw 'Check existing branches' }
git merge --no-edit $handoff
if ($LASTEXITCODE -ne 0) { throw 'Review the merge before continuing' }
```

这里合入的是刚才验证的本地交接提交。合并可能需要配置 Git 提交身份。合并后重跑基线，再做专项优化。通过 PR 合回 `develop`，避免覆盖共同工作分支。

## 深色配色与 Windows 验收

| 检查项 | 操作与预期 |
| --- | --- |
| 实色基准 | 选择深色主题和默认终端方案 `JLShell Bright`。实色下，外框是 `#25282C`，侧栏和标签区是 `#191A1D`，终端是 `#1E1F22`。连接树失焦选中行为 `#33353A`，焦点、选中与悬停需要能区分。 |
| 白底与深底 | Win11 下让同一窗口覆盖白色文档和深色页面。分别在实色、开启毛玻璃并重启后截图，保持尺寸、缩放和焦点一致。检查终端、侧栏和菜单字色，确认上下栏为实色，中部有模糊且底层文字不可辨。玻璃合成后的颜色随背景变化，避免用实色值硬判。 |
| Windows 默认值 | 新配置默认实色。启用时默认主界面 16%、终端 15%、菜单 12%，已有设置应保留。确认切换浅色、深色、自定义终端方案、恢复默认值和重启后的表现。 |
| 平台边界 | `GlassTransparency.darkSurfacePercent` 仅在 macOS 调整深色响应。Windows 仍走 `effectivePercent`。先检查 `WindowsWindowBackdrop` 的原生色调、`WorkbenchGlass.surface` 和 `TerminalColorScheme.glassTint`，不要把 Mac 的实测值当成 Windows 目标。 |
| Win10 虚拟机 | 自动回退实色时，打开菜单、偏好设置并反复最大化和还原。检查只有一个标题栏，边框完整，无灰边、残影、回退抖动。 |

本次 Mac 验证使用模拟连接和原生毛玻璃，77 项专项测试通过。常规构建复跑通过，418 项通过、121 项跳过。Windows 仍需复测。`Charcoal-6e50ed8585` 中的 ZIP 可用于快速查看较早的 Windows 配色，正式对比请使用本轮源码构建。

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
$lab = Join-Path $env:LOCALAPPDATA 'JLShell-Windows-Lab'
$debugHome = (New-Item -ItemType Directory -Force -Path "$lab\debug-home" -ErrorAction Stop).FullName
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

调试配置保存在 `%LOCALAPPDATA%\JLShell-Windows-Lab\debug-home`，下次用 `& $java @flags -jar $app` 启动可继续使用。测试报告也在项目外，执行 `mvn clean` 后仍可比对。根目录的 `run.bat` 没有隔离用户目录，调试时避免直接调用。不要复制真实连接、私钥或插件凭据。用 IDEA 调试时选 `app` 模块、主类 `com.jlshell.app.Launcher`，将上面的 JVM 参数逐项填入 VM options，给 `user.home` 使用独立绝对路径。性能基线请在断开调试器后采集。

## 复现与测量

1. 先关闭手动启动的调试窗口。保持交互桌面登录、解锁、主屏无遮挡。以下探针会在前台显示绿色背景和 24 个模拟连接，无需连接服务器。探针没有真实终端，字色、持续输出、白底与深底切换需要另用上面的隔离程序和本地终端检查。不要在普通 SSH 后台会话里直接运行图形测试。
2. 沿用上面的 PowerShell 变量。每次运行创建独立目录，分别记录实际窗口模式、首屏时间、文字与窗口状态、拖动和缩放结果。

```powershell
$cp = "app\target\test-classes;$app"
$rev = git rev-parse --short HEAD
$out = (New-Item -ItemType Directory -Path "$lab\$rev-$(Get-Date -Format yyyyMMdd-HHmmss)" -ErrorAction Stop).FullName
git status -sb | Set-Content -LiteralPath "$out\revision.txt"
git rev-parse HEAD | Add-Content -LiteralPath "$out\revision.txt"
Write-Output $out
foreach ($mode in @('solid','glass')) {
    $log = Join-Path $out "$mode.log"
    & $java @flags -cp $cp com.jlshell.app.WindowsWorkbenchProbe "$out\$mode" $mode 3 *> $log
    $rc = $LASTEXITCODE
    Select-String -Path $log -Pattern 'PROBE (requested|graphics|font|phase|motion|dragSamples|result)'
    if ($rc -ne 0) { Write-Warning "$mode exit=$rc log=$log" }
}
```

退出码 0 表示通过，1 表示检测到异常，2 表示未完成。遇到 2 请检查日志中的遮挡、主屏可用面积、桌面是否锁定或毛玻璃回退。Win10 受限系统两组都显示 `actual=win10-solid` 属于预期。观察到实色回退时不要记录为毛玻璃性能。

3. 启动性能另用独立进程测量。记录 `stage=total event=end outcome=workbench-first-paint` 的三次中位数。工作台探针绕过部分应用初始化，不能替代完整启动时间。

```powershell
$startupHome = (New-Item -ItemType Directory -Path "$out\startup-home" -ErrorAction Stop).FullName
$startupFlags = @($flags | Where-Object { $_ -notlike '-Duser.home=*' }) + "-Duser.home=$startupHome"
$durations = foreach ($i in 1..3) {
    $log = Join-Path $out "startup-$i.log"
    & $java @startupFlags -cp $cp 'com.jlshell.app.DesktopStartupSmokeTest$Probe' *> $log
    if ($LASTEXITCODE -ne 0) { throw "Startup probe failed, see $log" }
    $text = Get-Content -Raw -LiteralPath $log
    if ($text -notmatch 'DESKTOP_STARTUP_READY') { throw "Startup incomplete, see $log" }
    $first = [regex]::Match($text, 'stage=total event=end outcome=workbench-first-paint durationMs=(\d+)')
    if (!$first.Success) { throw "Missing first paint, see $log" }
    [int]($first.Groups[1].Value)
}
$median = ($durations | Sort-Object)[1]
"startupMs=$($durations -join ',') medianMs=$median" | Tee-Object -FilePath "$out\startup-summary.txt"
```

4. 提交前在仓库根目录执行 `mvn -B -ntp -pl launcher,app -am test`。窗口相关测试可另外执行以下命令。测试包方式、截图边界、SSH 和报告校验详见 [Windows 工作台说明](windows-workbench-polish.md)。仓库中的 `Run-Windows-Probe.cmd` 需要已解压测试包的运行时和目录结构。

```powershell
mvn -B -ntp -pl launcher,app -am '-Djlshell.ui.smoke=true' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dtest=WindowsRenderingTest,WindowsWindowCornersTest,WindowsWorkbenchBorderTest,WindowsWindowBackdropTest,WindowsWorkbenchPolishTest,SwingInteractionPerformanceTest,WorkbenchIconTest,ThemeStylesheetTest,WorkbenchGlassTest,TerminalGlassTest,TerminalHighlightRenderingTest,TerminalResizeCoalescerTest,DesktopStartupSmokeTest,LauncherUiSmokeTest' test
```

## 历史基线与验证边界

排查回归时，`c1cc758` 是 0.3.5 基线，`c79c5d1` 包含启动、文字和缩放优化，`a4afe4b` 加入窗口探针。`e17bd8c` 是本轮配色前的版本，可用 `git diff e17bd8c f2a2934 -- app/src terminal/src ui/src` 只查看本轮改动。

下表记录的是配色变更前的 Windows 数据，不能代替 `f2a2934` 的重测。

PVE 虚拟机，100% 缩放，旧预览 `6a5fb41e15` → 新预览 `08ebf680df`。每组各一轮，以下均为 P95 毫秒，越低越好。完整数据见 NAS 中的 `JLShell-Motion-08ebf680df.html`。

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

## 交回结果

每个系统和实际窗口模式单独记录一行。使用同一台机器、同一显示缩放和相同测试路径对照。附上白底与深底原尺寸截图、异常发生的操作顺序和日志目录，标出因兼容回退或硬件限制而未测的项目。

| 提交与系统版本 | DPI、适配器、桌面类型 | 请求 / 实际模式 | 首屏中位数 ms | 移动 / 缩放 / 侧栏 P95 ms | 漏底、字体及配色结论 |
| --- | --- | --- | ---: | --- | --- |
| `103f295` 工作区，Win10 19044 | 100%，Win32GraphicsConfig，RDP | glass / win10-solid | — | 11.37 / 21.19 / 0.40 | 11 张稳定截图未见漏底，中文和地址样本无缺字 |
| `103f295` 工作区，Win10 19044 | 100%，Win32GraphicsConfig，RDP | solid / win10-solid | — | 10.97 / 21.58 / 0.44 | 11 张稳定截图未见漏底，相同尺寸与上组一致 |

### Windows 10 远程桌面复测

上表数据来自圆角恢复前、已修复窗口接缝的工作区构建，应用 JAR 的 SHA-256 前 12 位为 `CA0D34846D76`。使用 JDK 27.0.1.1、Java 25 语言级别和隔离配置。测试包位于共享目录 `Win\jlshell\JLShell-Win10-UI-20261225`，每次运行的日志和工作台截图保存在其 `Results` 子目录。

远程会话识别为 `REMOTE_SESSION`，Java 报告未启用图形加速。三轮最小化、最大化和还原后，再测试直接还原、移动 96 个位置、缩放 96 个位置和侧栏拖动 60 个位置。毛玻璃配置下工作台首次绘制耗时 2670 ms，单次测量未计入启动中位数。相同窗口尺寸下的稳定截图内容一致。采集范围向内缩 3 个逻辑像素，统计排除四角，无法判断最外缘和切换过程中的瞬时闪烁。

本次验证的是远程会话下的单窗口实色兼容模式。在具备图形加速的 Windows 10 本地桌面复测时，需确认日志出现 `actual=glass` 才能判定毛玻璃合成效果。

### 恢复 Win10 兼容模式圆角后

圆角版应用 JAR 的 SHA-256 前 12 位为 `FDD31973FDCB`。共享目录 `Win\jlshell\JLShell-Win10-Rounded-20261225` 下的 `JLShellRounded.exe` 使用临时配置，运行检查后保留预览窗口，检查结果记录在 `Results\round-*\results.log`。请勿用上表旧截图判定新版圆角。

Windows 10 19044 远程桌面 100% 缩放实测通过 10 项。使用 `GetWindowRgn`、`GetRgnBox` 和 `PtInRegion` 检查窗口区域的尺寸、四角和四边中点。工作台、还原、调整大小、偏好设置、新建连接、新建文件夹、通知中心、通知详情和最终恢复的工作台均有圆角，最大化铺满工作区。手动展开「视图」、打开通知详情和偏好设置，未见重复标题栏。另在 Windows 11 模拟 Win10 软件渲染和原生库不可用两种环境，100% 和 125% 缩放的双屏检查均通过。
