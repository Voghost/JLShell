# 旧插件兼容性自查（无需提供内部源码）

本页保留 JLShell 0.1.68 Beta 手动安装会话插件时的排查步骤。当前版本请参阅 [Swing 插件页面](plugin-swing-views.md) 和[包格式规范](plugin-package-spec.md)。

## 公开 SDK 状态（2026-10-15 核验）

Maven Central 的 plugin-api、program-api 当时的公开版本均为 1.6.0，2026-10-15 发布并已下载校验。SDK 版本与桌面安装包版本独立，不要将依赖版本写成 0.1.68。

- https://repo.maven.apache.org/maven2/net/oomn/jlshell/plugin-api/maven-metadata.xml
- https://repo.maven.apache.org/maven2/net/oomn/jlshell/program-api/maven-metadata.xml
- https://github.com/Voghost/JLShell/actions/runs/38665842173

本次 Beta 增加的 PluginContext.supportsSwingViews()、openSwingTab() 已包含在 1.6.0 SDK 中；调用这些新增接口的插件应声明最低宿主版本 0.1.68。

```xml
<dependency>
    <groupId>net.oomn.jlshell</groupId>
    <artifactId>plugin-api</artifactId>
    <version>1.6.0</version>
    <scope>provided</scope>
</dependency>
```

如显式依赖 program-api，也使用 1.6.0、provided。插件版本与 SDK 版本是两回事。

## 必须满足的包结构

下面使用示例 ID 和入口类，全部替换为插件自身值，保留原有 ID。

```text
META-INF/MANIFEST.MF
META-INF/jlshell-plugin.json
META-INF/services/com.jlshell.plugin.api.JlShellPlugin
com/company/tools/ToolboxPlugin.class
```

`src/main/resources/META-INF/jlshell-plugin.json`：UTF-8，字段名称、类型和大小写如下。

```json
{
  "schemaVersion": 1,
  "id": "com.company.tools",
  "version": "0.1.0-SNAPSHOT",
  "scope": "SESSION",
  "entrypoint": "com.company.tools.ToolboxPlugin",
  "displayName": "公司工具箱",
  "description": "内部使用工具",
  "author": "公司开发团队"
}
```

`minHostVersion`、`maxHostVersion` 可选；填写时使用规范 SemVer，范围必须有效。宿主版本为 0.1.68。

MANIFEST.MF 除标准 Manifest-Version 外，必须包含：

```text
JLShell-Plugin-Id: com.company.tools
JLShell-Plugin-Version: 0.1.0-SNAPSHOT
JLShell-Plugin-Scope: SESSION
```

SPI 文件使用 UTF-8，必须且只能声明一个不同的实现类：

```text
com.company.tools.ToolboxPlugin
```

要求：

1. id 是小写反向域名；JSON 的 id/version/scope 与 MANIFEST 完全一致，实现类 id()/version() 也保持一致。
2. JSON entrypoint 与 SPI 文件中的类名一致；对应 .class 必须实际位于 JAR 根目录的包路径下，不能只藏在 BOOT-INF/classes 或嵌套 JAR 中。
3. 会话插件实现 JlShellPlugin；包内不能同时带 JlShellProgramPlugin 的 SPI 声明。程序插件则使用 PROGRAM、相应程序 SPI，并放入 program-plugins。
4. 版本是 SemVer。0.1.0-SNAPSHOT 合法；JAR 文件名带 SNAPSHOT 本身不是拒绝原因。
5. 使用 Java 21 构建，不能依赖 Java 22+ 字节码。
6. plugin-api、program-api、宿主提供的 JavaFX、Gson、SLF4J/Logback 不要重复打入 fat JAR；插件自己额外需要的库应打入。使用 Maven Shade 时保留 ServicesResourceTransformer，并用 ManifestResourceTransformer 保留上述主清单字段。
7. 如使用 FXMLLoader / FXML，请单独反馈“使用 FXML”。0.1.68 Beta 已移除宿主 FXML 模块，不能假定该模块仍由宿主提供，需要再核对其依赖和运行时支持。

## Windows 本地查看包内容

有 JDK 21 时在 PowerShell 执行，修改 JAR 路径：

```powershell
$pluginJar = 'D:\plugins\example-toolbox-0.1.0-SNAPSHOT-fat.jar'
jar tf $pluginJar | Select-String 'META-INF/jlshell-plugin.json|META-INF/MANIFEST.MF|META-INF/services/com.jlshell.plugin.api.JlShellPlugin'
```

下面只在内存中读取清单，不执行插件代码，也不解压覆盖文件；无需向外提供清单正文。

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::OpenRead($pluginJar)
try {
    foreach ($entryName in @(
        'META-INF/jlshell-plugin.json',
        'META-INF/MANIFEST.MF',
        'META-INF/services/com.jlshell.plugin.api.JlShellPlugin'
    )) {
        $entry = $archive.GetEntry($entryName)
        if ($null -eq $entry) { Write-Output "MISSING: $entryName"; continue }
        Write-Output "===== $entryName ====="
        $reader = [System.IO.StreamReader]::new($entry.Open())
        try { Write-Output $reader.ReadToEnd() } finally { $reader.Dispose() }
    }
} finally { $archive.Dispose() }
```

## 仅需反馈这些非业务信息

无需源码、JAR、内部地址、令牌或密钥，只反馈以下结果即可继续定位：

- 三份清单是否存在；JSON/MANIFEST 的 ID、版本、作用域是否一致。
- SPI 与 entrypoint 是否一致，入口 .class 是否存在。
- 当前 plugin-api/program-api 依赖版本，是否设为 provided，是否误打入 fat JAR。
- 插件是否使用 FXML、是否引用宿主非公开实现类。
- 如上述都满足，再反馈新的完整异常类型、Caused by 链；可以脱敏公司包名和路径。
