# 章节“已读”口径（2026-12）

起因是 issue #788：读完第 298 章、刚打开第 299 章（共 299 章）时，详情页写 `299/299`，收藏页的百分比角标却是 99%，
“未读章数”排序又把它排成全部读完。原因是同一个“已读”在几处用了不同的判定。

## 现行口径

**一章在读到末页时才算读完。** 正在读的那一章不算已读，计入未读。

| 位置 | 实现 | 说明 |
|---|---|---|
| 详情页章节文案 `298/299` | `chapterReadProgress`（`core-domain` 的 `history/domain/ChapterReadState.kt`），经 `HistoryInfo.readProgress` | 只显示读完的章数 |
| 章数角标“已读 N / -N” | `ReadingProgress.chapters`/`chaptersLeft`（`core-domain`） | `floor(总章数 × percent + 0.0001)`；剩余 = 总数 − 已读 |
| “未读章数”排序、`unread_chapter_count` | `core-db` 的 `UnreadChapterCountSql.kt`，收藏与历史读模型共用 | 当前章之后的章数，加上当前章未读到末页时的 1 |
| 追踪的新章节数 | `TrackingRepository.updateReadChapter` | 判定相同：`percent × 章数 + 0.0001 ≥ 序号 + 1` |

四处的末页判定是同一条，容差 `0.0001` 用来避免浮点误差把“读到章末”判成“差一点”
（阅读器存的是 `perChapter × index + perChapter × pagePercent`，不精确等于 `(index + 1) / count`）。

百分比角标、进度条、`history.percent` 本身不变，它们是连续值。

## 回看旧章

历史只记录最后打开的章（`chapter_id`），读得最远的章在 `furthest_chapter_id`。回看旧章后，最远章是读完了还是只读了一半，
历史里没有记录。因此：最远章**之前**的章按已读，最远章本身只按“打开过”处理，**不算读完**，它和它之后的章都计入未读。
代价是回看的作品未读数会比原来多 1。

章节列表里的“已读”标记（`ChaptersMapper.kt`）仍是“打开即算已读”，保留到最远章；它是列表上的视觉标记，不参与计数，
与上面的计数口径有意不同。

## 视频

视频的整体进度公式与漫画同形：`(集序号 + 本集进度) / 总集数`。Android 保存历史时，播到时长的某一比例（`videoEpisodeProgress`，
`core-domain`；播放设置里可在 70%–100% 间调节，默认 90%）或触发播放结束事件，本集进度记为 1.0，看到片尾退出即算看完；上表几处与追踪因此无需单独放宽。
实际播放位置另存在 `history.scroll`（0–10000），按历史续播时优先用它，不受上述进位影响。疑似广告的超短 Cloudstream 流不进位。
改动前停在阈值以上的旧记录要再播放一次才会更新。桌面端与 iOS 的视频进度尚未采用这条规则。

## 已知限制

- SQL 里“当前章序号”用“不晚于当前章的章数”近似，章号重复（同一话有多个版本）时序号会偏大，可能把没读完的章判成读完。
- 详情页文案不再显示“正在读的章”。位置信息由“继续阅读”按钮、进度条和章节列表的当前章标记承担。曾试过 `298+1/299` 的写法，
  因为没有其他产品使用、容易被读成“新增 1 章”而放弃。
- 桌面端与 iOS 共用 `core-domain`/`core-db` 的数值，但它们各自的详情页文案没有改，仍按各自的实现显示。

## 与 Kotatsu-Redo 的差异

Kotatsu-Redo 是平行 fork，不是上游。其口径为：详情页文案是所在章的位置（`currentChapter + 1`，与改动前的 Kototoro 相同）；
`ReadingProgress.chapters` 是 `(总章数 × percent).toInt()`（无容差），`chaptersLeft` 是 `(总章数 × (1 − percent)).toInt()`
（对剩余量取整，与已读数不互补）；没有“未读章数”排序，只有按百分比升降序的 `PROGRESS`/`UNREAD` 与 `NEW_CHAPTERS`。
合并 Redo 的改动时，`ReadingProgress.kt`、详情页文案和未读数 SQL 需要保留 Kototoro 的版本。

## 测试

- `ChapterReadProgressTest`、`ReadingProgressTest`（`:core-domain:jvmTest`）：覆盖章末浮点误差、刚打开最后一章。
- `MangaDatabaseDaoSmokeTest`（`:core-db:jvmTest`）：覆盖回看、在读、读完、最后一章刚打开。
