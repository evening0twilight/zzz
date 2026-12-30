# <img src="../web/mark.svg" width="36" alt=""> ZZZ Auction Helper

[简体中文](../README.md) · [繁體中文](README.zh-TW.md) · **English** · [日本語](README.ja.md) · [한국어](README.ko.md)

**[Download the Android 3.4 beta APK](https://github.com/evening0twilight/zzz/releases/download/v3.4/zzz-auction-android-arm64.apk)** · [Release notes](https://github.com/evening0twilight/zzz/releases/tag/v3.4) · [SHA-256](https://github.com/evening0twilight/zzz/releases/download/v3.4/SHA256SUMS) · [Project site](https://evening0twilight.github.io/zzz/en/) · [Web calculator](https://evening0twilight.github.io/zzz/web/)

A floating guide for the **拍卖大亨** auction in *Zenless Zone Zero*. See which clue to buy, what the whole lot might be worth and how high to bid. You make every purchase and bid yourself.

> **Requirements** · Android 8.0 or later, ARM64, landscape mode. **Set the game text to Simplified Chinese.** The language links translate this guide only. The app uses Chinese labels, shown below for reference. Version 3.4 is a debug-signed prerelease. Automated tests and screenshot replays passed. Live gameplay on a physical phone remains untested.

## Start your first auction

1. **Allow the overlay.** Open the app and tap **开启悬浮窗权限**. Allow it to appear over other apps. The app loads the recognition engine without reading your screen. **识别引擎已就绪** means it is ready.
2. **Share the game.** Open the game in landscape, return to the helper and tap **选择游戏画面，启动识盘**. If Android offers single-app sharing, select the game.
3. **Match the sharing mode.** Tap the floating button → **设置** (settings) → **共享范围**. Choose **仅游戏** for game only or **整个屏幕** for the entire display. Tap **保存设置** to save.
4. **Return to the auction.** Start with **1207 · 默认** (default), **稳健** (conservative), **自动识盘** (automatic scans) and **常显建议** (keep advice visible). A green **选1** points to the first row. Tap the in-game button just to its left.

Drag the floating button or panel title to move it. The panel docks after 4 seconds by default. You can choose 8 seconds or disable docking. Tap the side panel for the reasoning and **记录** for confirmed clues and the last ten settlements. Tap **退出** or stop screen sharing in Android to finish.

In **设置**, set the final bid reminder (**终拍提示窗口**) to 1–5 seconds and choose whether to keep Z and S items. Leave the settlement screen visible briefly so the app can save the result. If the next game still shows old clues, tap **记录** → **开始新局** to start a fresh match.

## Read the overlay

| Example on screen | What it means |
| --- | --- |
| 买第 1 条 · 1,000 | Buy clue 1 for 1,000. The green marker only points to the button. |
| 无需加价 | No raise recommended. The arrow stays hidden when bidding is disabled, results are pending or there is no clear choice. |
| R2 · 投入 10,400 | Round 2, total spent 10,400. Check both against the game before acting. |
| 估值 / 整箱上限 | Estimated value and recommended bid ceiling for the whole lot. Expand the panel for individual clue limits. |
| 按上限回本约 88.5% | If you win at the ceiling, the model estimates an 88.5% chance of covering your bid, entry fee and spending so far. Your chance of winning the auction is unknown. |
| 场次待核 · 勿跟价 | Check the room and the in-game value range before bidding. Three clues priced at 1,000 each do not identify the room. |

### Choose a strategy

- **1207 · 默认** is easier to reproduce across repeated scans. It estimates the break-even probability using a normal approximation.
- **精确组合** (`exact_calc`) weights sampled combinations. Its 1.5-second sampling budget can produce different estimates for the same screen. The probability is omitted when the effective sample size falls below 10.

The Android port uses [a pinned revision of Wuwang777/zzz-auction](https://github.com/Wuwang777/zzz-auction/tree/04945b788c3d5988072a898c6a06b4e2a4917afc) for board parsing, clue verification, bid decisions and the 355-item catalog. It models two rooms, **新贵场** and **富豪场**. The app tries to detect the room and agent first, then uses your fallback settings. Screen proportions, OCR and sampling time can affect the result.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Only an edge tab appears | Enable **自动识盘** and **常显建议**, save, then close settings and history. In **点按识盘** mode, tap **识盘** after every screen change. |
| Advice appears without an arrow | Set **推荐线索标记** to **按钮旁标出**. Use full-screen landscape. If sharing and screen proportions differ, follow the text. |
| 未识别拍卖 / 等待新画面 | Check the shared app, board and right-hand options. Tap **识盘** to retry. In full-screen sharing, the panel may briefly hide to keep the board visible. |
| 画面变化 · 正在刷新 | Automatic mode checks for changes about every 150 ms. It removes old advice when the screen changes. New calculations take additional time. |
| 正在恢复画面 | With sharing active, automatic mode retries after a capture error or about 2.3 seconds without frames. If Android stopped sharing, authorize it again in the helper. |
| Android refuses an update | This APK uses the same signature as the distributed 3.3 beta. Local builds and Actions artifacts can use different keys. Uninstalling erases local history. |

For **识盘失败**, expand the panel to read the error. Run **离线自检** on the home screen to test the installation. When reporting issues, include your device, Android version, sharing mode and auction phase. Hide your UID in screenshots.

## Privacy and use

Android screen capture requires your approval. Processing stays on the device. The app has no internet permission and neither saves nor uploads screenshots. Match records stay in private app storage. Follow the [upstream usage terms](https://github.com/Wuwang777/zzz-auction/blob/04945b788c3d5988072a898c6a06b4e2a4917afc/README.md). For personal study only. Do not resell.

## Web edition and development

- [Web 2.0 guide and rules, in Chinese](WEB.zh-CN.md). Share a desktop game window or import a screenshot. The web edition uses simplified rules with its own 10% margin.
- [Build, test and deploy](BUILD.md) · [GitHub Actions downloads](https://github.com/evening0twilight/zzz/actions/workflows/build-apk.yml)
