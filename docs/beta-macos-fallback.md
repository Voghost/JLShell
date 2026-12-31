# Beta 发布时用本机补 macOS 包

正常发布仍从 `beta` 分支触发 Release，留空 `mac_fallback`。通过测试后，三个平台在 GitHub 并行构建。维护者可以在已登录 `gh` 的 Apple Silicon Mac 上启动下列监听。需要原生 arm64 JDK 25、Maven、Python 3.9+、Xcode 命令行工具以及仓库的发布权限。

## 自动接手

在桌面仓库根目录执行，替换为实际的公开 Beta 任务编号和版本。建议在触发 Release 后立即启动监听，保持 Mac 联网。下面的 `--publish` 允许脚本提前在本机打包，并在仅 macOS 构建失败或未获分配时接手完整 Beta 发布，包括 GitHub 预发布、OSS 上传和官网通知。

```bash
RUN_ID=51626848940
VERSION=0.3.6
nohup python3 -u .github/scripts/resume_beta.py --run-id "$RUN_ID" --version "$VERSION" --publish \
  >"/tmp/jlshell-beta-$RUN_ID.log" 2>&1 </dev/null &
tail -f "/tmp/jlshell-beta-$RUN_ID.log"
```

### 什么时候在本机打包

使用 `--publish` 且未指定 `--directory` 时，脚本默认在 **macOS 作业排队满 5 分钟（300 秒）** 后，核对原任务的 `beta` 提交并从该提交开始在本机打包。只计算等待 GitHub 分配 macOS 运行器的时间。云端已经开始构建后，即使构建耗时超过 5 分钟，也不会因此启动本机打包。本机打包本身没有 5 分钟的完成期限。

脚本继续监听原任务，保留 GitHub 上的所有作业，Windows 和 Linux 构建照常运行。省略 `--publish` 只检查恢复条件。指定 `--directory` 则复用已有产物。这两种用法都不会提前启动本机构建。

### 什么时候接手发布

- **原任务成功时**，脚本直接退出，即使本机已打出 macOS 包，也不会上传或重复发布。
- **只有 macOS 失败或未获分配时**，脚本等原任务结束，确认测试、Windows 和 Linux 都成功，发布与上传都已跳过，再复用本机预先构建的包。若此前未触发本机打包，也未指定已有目录，脚本此时在本机打包。
- 整次任务被手动取消、仅打包、发布稳定版或已部分发布时，脚本都会停止。原提交必须在 `beta` 历史中，后续差异仅允许指定的恢复脚本、工作流和说明。

### 校验与重试

- 每次发布只启动一次监听。监听中断后，可对已失败的原任务运行相同命令，先确认没有正在执行的恢复任务。已有本机产物时，可按下方示例指定目录复用。
- 本地从原提交的 Git 归档构建，执行运行时检查和临时签名校验。此方式未使用 Apple Developer ID 或公证。开发机只上传 Mac ZIP 到独立的 GitHub 草稿，OSS 和官网密钥保留在 Actions。
- 恢复任务核验草稿指向、SHA-256、程序架构和版本，复用原发布说明、Windows 包、Linux 包和 Linux 生成的通用更新 JAR。标签仍指向原构建提交。发布完成并核对公开 ZIP 后，监听脚本移除本次临时草稿。
- 恢复失败时保留草稿与本地输出。若已有正式标签、同名 Release 或部分 OSS 对象，请先检查失败阶段，避免重复发布。发布后核对 `oss-upload-manifest`、官网 Beta 下载和更新接口，确认稳定版未变。

## 手动预先构建并复用

可以在 GitHub 排队时先构建。使用原任务的 40 位提交 SHA 和空目录。脚本会打印输出目录，保留 `mac-source.txt` 和 `SHA256SUMS` 方便复核。

```bash
SHA=$(gh run view "$RUN_ID" -R Voghost/JLShell --json headSha --jq .headSha)
OUT=$(mktemp -d)
bash .github/scripts/package_release_mac_local.sh "$VERSION" "$SHA" "$OUT"
python3 .github/scripts/resume_beta.py --run-id "$RUN_ID" --version "$VERSION" --directory "$OUT" --publish
```
