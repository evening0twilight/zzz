# 构建与测试 · Build and test

[简体中文](../README.md) · [繁體中文](README.zh-TW.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

只想安装助手，请下载 [Android 3.4 测试包](https://github.com/evening0twilight/zzz/releases/tag/v3.4)。以下命令从仓库根目录运行，适用于 macOS 或 Linux。首次构建需要联网。

For installation, use the [3.4 prerelease](https://github.com/evening0twilight/zzz/releases/tag/v3.4). Run the commands below from the repository root on macOS or Linux. The first build needs network access.

## Android 3.4 · ARM64

| 工具 / Tool | 版本 / Version |
| --- | --- |
| JDK | 17 |
| Android SDK | Platform 35, Build Tools 35.0.0 |
| Android NDK | r27c (27.2.12479018) |
| Python | 3.12 |
| CMake / Ninja | 3.31.x / Ninja |
| Gradle | 8.11.1 via `./gradlew` |

设置 `JAVA_HOME` 和 `ANDROID_HOME`，将 Android 命令行工具加入 `PATH`。如已安装对应的 SDK 和 NDK，可跳过第一行。

Set `JAVA_HOME` and `ANDROID_HOME`, then put the Android command-line tools on your `PATH`. Skip the first line if those SDK and NDK packages are already installed.

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"

python3.12 -m venv .mobile-deps/venv
. .mobile-deps/venv/bin/activate
python -m pip install 'cmake==3.31.*' ninja numpy==1.26.2 pillow==11.0.0 highspy==1.16.1
python scripts/prepare_pc.py
scripts/build_highs.sh
export PYTHONPATH=".mobile-deps/python:app/src/main/python"
python -m unittest discover -s tests -p 'test_mobile*.py'
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

**APK** → `app/build/outputs/apk/debug/app-debug.apk` · `com.zzz.auctionhelper` · `arm64-v8a`

本机和 CI 的调试签名可能不同。要保留已有记录，请先确认签名兼容。卸载会清除本机数据。

Local and CI debug builds may use different signing keys. Check compatibility before replacing an existing installation. Uninstalling erases match history.

### 核心依赖 · Engine and dependencies

- [prepare_pc.py](../scripts/prepare_pc.py) 从 [PC 项目固定提交](https://github.com/Wuwang777/zzz-auction/tree/04945b788c3d5988072a898c6a06b4e2a4917afc) 提取运行所需的模块、图鉴、模板和 PP-OCRv4 模型。已有包含该提交的本地克隆时，可改用 `python scripts/prepare_pc.py --repo /path/to/zzz-auction`。生成内容位于 Git 忽略的 `.mobile-deps/`。
- [build_highs.sh](../scripts/build_highs.sh) 校验 HiGHS 源码包并编译 ARM64 动态库。适配层转换 NumPy 整数索引类型，通过 HiGHS C API 传递矩阵，并在原策略得出上限之后计算回本率。
- The preparation script extracts the pinned PC engine, catalog, templates and PP-OCRv4 model into the ignored `.mobile-deps/` directory. Use `--repo /path/to/zzz-auction` for an existing checkout containing the pinned commit. The native build verifies the HiGHS source archive and builds its ARM64 library. The adapter handles NumPy index types and the HiGHS C API. It computes break-even probability after the strategy sets the ceiling.

### 截图回放 · Screenshot replay

以下为可选测试，沿用上面的虚拟环境与 `PYTHONPATH`。截图需自行提供。购买页应为首轮三条线索均为 1,000 的画面。竞拍测试依次使用第一轮竞价、单条揭晓、第二轮竞价，预期投入分别为 3,000、5,199、10,400。具体断言见 [购买页](../scripts/check_purchase.py) 和 [竞价页](../scripts/check_bids.py)。

These optional tests use the virtual environment and `PYTHONPATH` above. Supply your own matching images. The purchase fixture expects three first-round clues priced at 1,000 each. The bid fixtures expect round one, its single-row reveal, then round two, with spending of 3,000, 5,199 and 10,400. The scripts check specific readings. Arbitrary screenshots will fail these assertions.

```sh
python -m pip install onnxruntime==1.22.0
python scripts/check_purchase.py purchase.jpg
python scripts/check_bids.py --loops 25 round1.jpg reveal.jpg round2.jpg
```

[切页测试](../scripts/GuardReplay.kt) 另需 Kotlin/JVM 编译器。该测试检查每对画面之间的切换和两侧遮挡，不需要 Android 设备。

The page-change test requires a Kotlin/JVM compiler. It compares pairs of images with and without edge overlays on the host JVM.

```sh
kotlinc app/src/main/java/com/zzz/auctionhelper/PageGuard.kt scripts/GuardReplay.kt \
  -include-runtime -d .mobile-deps/guard-replay.jar
java -Djava.awt.headless=true -jar .mobile-deps/guard-replay.jar \
  purchase.jpg round1.jpg reveal.jpg round2.jpg
```

## Web 2.0 · Node.js 20+

[网页操作与规则](WEB.zh-CN.md) · [OCR 第三方说明 / OCR notices](../web/ocr/THIRD-PARTY.txt)

无需安装 npm 依赖。依次运行测试、生成单文件离线版、启动多文件站点。浏览器访问 [localhost:8080](http://localhost:8080/)。

No npm dependencies are required. Test the rules, generate a standalone HTML file, then serve the multi-file app at [localhost:8080](http://localhost:8080/).

```sh
node --test tests/auction.test.mjs
node scripts/standalone.mjs dist/Auction-Desk-2.0.html
python3 -m http.server 8080 --bind 127.0.0.1 --directory web
```

线上部署使用 HTTPS。以同一源提供 Worker、JavaScript 模块、WebAssembly 和语言包，并允许用户主动共享窗口。浏览器限制本地文件共享屏幕时，使用本地服务器或导入截图。

Use HTTPS for deployment. Serve workers, JavaScript modules, WebAssembly and language data from the same origin. Allow user-initiated window sharing. If screen capture is blocked for local files, use the local server or import screenshots.

| 文件 / File | Content-Type |
| --- | --- |
| `.mjs`, `.js` | `text/javascript` |
| `.wasm` | `application/wasm` |
| `.traineddata.gz` | `application/gzip` for raw gzip bytes, or the correct `Content-Encoding: gzip` for browser decompression |

[工作流源码 / Workflow](../.github/workflows/build-apk.yml) · [构建结果 / Actions](https://github.com/evening0twilight/zzz/actions/workflows/build-apk.yml)

| 构建产物 / Artifact | 用途 / Contents |
| --- | --- |
| `zzz-auction-tycoon-debug-apk` | Android 调试包 / Android debug APK |
| `auction-desk-offline` | 单文件离线版 / Standalone HTML |
| `auction-desk-web` | 可部署的网站 / Deployable site |

## 识别与刷新 · Capture and refresh

- 安卓通过 MediaProjection 获取画面，在中央 16∶9 区域解析棋盘。固定区域优先用 PP-OCRv4 读取文字，其他区域由离线 ML Kit 辅助识别。识别结果交给 PC 版 `FramePipeline` 判断。
- 自动模式在识别期间检查局面。约 1.4 秒没有可核对的新帧时暂停建议。连续约 2.3 秒取不到帧时尝试替换读取通道。连续失败时降低分辨率，重试间隔最长 2 秒。手动模式仅自动补试一次。系统撤销共享后需要重新授权。
- Android captures the game with MediaProjection. The adapter centers the board in a 16∶9 crop and reads fixed fields with PP-OCRv4. Offline ML Kit assists with other regions. The PC engine's `FramePipeline` makes the decision.
- Automatic scans check for changes while processing. Advice pauses after roughly 1.4 seconds without a fresh frame to verify. After about 2.3 seconds without frames, the app tries to replace the reader. Repeated failures reduce the capture resolution and increase the retry interval up to 2 seconds. Manual scans retry once. If Android ends screen sharing, you must grant access again.

## 项目主页 · Project site

[发布工作流](../.github/workflows/pages.yml) 使用 Node 22，从五份 README 生成静态页面。修改指南时保留简介、使用条件引用块和五个二级标题的顺序。各语言的搜索标题和摘要在 [locales.mjs](../site/locales.mjs)。浏览器工具仍可独立构建。

The Pages workflow renders the five README files with Node 22. Preserve the introduction, requirements blockquote and order of the five level-two sections. Localized metadata lives in [locales.mjs](../site/locales.mjs). The standalone web tool has no npm build dependency.

```sh
npm ci --prefix site --ignore-scripts
node site/build.mjs
node site/check.mjs
python3 -m http.server 8080 --bind 127.0.0.1 --directory dist/pages
```

[网站地图 / Sitemap](https://evening0twilight.github.io/zzz/sitemap.xml) 覆盖五份使用指南和网页版。项目位于 `/zzz/` 子目录，域名根目录的抓取策略由站点所有者管理。

The sitemap covers five guides and the calculator. The project lives at `/zzz/`. Host-wide crawler rules belong to the domain root.
