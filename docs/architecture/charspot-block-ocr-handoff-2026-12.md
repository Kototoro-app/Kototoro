# 整块 OCR 与 CharSpot 接入交接（2026-12-24）

分支 `feat/charspot-block-ocr`，基于 `devel` 的 `1890aa868`。

**现状：已实现，日语 AUTO 已改用 CharSpot；未完成的部分见“剩余工作”。**
**2026-12-26 起默认模型换成 CharSpot v2-small，见“更换为 v2-small”；其余章节写的是第一代 base。**
“外部数据”来自模型作者或公开榜单；“对比结果”是本项目自测。“建议实现”保留为设计依据，实际差异见“实现结果”。

## 目标

1. 给高级 OCR 增加“先把文本行合并成块，再整块识别”的分支。
2. 用它接入 CharSpot base，作为**可选**日语识别模型，不改现有默认（日语 AUTO 仍是 `mangaocr_2025_onnx`）。
3. 对比 MangaOCR 单行、MangaOCR 整块、CharSpot 整块、Baberu 整块，区分提升来自流程还是模型。

## 为什么

现在的流程是 DBNet 检测单行 → 逐行识别 → 按位置合并文字。
CharSpot、Hayai、Baberu 都是按整个文本框训练和评测的，直接喂单行会丢掉上下文和阅读顺序。

