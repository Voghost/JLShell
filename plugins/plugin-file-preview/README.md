# 文件预览与编辑

独立的 PROGRAM 插件，要求 JLShell 0.2.4 Beta+、公共 Plugin SDK / Program API 2.1.0。
Java 21 编译，宿主 Java 25 可直接加载。

## 使用

安装后重启宿主，在本地或 SFTP 文件列表右键选择 **文件预览与编辑 → 预览 / 编辑…**。
也通过宿主文件预览扩展入口提供内容。

- 顶栏支持复制路径、查找和自动换行。用 Cmd/Ctrl+F 打开查找，Enter 或 F3 找下一处，Shift+Enter 或 Shift+F3 找上一处，Esc 收起。查找按字面匹配，忽略大小写，当前命中和其余匹配分别着色。
- 通过扩展名及特殊文件名选择高亮规则，支持 Java、Kotlin、Go、Rust、Python、JavaScript、TypeScript、C/C++、Shell、SQL、Markdown、JSON、YAML、XML、Dockerfile、补丁、配置文件、`.viminfo` 等。部分近似语法共用词法规则。
- 不超过 1 MiB 且不超过 20,000 行的完整文本支持编辑，底栏显示光标位置、选区、换行格式及编码。更大的可识别文本进入分页预览，二进制内容不能作为文本编辑。
- 点击底栏行列号或按 Cmd/Ctrl+G，输入行号或 `行:列` 后按 Enter 跳转，Esc 取消。行列均从 1 开始。
- 在查找栏点击「替换」，也可按 Ctrl+H（macOS 用 Option+Cmd+F）。支持单次和全部替换，替换内容按字面处理，留空即删除。全部替换可一次撤销，保存前仍需确认差异。
- 正文获得焦点时，Cmd/Ctrl 配合加号、减号或 0 可临时放大、缩小或还原字号。代码、注释和对比区使用 Swing 组合字体，缺少中文字符时从系统字体补齐。
- 文件打开时优先检查 BOM、无 BOM 的 UTF-16/32 字节分布、Python 编码注释及 XML、HTML、CSS 中的编码声明。严格校验 UTF-8 后再尝试识别其他编码。短文本可能有多种有效解读，自动判断偶尔会出错。
- 中文显示异常时，在底栏选择 GB18030、GBK、GB2312、Big5 等编码，或选「自动识别」重新检测。还支持 Shift_JIS、EUC-JP、EUC-KR、Windows 代码页、ISO-8859-1/2 和 KOI8-R。菜单只列出当前运行时可用的编码。旧版 Windows 主程序缺少 Big5 或 EUC-KR 时可选 x-windows-950 或 x-windows-949。
- 完整小文件切换编码时直接重新解读打开时的原始字节，确认后才放弃未保存的修改。点击刷新才重新读取磁盘或 SFTP，手动选择的编码会保留到跟随视图。保存保留原编码、BOM、原换行符及末尾换行。编码无法无损还原原文件或新内容时保留编辑结果并报错。
- **对比修改**显示左右高亮对比。**保存…**或 Cmd/Ctrl+S 必须经过对比确认。
  保存前校验原 SHA-256，发现外部修改时拒绝覆盖，编辑内容仍保留。
- 本地保存采用同目录临时文件和原子替换，备份为同目录隐藏的 `.原文件名.jlshell-*.bak`。
  保留权限，符号链接编辑目标文件，链接本身保留。非协作外部程序恰好在最后校验与原子替换
  之间写入的竞争，普通文件系统无法提供跨进程 CAS 保证。
- SFTP 保存调用宿主 `ProgramFileService.write`，启用版本校验及备份，备份路径在保存后显示。
- PNG、JPEG、GIF、BMP、TIFF、WebP、ICO、WBMP 支持适应窗口、100%、放大和缩小。
  GIF/TIFF/ICO 显示第一帧/第一页/第一幅图像。图片只读。
  图片文件限制 32 MiB、4000 万像素，超大图片预览会下采样到最长边不超过 4096 像素。
