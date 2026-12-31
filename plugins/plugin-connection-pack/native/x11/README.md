# 内嵌 X11 显示模块

[WeirdX 1.0.32](https://www.jcraft.com/weirdx/) 的 Java 源码来自 [Debian 源码归档](https://deb.debian.org/debian/pool/main/w/weirdx/weirdx_1.0.32.orig.tar.gz)，原始 tar.gz 的 SHA-256 为 `ef89a49507ec9813ce942f15da95ab7c20e4391348999dba141b20391709df45`。本目录的 weirdx-sources.zip 只保留上游 com/jcraft/weirdx 下的 Java 源码、README 及 COPYING，无预编译代码。版权归原作者所有，按 GPL-2.0-or-later 分发，见 [COPYING](COPYING)。

在插件目录执行 `python3 native/x11/build.py target/classes`。脚本从源码编译 Swing 显示模块，去掉 Applet、独立监听、远程执行和脚本入口，使画布支持尚未显示的 Swing 标签页。新增 EmbeddedDisplay 适配器使用相同许可。输出 x11/display.zip 和 x11/display-sources.zip。后者包含实际参与编译的全部 Java 文件、COPYING 与 BUILD.txt。编译这部分不访问网络。

插件为每个 XDMCP 页面隔离显示类的静态状态，自行检查目标地址和 X11 会话凭证，随后只将已授权的数据流传给显示模块。该模块仅覆盖部分 X11 核心功能，无法保证现代桌面所需的全部扩展。请仅在可信网络中连接可信主机。
