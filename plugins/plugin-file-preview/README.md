# 文件预览与编辑

独立的 PROGRAM 插件，要求 JLShell 0.2.4 Beta+、公共 Plugin SDK / Program API 2.1.0。
Java 21 编译，宿主 Java 25 可直接加载。

## 使用

安装后重启宿主，在本地或 SFTP 文件列表右键选择 **文件预览与编辑 → 预览 / 编辑…**。
也通过宿主文件预览扩展入口提供内容。

- 顶栏支持复制路径、查找和自动换行。Cmd/Ctrl+F 打开查找，Enter 和 Shift+Enter 双向查找，Esc 收起。底栏显示光标位置、选区、换行格式及编码。
- 文本按扩展名高亮，支持 JSON、XML、YAML、Java、Python、Shell、SQL、Markdown、配置文件等。
  未识别的小文本仍可编辑。文本限制为 1 MiB、20000 行，二进制内容会被拒绝。
- 自动识别 UTF-8、带 BOM 的 UTF-16、GB18030，可重新加载为指定编码。保存保留编码、BOM、
  原换行符及末尾换行。编码无法表示新内容时保留编辑结果并报错。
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

## 构建与安装

从桌面工程根目录执行，只构建此插件并从 Maven Central 获取 SDK。

```bash
mvn -f plugins/pom.xml -pl plugin-file-preview -am clean package
```

安装文件为 `target/plugin-file-preview-1.0.1-fat.jar`，将它放入
`~/.jlshell/program-plugins/com.jlshell.file-preview/` 后重启宿主。
不要安装不带 `-fat` 的普通 JAR。依赖均放在插件包内，公共 SDK 使用 provided。

## 组件

| 用途 | 组件 | 版本 | 许可 |
| --- | --- | --- | --- |
| 文本高亮、折叠、行号 | [RSyntaxTextArea](https://github.com/bobbylight/RSyntaxTextArea) | 4.0.1 | BSD-3-Clause |
| 行差异计算 | [java-diff-utils](https://github.com/java-diff-utils/java-diff-utils) | 4.15 | Apache-2.0 |
| JPEG、BMP/ICO、TIFF、WebP 解码 | [TwelveMonkeys ImageIO](https://github.com/haraldk/TwelveMonkeys) | 3.15.0 | BSD-3-Clause |
| PNG、GIF 等基础图片 | JDK ImageIO | 随宿主 | JDK 许可 |

TwelveMonkeys 使用插件局部 ServiceRegistry 初始化，避免把插件解码器注册到全局 ImageIO
注册表。大量无关行的对比采用有界整段替换展示，以控制差异计算开销。
