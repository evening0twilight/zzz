# 绝区零 · 拍卖大亨助手 2.0

同一套拍卖规则，两个本地识盘入口。只读画面，手动操作游戏。按简体中文横屏界面设计。

## 快速开始

从 [Build Android APK](https://github.com/evening0twilight/zzz/actions/workflows/build-apk.yml) 的成功构建下载需要的产物。

| 产物 | 使用方式 |
| --- | --- |
| zzz-auction-tycoon-debug-apk | 解压安装 app-debug.apk，按引导授权悬浮窗和录屏。每次点「一键识盘」时隐藏悬浮窗，等 120 ms 后取帧。 |
| auction-desk-offline | 解压后用桌面 Chrome 或 Edge 打开 Auction-Desk-2.0.html。含完整本地 OCR，可断网导图。 |
| auction-desk-web | 解压到静态站点根目录或子目录。用 HTTPS 访问，保留 ocr/ 及相对路径。 |

安卓点悬浮窗的场次按钮切换场费，拖标题移动，点标题收起或展开。「校正」可修正金额、录入拟出价或换算全箱均价。「记录」管理已知线索、试算及记录提前竞拍，切到下一局请点「新局」。调试版签名随构建可能变化，若系统拒绝覆盖安装，请先确认旧版数据不再需要，再卸载重装。

PC 可选完整游戏窗口、拖放、粘贴或导入截图。自动识盘约每 3 秒刷新一次，实际频率取决于电脑性能和浏览器后台调度。窗口含标题栏或黑边时，点「框选画面」拖选完整游戏内容。按空格刷新，点数字可修正读数。浏览器限制本地文件共享屏幕时可用 localhost 或 HTTPS。小窗优先使用浏览器画中画，不支持时退回普通弹出窗口。

## 打一局怎么用

1. **选场。** 大众、新贵、富豪的标准入场费分别为 0、50,000、100,000。按游戏「本局投入」读入费用，助手另计场费。若入场减免或规则变更，按实际总费用校正，避免重复扣。
2. **攒线索。** 每局最多四回合。个人候选、共享公示和珍贵线索拍卖的性质不同。右侧有绿勾且识别到有效文本才自动记入，共享或拍得的线索可以手动补录。看见候选不代表已获得。跨回合去重，累计投入用最新读数覆盖。刷新网页或停止安卓服务会清除本局记录。
3. **对范围。** 输入「全箱每格均价80601.96」和「全箱总占格102」可配对试算。全箱均价乘实际占用格数，不能直接乘 120 或已显色格数。「占格恰好为6格」的单件均价需要「6格件数5」这类同组数据。不同范围可能重叠，不能无条件相加。紫色多时检查小型工业品，显色格数不等于藏品数量。
4. **决定是否提前。** 从第 2 回合共享公示开始，全场最多一次。按当下显示的费用试算，只有信息优势值得付费且可接受起拍价时才考虑。成功者额外获得一条私人线索并自动按起拍价参与。游戏确认后再记录归属。若是自己发起，屏显投入增加至少该笔费用时推定已经包含，其他消费可能干扰这个判断，请手动复核。别人发起不扣自己的费用。
5. **核对下一口。** 参考保本线取估值下限减自己的总费用，建议最高价再留 10% 余量，向下取整，最低为 0。估值区间随信息变化，不保证成交利润。最低加价会因场次而异，需核对当前领先者、余额和出价次数。例：大众场下限 113,900、投入 5,400，得到 108,500 和 97,650。若已领先 80,000，再加 20,000 就超限。
6. **复盘。** 拍中净收益按实值减结算页「获拍者花费」。未拍中才可能分到超额的 25%，复盘按 max(获拍者花费 − 实值, 0) ÷ 4 向下取整，再扣自己的费用估算。结算总花费和最后一口报价可能不同，游戏结算为准。

## 规则与证据

- [官方 3.4 公告](https://zzz.mihoyo.com/news/167568)及[官方玩法介绍](https://zenless.hoyoverse.com/zh-cn/news/167599)说明四人竞拍和限时安排。公告列明拍卖大亨于 2027-01-13 05:59:59（UTC+8）关闭。
- [官方玩法长图](https://img2-tc.tapimg.com/moment/etag/tc_1796350551848_494fefcf883857d5.png/_tap_ugc.jpg)说明阶段、提前竞拍和收益。[游戏内玩法指引截图](https://download.zw148.com/storage/images/2026/12/04/YiUe7n1c4kfbSsJk.webp)列出超额分成与收费项目。
- [场次截图](https://www.miyoushe.com/zzz/article/80323644)、[对局与结算](https://www.miyoushe.com/zzz/article/79927897)、[线索拍卖](https://www.miyoushe.com/zzz/article/79925090)用于校对界面与费用。按结算页总花费测算未中收益属于实拍推断。
- [社区富豪场样本](https://www.reddit.com/r/EnigmaLabyrinthZZZ/comments/1yhfnue/100m_bid_coins_in_3_days_statistics_strategies/)与[玩家心得](https://www.pttweb.cc/bbs/MiHoYo/M.1797444738.A.240)提供线索搭配和占格经验。T0/T1/T2 是启发式优先级，10% 余量和紫格预警是助手策略，不是官方赔率或保底。

## 构建和部署

安卓使用 JDK 17、Android SDK 34 和 Gradle Wrapper 8.7。运行 `./gradlew testDebugUnitTest assembleDebug`。APK 内置 ML Kit 简体中文识别模型。

网页不需要安装 npm 依赖。用 Node 20+ 运行 `node --test tests/auction.test.mjs`，用 `node scripts/standalone.mjs dist/Auction-Desk-2.0.html` 生成单文件。多文件站点可本地启动 `python3 -m http.server 8080 --bind 127.0.0.1 --directory web`，再访问 http://localhost:8080/ 。线上部署使用 HTTPS，同源提供 .mjs 和 .js（text/javascript）、.wasm（application/wasm）、.traineddata.gz（原始 gzip 或正确的 Content-Encoding）。需允许同源 Worker、WebAssembly 和用户发起的窗口共享。网页 OCR 授权见 [第三方说明](web/ocr/THIRD-PARTY.txt)。

界面布局、截图比例、压缩、字体和光效会影响读数。用真实截图测试过识别区域和规则；实际机器的屏幕共享及录屏授权仍需实机核对。工具不注入游戏、不自动点击或出价，不保存或上传截图。
