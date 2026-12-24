# 整块 OCR 与 CharSpot 接入交接（2026-12-24）

分支 `feat/charspot-block-ocr`，基于 `devel` 的 `1890aa868`。

**现状：只有这份文档，还没有任何实现代码，也没有跑过对比。** 原开发机磁盘不足，转到 Linux 上继续。
下文“代码事实”读自当前源码；“外部数据”来自模型作者或公开榜单，未在本项目复现；“建议”尚未验证。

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
  - `base/vocab.json`，62,244 字节；SHA-256 还没算，接入时补上（与仓库根目录的 `vocab.json` 内容相同）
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

## 验证命令

```bash
./gradlew :app:compileDebugKotlin
./gradlew :app:testDebugUnitTest --tests "org.skepsun.kototoro.reader.translate.domain.*" --no-daemon
```

`local.properties` 不在仓库里，新机器要自己配置 SDK 路径；国内网络按 `CLAUDE.md` 加代理参数。

## 这个分支之外的后续项

- **Gemini 默认模型已过停用日期**：`GeminiEndToEndTranslator.kt` 与 `TranslationApiProviderCatalog.kt` 默认
  `gemini-2.0-flash`，[官方停用日期](https://ai.google.dev/gemini-api/docs/deprecations)是 2026-06-01。应单独尽快修。
- Hayai v2.7：支持日中韩英，整块流程验证后再接。现成的 ONNX 仓库没写许可，应从 Apache-2.0 原权重
  （`JustANormalTinkerer/hayai-ocr-v2.7-supernova`）自行导出。
- 逐行备用识别：manga-translator-ui 只对主模型没识别好的行再跑备用模型（日漫推荐 `48px + mocr`）；我们只有整页级兜底。
- YSG YOLO26 2.0：上游把它与 DBNet 的结果合并；我们还是 1.2，且二选一。
- Hy-MT3 1.8B：结构与主要配置同 Hy-MT2，现成 ONNX 面向 WebGPU，手机 CPU 版需另行导出。
- OpenCV 换 opencv-mobile：arm64 上所需函数最小链接后压缩约 0.85 MB，现在是 9.3 MB；还没在应用里试过。
