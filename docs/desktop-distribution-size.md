# Swing 桌面分发体积复测

2026-12-20 在 macOS ARM64、JDK 25 下复测，单位为 MiB（1,048,576 字节）。
macOS 完整包沿用原来的启动器、内置 Java 和 `jlink --compress zip-9`。安装和首次启动均无需另下运行时或字体。
下列对照使用本地临时签名，未发布。旧规则取自 `7fcbc83`，采用同一份 Glass15 业务代码和相同 JDK。

| 产物 | 原正式构建规则 | 本轮优化 | 减少 |
| --- | ---: | ---: | ---: |
| macOS ARM64 完整 ZIP，不含独立插件 | 54.79 | 52.34 | 4.48% |
| 解压后的应用文件合计 | 73.04 | 70.42 | 3.59% |
| 全平台更新 JAR | 25.92 | 23.30 | 10.11% |
| macOS ARM64 内置 JAR | 22.90 | 20.28 | 11.44% |
| macOS x64 内置 JAR | 22.99 | 20.37 | 11.40% |
| Windows x64 内置 JAR | 24.00 | 21.38 | 10.91% |
| Linux x64 内置 JAR | 22.86 | 20.24 | 11.46% |
| 文件预览 1.1.0 独立插件 | 2.30 | 2.19 | 4.92% |

原本地 `build-dist.sh` 直接复制全量 Maven JAR，macOS ZIP 为 76.75 MiB。本地与预览工作流现在复用正式版的原生库筛选规则。
将本地旧包作为基线会把之前正式版已实现的收益也算入。表中完整包对照先对旧 JAR 执行旧版
`slim_distribution.py --target mac-arm64`，再用相同的本地构建流程打包。两个包的运行时文件逐个比对一致。
Windows、Linux 和 Intel Mac 的数字为按各自目标筛选的 JAR，完整安装包和原生运行仍需对应平台的 CI 验证。

## 体积优化与兼容性

- 构建用图标保留在源码中，运行时保留原始品牌图。通用更新包保留四个平台，内置 JAR 只带目标平台的 SQLite、JNA、PTY 和 FlatLaf 原生库。
- 仅当最终清单没有启用多版本 JAR 且根路径已有同名类，才移除版本目录中的重复类。保留服务注册、反射入口、许可证、全部基础类和仅在版本目录存在的类。
- 终端两个字重共用大量图标字形。分发时把两个 TTF 按 24 KiB 块交错放入同一 ZIP 条目，利用 DEFLATE 的 32 KiB 滑动窗口。首次使用时按长度还原并校验 CRC32。两份字体均与原文件逐字节相同。开发态仍支持直接加载 TTF。
- 文件预览保留所有分词器、图片读取器和行差异算法，移除未使用的图片写入器和补丁渲染组件。压缩后仍为标准 fat JAR。

## 本地复测

在桌面工程根目录使用 JDK 25、Maven 和 Python 3，打包时选择与目标架构匹配的 JDK。

```bash
python3 -B -m unittest discover -s .github/scripts -p 'test_*.py'
mvn test
mvn -f plugins/pom.xml -pl plugin-file-preview -am clean verify
APP_VERSION=0.1.0 JLSHELL_MAC_SIGN_IDENTITY=- ./build-dist.sh --mac
```

`dist/jlshell-app-0.1.0.jar` 为通用 JAR。解压 macOS ZIP 后，在解压目录用随包运行时检查 Swing、两种终端字重、SQLite、SSH 加密提供方、JNA 和 PTY。

```bash
JLShell.app/Contents/runtime/Contents/Home/bin/java -Djava.awt.headless=true \
  --enable-native-access=ALL-UNNAMED -cp JLShell.app/Contents/app/app/jlshell-app-bundled.jar \
  com.jlshell.app.DistributionSmoke
```
