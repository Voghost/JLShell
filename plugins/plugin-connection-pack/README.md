# 连接扩展包 1.1.0

在 JLShell 的新建和编辑连接窗口中增加 9 种连接。每次打开都会创建独立的工作台标签页。所有客户端实现都在桌面程序及插件内，无需配置 PATH、安装其他客户端或首次运行下载组件。登录目标仍须提供相应的服务、网络和访问权限。

## 使用

本插件的 ID 为 `com.jlshell.connection-pack`，类型为 `PROGRAM`，最低宿主版本为 0.3.11，需含本次新增的连接页面接口。本地预览已指定独立的插件目录，无需安装。常规使用时在插件管理器中导入对应平台的 fat JAR 或四平台通用 JAR，二选一。也可将这个 JAR 放入 `~/.jlshell/program-plugins/com.jlshell.connection-pack/`，重启后确认已启用。不要同时保留两个版本。

标签下方的横向栏先显示内置类型，后接扩展包提供的类型。用滚轮或两侧箭头翻页。选中类型、填写目标并保存，打开连接后在标签页中登录。关闭连接页或停用插件会关闭会话。停用不会删除收藏的连接，重新启用即可继续使用。SSH 会话原有的 SFTP 功能独立可用。

| 类型 | 默认端口 | 运行方式与边界 |
| --- | --- | --- |
| XDMCP | UDP 177 | 内置 X11 显示器，支持直接 XDMCP 查询和 MIT-MAGIC-COOKIE-1。仅接受目标地址携带本次凭证回连。需允许远端访问本机临时选用的 TCP 6010 至 6099 中一个端口。只实现部分 X11 核心协议，部分现代桌面或应用可能无法显示。 |
| RDP | TCP 3389 | 随包 IronRDP 原生库，支持 TLS、NLA、用户名、域和密码、缩放显示、键鼠及 Ctrl+Alt+Del。自签名证书需逐次核对指纹，主机名不匹配时拒绝连接。未提供网关、音频、剪贴板或磁盘重定向。 |
| VNC | TCP 5900 | 填完整端口。内置 RFB 3.3、3.7、3.8，支持经典密码认证、画面更新、缩放、键鼠和手动 Latin-1 文本剪贴板。经典密码只使用前 8 字节。免认证需单次勾选。未支持 VeNCrypt 和厂商专有认证。 |
| FTP | TCP 21 | 内置被动模式客户端，可浏览目录和上传、下载文件。普通 FTP 明文传输，优先使用 SFTP。 |
| SFTP | TCP 22 | 通过随宿主提供的 SSHJ 建立独立 SSH 通道。连接时核对主机密钥指纹，使用密码或指定的私钥登录，支持目录浏览、上传和下载。 |
| 文件 | — | 输入文件或目录的绝对路径，在标签页浏览目录、预览文本、复制文件或另存为。不会执行选中的程序。 |
| 浏览器 | — | HTTP(S) 静态 HTML、纯文本、链接导航、历史记录和刷新。每页最多加载 8 张同源 PNG、JPEG 或 GIF 图片。不执行 JavaScript，不处理交互表单。保存的地址不能含账号、查询参数或片段。 |
| Mosh | TCP 22，另用 UDP | 通过 SSH 登录并运行远端 mosh-server，再由插件以 UDP 传输终端输入和输出。支持密码或私钥，读取 known_hosts，未知主机需人工核对指纹。远端需有 mosh-server 且 UDP 可达。未提供本地预测回显。 |
| AWS S3 | HTTPS | 使用内置 AWS SDK 浏览桶、前缀、上传和下载对象。填写区域、Access key ID、Secret access key，使用临时凭据时另填 Session token。`s3://` 列出桶，`s3://my-bucket/日志/` 打开指定前缀。 |

FTP、经典 VNC 和 XDMCP 没有传输加密，只在可信网络或受保护的网络通道中使用。连接名称、地址、用户名会随项目保存或导出，请勿填写密码、签名链接和令牌。登录秘密仅用于当前页面，插件不将它们写入连接配置，也不接管宿主 SSH 凭据和 API 访问策略。

## 开发与打包

在桌面工程根目录执行。使用 JDK 25、Maven 3.9、Python 3.10+、Rust 1.94+、Cargo 和本机构建工具链。Java 插件以 21 为编译目标，开发阶段通过 Maven reactor 获取带有新接口的 SDK。构建工具仅供开发者使用。

```sh
mvn -Pwith-plugins -pl plugins/plugin-connection-pack -am clean verify
```

如需指定 Python，传入 `-Dpython.executable=python`。本机构建的 `target/plugin-connection-pack-1.1.0-fat.jar` 只包含构建目标的 RDP 库。构建通用包时，将各平台生成的 `target/classes/rdp/<平台>/` 和 `target/classes/META-INF/rdp-licenses/<平台>/` 按目录结构汇总至同一个资源根目录。在插件目录执行以下命令。

```sh
python3 assemble.py --base target/plugin-connection-pack-1.1.0-fat.jar \
  --natives /path/to/resources --output target/plugin-connection-pack-1.1.0-universal.jar
```

合并器检查 mac-arm64、mac-x64、win-x64、linux-x64 的资源、入口、清单和依赖，写出通用包及 SHA-256 校验文件。自动构建见 [工作流](../../.github/workflows/connection-pack.yml)。RDP 初次连接时从 JAR 提取当前平台的库到临时目录并加载，需要系统允许加载原生库。Java 客户端使用桌面端已有的 SSHJ、JediTerm、JNA 和 Bouncy Castle。FTP 使用独立命名空间下的 Commons Net，避免与宿主裁剪后的 Telnet 模块冲突。Apache SSHD 仅用于测试服务端。

插件通过 `connectionKinds` 声明类型，通过 `validateConnection` 执行纯语法检查。宿主在 Swing EDT 调用 `connectionView`，后台任务处理协议和文件 I/O。每个连接页实现 `AutoCloseable`。插件不依赖宿主私有源码。

## 验证与第三方代码

`mvn verify` 覆盖表单和生命周期、恶意输入拒绝、本机文件、回环协议、模拟 S3、静态网页和 X11 授权。协议互操作另见 [RDP 回环](native/rdp/integration/README.md) 和 [VNC 回环](integration/vnc/README.md)。回环服务和编译工具不随客户端分发。发布前需复核目标系统、精简运行时、具体远端实现和第三方分发许可。

组件说明见 [第三方清单](src/main/resources/META-INF/connection-pack-notices.txt)。RDP 各平台依赖的原文和索引嵌入 JAR。X11 显示模块的来源、修改和构建方式见 [WeirdX 说明](native/x11/README.md)，相应源码及 GPL 许可随 JAR 提供。
