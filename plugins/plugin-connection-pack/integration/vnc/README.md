# VNC 本机互操作测试

仅供开发者手动运行。常规 `mvn verify` 跳过此目录，插件包也不会包含测试服务器。已在 macOS arm64、JDK 25 上验证。需要 JDK 21 及以上版本、CMake、C 编译器、Make、`shasum` 和本机回环端口权限。

在 `plugins/plugin-connection-pack/integration/vnc/` 下执行以下命令。已有同版源码压缩包时可直接将文件路径传给脚本。

```sh
archive=$(mktemp)
curl -fL 'https://codeload.github.com/LibVNC/libvncserver/tar.gz/refs/tags/LibVNCServer-0.9.15' -o "$archive"
sh verify.sh "$archive"
```

脚本校验源码 SHA-256，在临时目录用 CMake 构建静态 LibVNCServer，链接内存显示服务，再用 `javac --release 21` 编译当前插件的 `RfbClient` 和探针。构建产物与服务端日志保留在脚本首行输出的临时目录中。服务器仅监听 `127.0.0.1`，从 5900 至 5999 选择可用端口，单次最多运行 15 秒。

预期出现 6 行 `PASS`。RFB 3.3、3.7、3.8 各验证一次随机测试密码登录与一次显式免密登录。测试逐像素对比合成画面，并检查增量更新、按键、鼠标和双向剪贴板消息。测试不访问真实桌面或系统剪贴板，未覆盖 Swing 事件映射、TLS 和厂商专有认证。

传入最终插件和宿主 JAR 后，脚本会直接使用包中的客户端，同时多跑一次 Swing 登录、画面缩放、键鼠映射、增量更新和断开测试。可将 TEST_JAVA 指向安装包自带的 java。编译探针仍使用开发 JDK。

```sh
TEST_JAVA=/path/to/runtime/bin/java sh verify.sh "$archive" /path/to/plugin-fat.jar /path/to/jlshell-app-bundled.jar
```