- 关闭有修改的文本前确认是否放弃，保存过程中等待操作完成。插件停用时释放窗口、订阅和图片。

文件读写、差异计算和图片解码在后台执行，编辑器跟随宿主终端字体与浅/深色主题。

## 长日志与实时跟随

- 本地和 SFTP 文本预览上限为 **100 MiB（104,857,600 字节）**。文件超过上限会提示并停止跟随。日志默认打开尾部，其他大文本从首部开始。分页模式只读，不允许把单页写回原文件。
- `.log`、`.log.1`、`.out`、`.err`、`.trace`、`syslog`、`messages` 等按日志显示。时间戳和 TRACE、DEBUG、INFO、WARN、ERROR、FATAL 等级单独着色。普通文本也可以点击「跟随」进入日志视图。
- 「实时跟随」每秒检查一次。正常追加时仅读取新增字节和少量旧数据做校验。遇到截断或替换会重新读取尾页，连续读取失败三次会暂停。选择文本、向上滚动、翻页或打开查找都会暂停，点击「跟随尾部」恢复。
- 底栏提供首部、尾部、前后翻页、按字节位置跳转和编码切换。每页约 64 KiB，密集短行会进一步分段。行号从当前页的 1 开始，底栏给出当前字节范围和全文件大小。
- 输入时高亮并统计当前页的命中。按 Enter 或 Shift+Enter 可异步跨页搜索全文，到达边界会循环。关键词最多 4096 个字符。修改关键词或关闭查找会取消正在进行的检索。远程全文搜索可能读取整份文件。
- 小日志可点「编辑…」打开完整内容。先保存或重新加载未保存的修改，再切换到跟随模式。

## 构建与安装

从桌面工程根目录执行，只构建此插件并从 Maven Central 获取 SDK。

```bash
mvn -f plugins/pom.xml -pl plugin-file-preview -am clean verify
python3 .github/scripts/verify_file_preview.py plugins/plugin-file-preview/target/*-fat.jar
```

GitHub Actions 在涉及本插件的 PR 中验证 Java 21 兼容性，归档独立插件和 SHA-256 文件。官网上架使用单独的审核流程。

安装文件为 `plugins/plugin-file-preview/target/plugin-file-preview-1.1.2-fat.jar`，将它放入
`~/.jlshell/program-plugins/com.jlshell.file-preview/` 后重启宿主。
不要安装不带 `-fat` 的普通 JAR。依赖均放在插件包内，公共 SDK 使用 provided。

打包时使用 ZIP 9 压缩，保留全部语法分词器、图片读取器和行差异计算，去掉图片写入器以及未使用的
补丁格式和文本渲染组件。`verify` 会单独启动 JVM，只加载最终插件包和测试类，检查分词器、
ImageIO 服务发现、WebP 解码和文本对比。

## 组件

| 用途 | 组件 | 版本 | 许可 |
| --- | --- | --- | --- |
| 文本编码推断 | [juniversalchardet](https://github.com/albfernandez/juniversalchardet) | 2.5.0 | MPL-1.1 |
| 文本高亮、折叠、行号 | [RSyntaxTextArea](https://github.com/bobbylight/RSyntaxTextArea) | 4.0.1 | BSD-3-Clause |
| 行差异计算 | [java-diff-utils](https://github.com/java-diff-utils/java-diff-utils) | 4.15 | Apache-2.0 |
| JPEG、BMP/ICO、TIFF、WebP 解码 | [TwelveMonkeys ImageIO](https://github.com/haraldk/TwelveMonkeys) | 3.15.0 | BSD-3-Clause |
| PNG、GIF 等基础图片 | JDK ImageIO | 随宿主 | JDK 许可 |

TwelveMonkeys 使用插件局部 ServiceRegistry 初始化，避免把插件解码器注册到全局 ImageIO
注册表。大量无关行的对比采用有界整段替换展示，以控制差异计算开销。