外部数据（[JMangaBench_Read](https://github.com/muscgab/JMangaBench_Read)，7,789 个日漫文本框，整句全对率）：

| 模型 | EM |
|---|---|
| Hayai v2.7 Supernova p256 | 95.17% |
| CharSpot base（作者自测，v1.3.3） | 94.84% |
| CharSpot small | 92.37% |
| Baberu v1.1 | 81.90% |
| 原版 manga-ocr | 78.52% |

我们用的 `l0wgear/manga-ocr-2025-onnx` 和固定版本的 Baberu 都不在榜上，不能拿这张表直接当它们的成绩。
CharSpot 与评测集是同一作者；评测框来自紧贴文字的检测器，作者也说明成绩未必能迁移到整气泡或单行裁图。

## CharSpot 契约

- 来源：<https://huggingface.co/muscgab/manga-ocr-charspot>，Apache-2.0，固定 revision
  `2727722459d7878ea17440ca8e47612179ba47cc`；参考实现在 <https://github.com/muscgab/manga-ocr-charspot>
  的 `manga_ocr_charspot/core.py` 与 `backends/onnx.py`。
- 建议文件：
  - `base/model_q8_fast.onnx`，49,812,847 字节，SHA-256
    `1dd79d9ca25ee512a9791627fdf5844383055282177679cb6462046e34715175`（作者标注为 ARM64 CPU 最快）
  - `base/vocab.json`，62,244 字节，SHA-256
    `9f72fc7852b1432bcb61b3b94b2e4cd8abef52b01e9051550a6a3070e2b314d5`（与仓库根目录的 `vocab.json` 内容相同）
  - 备选 `base/model_q8.onnx`，SHA-256 `89cd5b46c519749e9413de33ae666d7137e228228fc09f309154a8f8b2f47076`，
    无级联，JMB-Hard 上 EM 高约 0.5 个百分点
- 输入 `img`：`[1, 3, H, W]` float32，**原始 0–255 RGB，不归一化**，H/W 是 16 的倍数。
- 输出：`boxes [N,4]`、`scores [N]`、`ids [N]`、`order [N]`。NMS、去注音和阅读顺序都在图内完成，
  按 `order` 依次取 `ids` 拼字符串即可，没有自回归解码。N 可能为 0。
- 预处理：在 `ceil(h*s/14) * ceil(w*s/14) <= 256` 的条件下求最大的 `s`（参考实现二分 60 次），实际缩放为
  `s*16/14`，画布是 `gh*16 × gw*16`；PIL bicubic 等比缩放后放左上角，其余填四边像素的逐通道中位数。
  PIL 的 bicubic 在缩小时会抗锯齿，`Bitmap.scale` 不会；要么实现同样的重采样，要么测出差异可以接受。
- 词表：`vocab.json` 的 `characters`（6,817 个）+ 1 个空串补到 6,818 + 12 个 `!?` 组合（先 4 个两字符、
  再 8 个三字符，均按 `!`、`?` 的顺序嵌套）；id 6830 是拒识，跳过。
- 量化图用到 `MatMulNBits`（作者要求 ORT ≥ 1.18，项目是 1.24.3）和 `If`，要在真机确认能建会话。
- 只支持日语；作者说明它对很密或高度风格化的文字较弱。

## 代码事实

路径省略前缀 `app/src/main/kotlin/org/skepsun/kototoro/`。

- `reader/translate/domain/ReaderPageTranslationProcessor.kt`
  - `resolvePageOcrRouteOrder()`：模型 ID → `OcrRecognizerBackend`；整页失败时兜底 ML Kit。
  - `recognizeTextByRoute()`：检测器 × 识别器分派。`recognizeWithBaberu()` 已对所有检测器统一取
    `regions`，是新分支最合适的参照。
  - `mergePageTextBlocks()`：识别后合并。`detectorId` 全部以 `bubble_detector:` 开头时跳过合并。
  - `shouldMergeFragments()`：只看位置、方向和角度，不依赖识别出的文字，识别前就能用。
- `reader/translate/domain/ReaderTextMergeCoordinator.kt`：分组（并查集 + 边剪枝）与拼文字写在同一个
  `merge()` 里，且会丢弃文字为空的组，所以不能直接拿空文字去调。
- `reader/translate/data/OnnxOfficialModelCatalog.kt`：模型目录，支持逐文件 SHA-256。
- `settings/OcrModelsRoute.kt`：`READER_TRANSLATION_VISIBLE_RECOGNIZER_MODEL_IDS` 决定设置页显示哪些识别模型。
- OCR 缓存键与 `ChapterTranslationRecipe` 都已包含识别模型 ID；新模型用新 ID 就不会读到旧缓存。
  若改动**已有**模型的流程，要同时改变缓存键或 `READER_TRANSLATION_PIPELINE_VERSION`。

## 建议实现

1. 从 `ReaderTextMergeCoordinator` 抽出只负责分组的方法，`merge()` 复用它，并加一个输入/输出都是 `TextRegion`
   的合并方法。现有 `merge()` 行为要保持不变。
2. 新增 `CharSpotOcrReaderTextRecognizer`，结构参照 `BaberuOcrReaderTextRecognizer`（会话懒加载、推理锁）。
   预处理和词表解码写成不依赖 Android 的纯函数，便于 JVM 单测。
3. `OcrRecognizerBackend` 加 `CHARSPOT`，走“检测 → 合并 → 识别”；`BUBBLE` 检测器给出的已经是块，跳过合并。
4. **识别后不能再合并一次。** 合并阈值随框的宽高放大，块比行大得多，相邻气泡会被误并。给整块结果的
   `detectorId` 加专用前缀，让 `mergePageTextBlocks()` 跳过；不要借用 `bubble_detector:`，它还会被解析出
   `classId`。`detector_id` 会随 OCR 缓存序列化，所以命中缓存时同样有效。
5. 目录与设置页可见列表各加一项；不加进 `AdvancedOcrModelPackWorker.REQUIRED_MODEL_IDS`，否则会让已装好
   高级模式的用户变成“未就绪”。
6. MangaOCR 与 Baberu 先保持逐行，等对比结果再决定要不要切到整块。

单测：分组与原 `merge()` 一致；相邻气泡不误并；预处理尺寸和补边；词表的 `!?` 组合与拒识 id；目录 URL 固定
revision 且带哈希。参考 `app/src/test/kotlin/org/skepsun/kototoro/reader/translate/domain/`。

## 对比方案

- 数据：`JMangaBench_Read` 的 `data/gt.jsonl` + Hugging Face 数据集里的 `main/<key>.png`。
  取 `rating == "g"`、`role` 为 `d`/`n` 的框，固定种子抽约 400 个。许可是 CC BY-NC-SA 4.0，**只在本地评测，
  不要把图片或标注提交到仓库**。
- 它只有裁好的文本框，没有整页：
  - 直接裁图：测识别器的整块能力。
  - 把裁图留间距拼成合成页，跑 DBNet → 合并 → 识别，再按位置配回标准答案：测完整流程，也能量出误合并和漏检。
    合成页代替不了真实漫画页，最后仍要用几页真实日漫目测。
- 打分用仓库自带的 `eval/score.py`（RIN 归一化），同时报 EM、CER 和单块耗时。
- DBNet 模型：`https://huggingface.co/Skepsun/manga-translator-ui-onnx` 的 `detect-20241225.onnx`（约 306 MB），
  哈希见 `reader-core` 的 `MangaOcrModels`。离线复刻时照 `DefaultDbNetTextDetector` 的参数：长边 1024、
  双边滤波、阈值 0.5/0.7、unclip 2.3。
- 服务器耗时不代表手机，性能要在 ARM64 真机上另测。

决定是否改默认：CharSpot 整块在合成页和真实页上都不输 MangaOCR，且真机耗时可接受，再考虑把日语 AUTO 切过去。

## 实现结果

- 分组：`ReaderTextMergeCoordinator.mergeRegions()` 与 `merge()` 共用同一分组，几何规则抽到 `ReaderTextMergeRules`。
- 识别：`CharSpotOcrReaderTextRecognizer` + 纯 Kotlin 的 `CharSpotOcrModel`；预处理与参考实现（Pillow）逐字节一致。
- 整块识别的分组对几乎相接的行（归一化距离 ≤ 0.1）不做剪边。原规则只看距离的倍数，列间距接近 0 时
  会把同一段话拆开。逐行识别的模型仍用原规则，同样的问题还在，需另行评估。
- 整块结果的 `detectorId` 带 `text_block:` 前缀，识别后和命中缓存时都不再合并。
- 日语页“至少 3 块才算成功”是按行计的，整块识别只要求 1 块；与 ML Kit 兜底结果比较时只比字数，不比块数。
- 取消 OCR 时直接结束，不再被当成识别失败而去跑 ML Kit。
- `OnnxModelManager`：已安装且版本一致的模型不再联网核对；其余核对请求限时 15 秒。
  原代码每次加载都要联网核对且没有超时，网络停滞时会一直等待（读代码发现，没有实际复现）。

- 日语 AUTO 改用 CharSpot，高级 OCR 下载包里也由它替换 MangaOCR；MangaOCR 仍可手动选择。
  - 只装了 MangaOCR 的用户先继续用它，后台下载 CharSpot（每次启动最多发起一次），装好后自动切换。
  - OCR 缓存键区分两者，切换后不会读到 MangaOCR 的旧识别结果；已经渲染好的译图不会重做。
- 设置里手动选择 CharSpot 或 Baberu 原来不生效：`AppSettings.readerTranslationAdvancedRecModelId` 的允许列表漏了它们，
  读取时变回 AUTO。已修复，并用测试保证设置页列出的模型都能选中。

## 对比结果（2026-12-24，x86 CPU）

`JMangaBench_Read` 固定种子抽 400 框，EM / CER 单位为 %。

直接裁图：

| 模型 | EM（95% CI） | CER |
|---|---|---|
| CharSpot base q8_fast | 95.0（92.4–96.7） | 1.07 |
| CharSpot base q8 | 94.75（92.1–96.5） | 1.16 |
| Baberu INT4 | 84.5（80.6–87.7） | 4.52 |
| MangaOCR，不过滤噪声 | 79.0（74.7–82.7） | 6.06 |
| MangaOCR，含应用的噪声过滤 | 75.25（70.8–79.2） | 7.11 |

合成页（DBNet → 分组 → 识别），两列是裁图间距，单位像素：

| 流程 | 间距 60 | 间距 24 |
|---|---|---|
| MangaOCR 逐行（现状） | 57.0 / 22.62 | 45.0 / 33.67 |
| MangaOCR 整块 | 60.75 / 19.75 | 47.75 / 30.18 |
| Baberu 逐行 | 60.0 / 20.48 | 47.5 / 31.25 |
| Baberu 整块 | 63.5 / 18.42 | 51.75 / 27.24 |
| CharSpot 逐行 | 70.5 / 18.25 | 57.0 / 29.66 |
| CharSpot 整块 | 70.5 / 15.74 | 58.0 / 26.0 |

- 提升主要来自模型。整块流程让 MangaOCR 和 Baberu 的 EM 提高约 3–4 个点；CharSpot 的 EM 基本不变，但 CER 更低，
  识别次数约减半（间距 60 时 647 行 → 340 块）。
- 间距 60 时没有误合并，间距 24 时有 27 组误合并，涉及 60 个裁图。
- 约 17% 的裁图没有被 DBNet 检出，这是合成页最大的损失。合成页是白底且字号混杂，不能外推到真实漫画页。
- `MangaOcrReaderTextRecognizer` 的噪声过滤会误删真实短句，直接裁图的 EM 因此低 3.75 个点，值得单独处理。
- 整块外扩 8 像素时 EM 为 72.25 / 59.0，差距在抽样误差以内，暂不采用。

## 真机验证

2026-12-24，SM8750（arm64，Android 17），debug 包，应用内的识别器，2 线程 CPU。同一批 400 个裁图，每图按一整块识别：

| 模型 | EM | CER | 平均 / p50 / p90 耗时 | 与 x86 结果一致 |
|---|---|---|---|---|
| CharSpot q8_fast | 94.75 | 1.16 | 107 / 68 / 299 ms | 399 / 400 |
| MangaOCR（含噪声过滤） | 75.75 | 7.22 | 249 / 200 / 416 ms | 393 / 400 |

- 耗时含预处理，不含首次加载模型；先跑完 CharSpot 再跑 MangaOCR，机身由 37.3°C 升到 40.0°C，后者可能略受影响。
- 量化图（`MatMulNBits`、`If`）在 ORT 1.24.3 上能建会话；空白图返回空结果，不报错。
- 自绘两气泡整页：DBNet 检出 5 行 → 合并成 2 块 → 文字全对。
- 在应用的“本地模型管理”里删除并重新下载 CharSpot 成功，两个文件的 SHA-256 都正确。
  下载完成后列表仍显示“未下载”，重新进入页面才更新；这是原有行为，对所有模型都一样。

## 真实漫画页

《ブラックジャックによろしく》佐藤秀峰，第 1 卷开头 14 页黑白页（作者开放二次使用，图片不入库）。
在 x86 上跑 DBNet → 分组 → 识别，两个模型都用新分组；人工对照原图，只计文字和语序错误，不计标点：

- 82 个文本块中，CharSpot 错 1 个，MangaOCR 逐行错 14 个（如「永禄」读成「水槽」、「1日平均労働時間16時間」读成
  「18日(土)17時間前に時計」，以及多列语序颠倒）。
- CharSpot 的错误是把竖排中横写的「1000ミリ」读成「10ミリ」，MangaOCR 读成 100；数字仍需留意。
- 原分组规则有 6 处把同一段话拆成两块，新规则全部合并正确，没有误合并。
- 对白和旁白基本都能检出；漏掉的主要是拟声词和「で――」「……」这类极短文字，另有 1 处把电话按键误检为文字。
- 新规则在合成页上：间距 60 时 EM 不变（70.5），间距 24 时由 58.0 降到 56.5，误合并组由 27 增到 30。
  上面“对比结果”的表格是旧规则的数据。
- 只有一部作品，排版规整；手写体、密集气泡和低清扫描页还没有看过。

## 更换为 v2-small

`charspot_v2_small_fast`：`muscgab/manga-ocr-charspot-v2-small` 的 `model_fast.onnx`（41,860,935 字节），Apache-2.0。
输入输出、预处理和 `vocab.json` 与第一代相同。同一批 400 张裁图，SM8750，ORT 1.24.3，CPU 2 线程，
独立测试程序（不含预处理，所以比上面应用内的耗时低）：

| 模型 | EM | CER | 平均 / p50 / p90 耗时 | 内存峰值 | 与 x86 结果一致 |
|---|---|---|---|---|---|
| v2-small fast | 96.25 | 0.58 | 23 / 19 / 24 ms | 238 MB | 400 / 400 |
| v2-base fast（193 MB） | 96.25 | 0.58 | 76 / 62 / 81 ms | 453 MB | 400 / 400 |
| 第一代 base q8_fast | 94.75 | 1.16 | 63 / 37 / 187 ms | 341 MB | 398 / 400 |

- 应用内真机测试（`CharSpotOcrDeviceTest`）通过：下载、校验、识别正常；前 60 张裁图与上表结果完全一致，
  含预处理平均 47 ms（p50 34，p90 84）。
- 已装第一代的用户先继续用它，v2-small 在后台下好后自动切换；第一代不能再选，只在还装着时列出以便删除。
- 手动选过第一代的：日语改为默认，“其他语言”改为 v2-small。
- 可从 Hugging Face 和 ModelScope（`skepsun/kototoro-models` 里的副本）下载。
- 真机自动切换通过：先移走 v2-small，前两页用第一代识别，同时从 ModelScope 下载（约 5 秒），第 3 页起自动用 v2-small，不用重启。
- 真机整页：同“真实漫画页”的 14 页，RT-DETR 检出 92 块。换模型后每页检测加识别约 0.43–0.67 秒，首次加载约 1.6 秒。
- 用同一批 92 个框在 x86 上对比，不计拟声词和标点：第一代错 1 处，v2-small 错 3 处，v2-base 错 1 处。
  v2-small 把压窄横排的「120」读成「10」、「1000ミリ」读成「00ミリ」（另两个读成「10ミリ」），
  并把「血算　生化と」读成「血算と生化と」。
- 查作者公布的 JMangaBench_Read v1.3.4 预测：含 3 位以上连续数字的 22 个框，v2-small 的数字全对；漏数字可能只限于压窄的
  排版，但样本少，仍需留意。

## Hayai 更换为 CJK 版

`hayai_ocr_v27_cjk_int4`：[perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx](https://huggingface.co/perennialtech/hayai-ocr-v2.7-supernova-cjk-onnx)
（固定 `5d593a85`），Apache-2.0，来自 #1334。输入输出和 `tokenizer.json` 与 ZH 版相同，`pos_embedding.npy` 不同，必须一起换。

2026-12-29 在 x86 上对比，ORT 1.24.3，每个进程 2 线程，参数与应用相同（最多 192 块、128 字）。前四行为整块全对数，来自 RT-DETR
检出的 926 个块；日文为 `JMangaBench_Read` 的 400 张裁图。机器当时有其他负载，耗时只看相对值。

| | ZH INT4（原用） | CJK INT4 | CJK INT8 |
|---|---|---|---|
| 英文（287） | 262 | 259 | 256 |
| 韩文（192） | 188 | 188 | 189 |
| 繁体中文（189） | 167 | 167 | 167 |
| 简体中文（14） | 13 | 14 | 14 |
| 日文 EM / CER | 93.0 / 1.73 | 93.0 / 1.91 | 93.25 / 1.76 |
| 两个 ONNX 文件 | 174 MB | 125 MB | 219 MB |
| 内存峰值 | 301 MB | 242 MB | 323 MB |
| 相对耗时（155 个块） | 1 | 0.86 | 0.57 |

- 选 INT4：准确率与 ZH 版相当，下载、内存和耗时都更低。INT8 在这批样本上没有明显更准，作者的骁龙 8 Gen 3 数据里也比 INT4 慢。
- 简体中文有标准答案的只有 14 块，不能下结论。
- 三个模型都没有触到 128 字上限，暂不加重复输出的提前停止。
- Android 上已装 ZH 版的继续用它，CJK 版在后台下好后自动切换；ZH 版不能再选，只在还装着时列出以便删除。
  手动选过 ZH 版的：中文、英文、韩文改为默认，日语和“其他语言”改为 CJK 版。
- iOS 没有后台自动下载：更新后删除 ZH 版的文件，重新下载前用系统识别。
- 真机（骁龙 8 Elite，Android 17，2026-12-29）用 232 张中、英、韩裁图，两个模型逐张交替：

  | | ZH INT4 | CJK INT4 |
  |---|---|---|
  | 每块平均 / P90 | 100 / 134 ms | 86 / 115 ms |
  | 加载加首次识别 | 1.1 s | 0.6–0.8 s |
  | 进程内存峰值（单独运行） | 614 MB | 550 MB |
  | 与 x86 结果逐字相同 | 230 | 225 |

- 应用内用英文漫画测过整页识别（每页约 0.6–2.8 s）和 ZH → CJK 的自动切换。当时发现已安装的模型会等另一个模型下载完才能用
  （`OnnxModelManager` 的下载锁），首页识别等了 14.4 s；现在已安装的模型不进锁，另一页在下载期间 3.0 s，下载完成后的新页改用 CJK 版。
- 中低端手机和 iOS 真机还没有测。

## 验证命令

```bash
./gradlew :app:compileDebugKotlin
./gradlew :app:testDebugUnitTest --tests "org.skepsun.kototoro.reader.translate.domain.*" --no-daemon
```

真机测试 `CharSpotOcrDeviceTest` 默认跳过，需要 `-e ocrModels true`；`-e ocrCrops <目录>` 会逐张识别目录里的 PNG 并写出耗时。
用 `adb install -r` 加 `am instrument` 运行；`connectedDebugAndroidTest` 结束后会卸载应用并清除数据。
小米系统会冻结没有前台界面的测试进程，表现为 CPU 为 0、一直不结束。测试启动后先打开一个空白页保持前台：
`adb shell am start -n org.skepsun.kototoro.debug/androidx.compose.ui.tooling.PreviewActivity`。

`local.properties` 不在仓库里，新机器要自己配置 SDK 路径；国内网络按 `CLAUDE.md` 加代理参数。

## 剩余工作

本分支：

- 中低端手机的速度。
- 更多类型的真实页：手写体、密集气泡、低清扫描。
- 逐行识别仍用原分组规则，会把列间距接近 0 的段落拆开；MangaOCR、Baberu 是否改为整块也未决定。

分支之外：

- **Gemini 默认模型已过停用日期**：`GeminiEndToEndTranslator.kt` 与 `TranslationApiProviderCatalog.kt` 默认
  `gemini-2.0-flash`，[官方停用日期](https://ai.google.dev/gemini-api/docs/deprecations)是 2026-06-01，
  官方推荐替代为 `gemini-3.6-flash`。应单独尽快修，并处理已经保存旧模型名的用户。
- MangaOCR 的噪声过滤会误删真实短句（EM 低 3.75 个点），见“对比结果”。
- 模型下载完成后，管理页要重新进入才显示“已下载”。
- Hayai v2.7：支持日中韩英，整块流程验证后再接。现成的 ONNX 仓库没写许可，应从 Apache-2.0 原权重
  （`JustANormalTinkerer/hayai-ocr-v2.7-supernova`）自行导出。
- 逐行备用识别：manga-translator-ui 只对主模型没识别好的行再跑备用模型（日漫推荐 `48px + mocr`）；我们只有整页级兜底。
- YSG YOLO26 2.0：上游把它与 DBNet 的结果合并；我们还是 1.2，且二选一。
- Hy-MT3 1.8B：结构与主要配置同 Hy-MT2，现成 ONNX 面向 WebGPU，手机 CPU 版需另行导出。
- OpenCV 换 opencv-mobile：arm64 上所需函数最小链接后压缩约 0.85 MB，现在是 9.3 MB；还没在应用里试过。
