# 阅痕 Android 个人记录与体验改版实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 保护历史记录，移除播放器，统一年度统计，改善收藏、回顾和纪念体验。

**Architecture:** 沿用现有 Activity、Fragment、自绘 View 与 SQLite。数据筛选、导出分页和印章判定独立测试；预览与导出共用同一批作品和统计结果。

**Tech Stack:** Kotlin、Android XML、Canvas、SQLite、Gradle、JUnit、Robolectric、Android 设备测试。

**Spec:** [v1.0.23 核查记录与两轮决策](../../阅痕-v1.0.23-体验核查记录.md) · 基线 c6f8fce · 2027-01-01 · 计划已编写，功能未实施。

## Global Constraints

- 不删除已有音乐、音轨文件和用户记录，不猜测个人评分或历史日期。不读取真实凭据，不用个人数据库做破坏性测试。
- 保留展馆首屏留白与下滑展开、画廊大封面、藏书票和电影票根。所有新界面跟随明暗主题。新增导入不得代填个人评价。
- P0 按 1 → 2 → 3 顺序交付。P1 的 4、5、6 可独立开始，年度回顾优先；8 复用 4。10 接 6，11 接 3，13 接 12。14 单独真机验收。
- 原反馈与任务对应关系为 ①4、②5、③6/10、④9、⑤14、⑥11、⑦7、⑧1–3/11、⑨10、⑩9、⑪12–13、⑫8/11。
- 每项先写下列用例，运行到预期断言失败，再做最小修改并复跑。只在相应验证通过后勾选。记录命令、测试数、截图或产物、遗留风险；提交前只暂存本任务文件，中文提交。未经确认不改数据库结构或执行发布。

## Review Focus

1. 升级时相同标题和低分不得触发预置覆盖，见 1。
2. 旧账号请求晚到不得串号，见 5。
3. 快速切年或切筛选不得混入上次数据，见 4、6。
4. 单行超过页高时仍能结束分页且不漏作品，见 10。
5. 重置后旧同步不得恢复已重置的印章，见 13。

## 执行与证据

下列命令从仓库根目录执行。测试类路径相对 app/src/test/java/com/example/readtrace/，新增类和函数为计划名称。每项第一步和第三步用同一测试过滤器；界面交互另用隔离设备实测。D 盘纯英文临时路径用于规避已遇到的类加载问题。

```powershell
$env:TEMP = (New-Item -ItemType Directory -Force D:/gradle-home/readtrace-plan-tmp).FullName
$env:TMP = $env:TEMP
$env:ANDROID_USER_HOME = "$env:TEMP\android"
# 单项示例，替换为各任务测试类名
.\gradlew.bat "-Djava.io.tmpdir=$env:TEMP" --offline :app:prepareUnitTestAsciiConfig --rerun :app:testDebugUnitTest --tests "*PresetSeedIdempotencyTest"
# 集成回归
.\gradlew.bat "-Djava.io.tmpdir=$env:TEMP" --offline :app:testDebugUnitTest :app:assembleDebug
# 仅连接隔离测试设备时运行
.\gradlew.bat "-Djava.io.tmpdir=$env:TEMP" --offline :app:connectedDebugAndroidTest
```

原有 35 项为改版前部分基线。移除播放测试后按实际套件重新计数。真机、原尺寸图片与 PDF 不得以编译通过替代。

---

### Task 1: P0 保护已有作品与用户评价

**文件** `app/src/main/java/com/example/readtrace/data/PresetSeedManager.kt`、`app/src/main/java/com/example/readtrace/data/dao/BookDao.kt`、`app/src/main/java/com/example/readtrace/util/BackupHelper.kt`、`app/src/main/java/com/example/readtrace/sync/CloudSyncModels.kt`

**测试** `data/PresetSeedIdempotencyTest.kt`（缺少时新建）

- [ ] 写用例。旧库预置版本为 14、上一个版本及当前版本，含同名异作者、跨媒介、空分、5.5、6.0、7.3、个人长短评和回收站作品。强制走版本变化分支，不能仅重复开库。
- [ ] 运行 `--tests "*PresetSeedIdempotencyTest"`，确认失败来自目标行为。
- [ ] 实施。区分新建种子与已有行，禁止仅凭标题认领用户作品。已存在记录不改状态、日期、标签、评分、评语和音轨。隔离旧版随机改分路径，不依据现值反推旧分。
- [ ] 复跑同组测试并核验。复跑 BackupRoundTripJvmTest、CloudSyncModelsTest 与设备 DatabaseMigratorGuardTest。升级前后逐 ID 对照，恢复换 ID 时校验作品与子记录映射，旧备份缺字段也应可读。
- [ ] 核对差异和证据后提交「修复：保护预置更新前的个人记录」。

### Task 2: P0 将歌单入藏迁出唱机

**文件** `app/src/main/java/com/example/readtrace/ui/player/CloudPlaylistImportHelper.kt`、`app/src/main/java/com/example/readtrace/util/NeteasePreviewHelper.kt`、`app/src/main/java/com/example/readtrace/data/PresetSeedManager.kt`、`app/src/main/java/com/example/readtrace/MediaHubActivity.kt`、`app/src/main/java/com/example/readtrace/data/dao/BookDao.kt`

**新增** `app/src/main/java/com/example/readtrace/util/MusicCatalogClient.kt`、`app/src/main/java/com/example/readtrace/ui/music/MusicImport.kt`

**测试** `ui/music/MusicImportTest.kt`（缺少时新建）

**拟定接口** MusicImport.prepare(tracks: List<MusicTrack>, existingIds: Set<String>, finished: Boolean): List<Book>。MusicTrack 仅含来源 ID、名称、作者和封面。

- [ ] 写用例。同批重复、空标题、已入藏、回收站、同名不同 ID、未绑定及超时。仅新增唯一有效曲目，空评分，默认想听；勾选听完也不虚构完成日。
- [ ] 运行 `--tests "*MusicImportTest"`，确认失败来自目标行为。
- [ ] 实施。提取账号绑定、歌单列表、曲目及封面查询。使用 BookDao.findExistingSourceIds 与批内来源 ID 去重。在空音乐库也能导入，完成后只刷新列表、告知新增和跳过数。检查其他媒介新增导入，外部评分只入 remoteRating。
- [ ] 复跑同组测试并核验。用伪服务断言未请求歌词或流地址；离页及旋转时不会重复写入、自动播放或弹出过期提示。补封面调用改走元数据接口。
- [ ] 核对差异和证据后提交「重构：独立音乐元数据与收藏导入」。

### Task 3: P0 彻底移除播放链路

**文件** `app/src/main/java/com/example/readtrace/VinylCassettePlayerActivity.kt`、`app/src/main/java/com/example/readtrace/util/VinylNowPlayingFloat.kt`、`app/src/main/java/com/example/readtrace/ReadTraceApplication.kt`、`app/src/main/java/com/example/readtrace/BookDetailActivity.kt`、`app/src/main/java/com/example/readtrace/MediaHubActivity.kt`、`app/src/main/java/com/example/readtrace/ui/fragment/HubFragment.kt`、`app/src/main/java/com/example/readtrace/ui/fragment/MemoirFragment.kt`、`app/src/main/AndroidManifest.xml`、`app/src/main/res/layout/activity_vinyl_cassette_player.xml`、`app/src/main/res/xml/network_security_config.xml`、`app/src/main/res/values/strings.xml`、`app/src/main/res/layout/layout_dialog_about.xml`

**测试** `ui/music/MusicEntryTest.kt`（缺少时新建）

- [ ] 写用例。从展馆、工坊、音乐专区、单曲详情进入空库及非空库。断言没有播放器组件、进度、播放入口和悬浮条，单曲始终保留原作品上下文。
- [ ] 运行 `--tests "*MusicEntryTest"`，确认失败来自目标行为。
- [ ] 实施。依赖任务 2。移除播放页面、清单注册、全局挂载、队列、本地播放、歌词、音频焦点、定时、试听请求与专属资源。逐个核对 ui/player 和试听辅助类残余调用，确认无共用后清理酷狗明文例外。移除旧 CloudTrackPlaybackHelperTest 的播放断言，更新 README.md、隐私与关于页。
- [ ] 复跑同组测试并核验。编译 APK，检索 VinylCassettePlayerActivity、VinylNowPlayingFloat、fetchPlayablePreview 和播放专用域名，运行时代码零残留。跨页无旧提示，票根、印章等共用音效仍工作。复验任务 1，保留 AudioTrackItem、原表、文件、同步及备份。
- [ ] 核对差异和证据后提交「重构：移除播放器并保留音乐痕迹」。

### Task 4: P1 年度统计与主题

**文件** `app/src/main/java/com/example/readtrace/AnnualChronicleStudioActivity.kt`、`app/src/main/java/com/example/readtrace/data/dao/MindprintDao.kt`、`app/src/main/java/com/example/readtrace/data/BookDatabaseHelper.kt`、`app/src/main/res/drawable/bg_chronicle_page.xml`、`app/src/main/res/layout/activity_annual_chronicle.xml`

**新增** `app/src/main/java/com/example/readtrace/data/AnnualSnapshot.kt`

**测试** `data/AnnualSnapshotTest.kt`（缺少时新建）

**拟定接口** AnnualSnapshot.build(year: Int, books: List<Book>, profiles: Map<Long, BookMindprint>): AnnualSnapshot，提供完成作品、标签及画像样本；笔记与专注独立汇入页面。

- [ ] 写用例。2026 入藏、2027 完成两部，仅一部有真实档案。2027 新增 0、完成 2、画像样本 1。另测空年、仅有笔记、删作、完成日期缺失、跨年快速切换。
- [ ] 运行 `--tests "*AnnualSnapshotTest"`，确认失败来自目标行为。
- [ ] 实施。按所选年份一次构建快照。标签只取当年完成作品，保留年份标签等既有排除规则。笔记、专注、收录各按自己的时间；缺档不补默认值。预览、分享、PNG、PDF 使用同一快照，过期结果丢弃。
- [ ] 复跑同组测试并核验。对照明暗主题截图与实际 PNG、PDF，逐项检查文字、轴线、图例、雷达及无样本空态。换年后不得显示先前样本。
- [ ] 核对差异和证据后提交「修复：统一年度回顾的统计范围与主题」。

### Task 5: P1 头像来源与同步

**文件** `app/src/main/java/com/example/readtrace/auth/CuratorAvatarManager.kt`、`app/src/main/java/com/example/readtrace/auth/CloudAuthManager.kt`、`app/src/main/java/com/example/readtrace/community/model/CommunityExhibition.kt`、`app/src/main/java/com/example/readtrace/community/repository/CommunityRepository.kt`、`app/src/main/java/com/example/readtrace/community/ui/PublishExhibitionActivity.kt`、`app/src/main/java/com/example/readtrace/util/PresetCuratorAvatarHelper.kt`、`app/src/main/java/com/example/readtrace/sync/CloudSyncModels.kt`

**新增** `app/src/main/java/com/example/readtrace/community/model/AvatarPolicy.kt`

**测试** `community/AvatarPolicyTest.kt`（缺少时新建）

- [ ] 写用例。同昵称不同号、历史 user- 前缀、主动选择默认图、未同步照片、旧请求晚到、远端缺图。记录匿名版本、来源及缓存命中，先复现并区分显示差异和写入。
- [ ] 运行 `--tests "*AvatarPolicyTest"`，确认失败来自目标行为。
- [ ] 实施。新展台保存可验证的归属与跟随或独立署名选择。不可确认的旧展台沿用快照，不批量认领。统一广场、精选及详情解析。仅本机照片不公开；按复现证据修复跨账号回调、清理或缓存问题。
- [ ] 复跑同组测试并核验。复跑 CommunityRemoteMergeTest、CuratorAvatarManagerTest、CloudSyncModelsTest。双账号切换、离线重启、强刷及再次登录后核对署名与账号头像，旧载荷可往返。
- [ ] 核对差异和证据后提交「修复：区分公开头像与展台独立署名」。

### Task 6: P1 长卷封面与预览

**文件** `app/src/main/java/com/example/readtrace/widget/LibraryScrollView.kt`、`app/src/main/java/com/example/readtrace/LibraryScrollPreviewActivity.kt`、`app/src/main/java/com/example/readtrace/ui/fragment/LibraryCardBinder.kt`

**新增** `app/src/main/java/com/example/readtrace/widget/VisibleCoverStore.kt`

**测试** `widget/VisibleCoverStoreTest.kt`（缺少时新建）

- [ ] 写用例。缓存仅容两张，依次载入三张并回滚；另测慢图、坏地址、复用 URL、切换筛选、160 和 161 部边界。
- [ ] 运行 `--tests "*VisibleCoverStoreTest"`，确认失败来自目标行为。
- [ ] 实施。先追踪请求、解码、淘汰、绘制和回调代次。确认淘汰后对可见区域补载、合并重复请求，失败可重试，离页取消。默认双列，允许单列放大与手选三列。
- [ ] 复跑同组测试并核验。模拟器停留及首尾往返录屏，对照藏库相同作品 ID。成功图不持续退回灰格，失败图可恢复，不无限重试。
- [ ] 核对差异和证据后提交「修复：稳定长卷封面与预览密度」。

### Task 7: P1 护照与游戏卡带

**文件** `app/src/main/java/com/example/readtrace/CulturalPassportActivity.kt`、`app/src/main/java/com/example/readtrace/MediaHubActivity.kt`、`app/src/main/res/layout/dialog_book_hologram_peek.xml`、`app/src/main/java/com/example/readtrace/GameCartridgePosterActivity.kt`、`app/src/main/java/com/example/readtrace/widget/GameCartridgeCanvasRenderer.kt`、`app/src/main/java/com/example/readtrace/model/BookMindprint.kt`

**新增** `app/src/main/java/com/example/readtrace/ui/detail/WorkPeekBinder.kt`

**测试** `ui/detail/WorkPeekBinderTest.kt`（缺少时新建）

- [ ] 写用例。两入口分别测 0、1、多条专注记录，未评分、作品 7.3 与排除难度后的五项均分 7.5，无真实档案。
- [ ] 运行 `--tests "*WorkPeekBinderTest"`，确认失败来自目标行为。
- [ ] 实施。共用弹窗绑定，统一十分制，标题、个人记录、最近打卡优先。无记录显示空态，雷达可展开；金句海报进入对应作品。卡带背面优先通关与感想，雷达可隐藏，注明五项均分，不改历史分。
- [ ] 复跑同组测试并核验。复跑 GameCartridgePosterTest；检查真机小字及原比例导出。未通关作品不计入通关数，缺档不出现默认雷达。
- [ ] 核对差异和证据后提交「修复：统一作品护照和卡带的个人记录展示」。

### Task 8: P1 广场刷新与个人档案

**文件** `app/src/main/java/com/example/readtrace/community/ui/CommunityFragment.kt`、`app/src/main/java/com/example/readtrace/community/repository/CommunityRepository.kt`、`app/src/main/java/com/example/readtrace/util/ContentRepoClient.kt`、`app/src/main/java/com/example/readtrace/ui/fragment/ProfileFragment.kt`、`app/src/main/java/com/example/readtrace/data/dao/MindprintDao.kt`、`app/src/main/res/layout/fragment_profile.xml`

**测试** `community/RefreshAndProfileTest.kt`（缺少时新建）

- [ ] 写用例。新内容、无变化、断网有缓存、断网无缓存、连点和离页。三部完成仅一部建档，另有一部未完成已建档，应显示总数 2、完成样本 1。
- [ ] 运行 `--tests "*RefreshAndProfileTest"`，确认失败来自目标行为。
- [ ] 实施。传递明确刷新结果，加载时防重入，失败展示缓存来源或重试。数字打开实际建档列表，雷达解释维度、时间范围和样本量。历年画像标明累计，年度画像复用任务 4。
- [ ] 复跑同组测试并核验。逐项检查按钮恢复、过期提示、零样本与列表数量。回归广场拉取和账号同步互不误报。
- [ ] 核对差异和证据后提交「修复：明确刷新结果与心智样本范围」。

### Task 9: P2 藏库与画廊操作

**文件** `app/src/main/java/com/example/readtrace/ui/fragment/LibraryFragment.kt`、`app/src/main/java/com/example/readtrace/ui/fragment/LibraryCardBinder.kt`、`app/src/main/res/layout/fragment_library.xml`、`app/src/main/res/drawable/bg_fab_back_to_top.xml`、`app/src/main/java/com/example/readtrace/CoverGalleryActivity.kt`、`app/src/main/res/layout/activity_cover_gallery.xml`、`app/src/main/res/layout/item_cover_gallery_card.xml`

**测试** `ui/LibraryGalleryNavigationTest.kt`（缺少时新建）

- [ ] 写用例。单部、空库、分页、长标题、大字号、类别切换、连续随机和返回定位。先记录连点实际行为，不预设存在停止故障。
- [ ] 运行 `--tests "*LibraryGalleryNavigationTest"`，确认失败来自目标行为。
- [ ] 实施。回顶在工具区留位，保持当前分页；长标题可展开或看完整详情。画廊保留大封面和留白，增加滑动与随机跳转提示、位置、长列表跳转和可读金句。
- [ ] 复跑同组测试并核验。小屏和大字号检查最后一排封面无遮挡，随机移动与触摸无冲突，返回时按作品 ID 定位。
- [ ] 核对差异和证据后提交「优化：改善藏库回顶与画廊定位」。

### Task 10: P2 个人编年与高清分段

**文件** `app/src/main/java/com/example/readtrace/MediaTimelineScrollActivity.kt`、`app/src/main/java/com/example/readtrace/widget/MediaTimelineScrollView.kt`、`app/src/main/java/com/example/readtrace/LibraryScrollPreviewActivity.kt`、`app/src/main/java/com/example/readtrace/widget/LibraryScrollView.kt`

**新增** `app/src/main/java/com/example/readtrace/widget/ScrollPagePlanner.kt`

**测试** `widget/ScrollPagePlannerTest.kt`（缺少时新建）

**拟定接口** ScrollPagePlanner.split(rowHeights: List<Int>, usableHeight: Int): List<IntRange>，返回连续行区间；页眉页脚先扣除。

- [ ] 写用例。《1984》无日期、发行年标签冲突、跨年、同年多作、愿望单、超高单卡、8192 像素上下边界及缺图。核对各段 ID 顺序与数量。
- [ ] 运行 `--tests "*ScrollPagePlannerTest"`，确认失败来自目标行为。
- [ ] 实施。完成年优先再取开始年，愿望单及无年份单列且不影响跨度。按年跳转，逐件大封面下放个人文字。两种长卷默认分段，按完整行或作品切分，超高单卡单独适配。保留完整总览，编年可按年导出。
- [ ] 复跑同组测试并核验。逐段等待封面准备，缺图显示数量并提供重试或明确继续。生成带序号和总数的真实文件，核对像素、顺序、首尾、原比例预览与分享，无截断、重复、遗漏。
- [ ] 核对差异和证据后提交「功能：按个人年份编排并分段导出长卷」。

### Task 11: P2 工坊与静态音乐纪念品

**文件** `app/src/main/java/com/example/readtrace/ui/fragment/MemoirFragment.kt`、`app/src/main/res/layout/fragment_memoir.xml`、`app/src/main/AndroidManifest.xml`

**新增** `app/src/main/java/com/example/readtrace/widget/MusicKeepsakeView.kt`、`app/src/main/java/com/example/readtrace/MusicKeepsakeActivity.kt`

**测试** `widget/MusicKeepsakeTest.kt`（缺少时新建）

- [ ] 写用例。空库、无封面、长歌名、无日期或评分、选非首项、旧音乐记录。验证渲染仅依赖作品数据。
- [ ] 运行 `--tests "*MusicKeepsakeTest"`，确认失败来自目标行为。
- [ ] 实施。按单件纪念、作品档案、时间与收藏分组，以真实成品缩略图代替同构编号。选作品再创作。黑胶封套展示封面、歌手、真实日期、评分和听后感，可保存分享。
- [ ] 复跑同组测试并核验。核对所选作品与导出一致，无计时、取流和播放控件。复跑 PosterHeaderAndExLibrisTest，截图回归展馆首屏、下滑展开、藏书票及票根。
- [ ] 核对差异和证据后提交「功能：以纪念成品组织工坊并加入静态唱片」。

### Task 12: P2 里程碑与主题组合

**文件** `app/src/main/java/com/example/readtrace/BadgesActivity.kt`、`app/src/main/java/com/example/readtrace/model/MilestoneBadge.kt`、`app/src/main/java/com/example/readtrace/util/MilestoneBadgeHelper.kt`、`app/src/main/java/com/example/readtrace/data/StatsQueries.kt`、`app/src/main/res/layout/activity_badges.xml`、`app/src/main/res/layout/item_badge_card.xml`

**新增** `app/src/main/java/com/example/readtrace/util/ThemeBadgeRules.kt`

**测试** `util/ThemeBadgeRulesTest.kt`（缺少时新建）

**拟定接口** ThemeBadgeRules.evaluate(books: List<Book>): List<BadgeProgress>，进度含稳定规则 ID、匹配原作与关联作品、剩余条件及可证实达成日。

- [ ] 写用例。同一原作两种译名只算一次，同名异作者不合并；只有收藏不达成，历史完成可达成。四部都出自一个作者不满足双作者规则。
- [ ] 运行 `--tests "*ThemeBadgeRulesTest"`，确认失败来自目标行为。
- [ ] 实施。保留旧印章身份，区分读书与跨媒介计数。精选清单按原作 ID、媒介、作者、认可译名或来源 ID 判定，模糊项不自动计入。印章详情列已完成、剩余条件与关联作品。
- [ ] 复跑同组测试并核验。首批候选用物哀 3 部、加缪与萨特合计 4 部且各至少 1 部、阿加莎与东野同样规则做样例。逐项审阅清单与称号，示例不直接当作最终文案。
- [ ] 核对差异和证据后提交「功能：加入按原作去重的主题印章」。

### Task 13: P2 永久印章与个人故事

**文件** `app/src/main/java/com/example/readtrace/model/MilestoneBadge.kt`、`app/src/main/java/com/example/readtrace/data/DatabaseSchema.kt`、`app/src/main/java/com/example/readtrace/data/migrator/DatabaseMigrator.kt`、`app/src/main/java/com/example/readtrace/util/BackupHelper.kt`、`app/src/main/java/com/example/readtrace/sync/CloudSyncModels.kt`、`app/src/main/java/com/example/readtrace/sync/CloudSyncEngine.kt`

**新增** `app/src/main/java/com/example/readtrace/data/dao/BadgeGrantDao.kt`

**测试** `data/BadgeGrantTest.kt`（缺少时新建）

- [ ] 写用例。历史缺日期、多设备同时达成、重复恢复、普通删除作品、主动重置、旧备份缺字段。历史解锁保留，重复合并只产生一枚。
- [ ] 运行 `--tests "*BadgeGrantTest"`，确认失败来自目标行为。
- [ ] 实施。消费任务 12 的 BadgeProgress。先审查持久化方案及现有同步协议；如需改表或服务端契约，先提交迁移和回滚方案确认。按资料归属与稳定印章 ID 去重，分开首次发现和有证据的达成时间。删除作品不保留已删正文，主动重置防旧同步复活。
- [ ] 复跑同组测试并核验。验证离线重启、备份恢复与跨端往返，缺日期显示历史达成。先做起止日期可证实的跨年之书和多篇记录，重读或改编关系缺证据时不推断。任务 12 与 13 一起发布。
- [ ] 核对差异和证据后提交「功能：保留获得时刻与个人故事印章」。

### Task 14: P3 展台纵深与关闭动效

**文件** `app/src/main/java/com/example/readtrace/community/ui/CommunityGalleryActivity.kt`、`app/src/main/java/com/example/readtrace/widget/DioramaBoxView.kt`、`app/src/main/java/com/example/readtrace/util/GyroscopeParallaxHelper.kt`、`app/src/main/res/layout/item_community_showcase_card.xml`

**测试** `widget/DioramaMotionTest.kt`（缺少时新建）

- [ ] 写用例。无传感器、关闭动效、滑动切卡、点击、离页再返回，记录既有各层位移与回正结果。
- [ ] 运行 `--tests "*DioramaMotionTest"`，确认失败来自目标行为。
- [ ] 实施。限定展台作用范围。远景轻移、中景衬纸与落影、主体书脊和页边、近景局部高光错速。限制倾角，手势优先；关闭时复位并停止姿态监听。
- [ ] 复跑同组测试并核验。真机验证倾斜、横滑、误触、回正和关闭后静态展示。共用容器的详情及金句页无回退。只有模拟器时真机项保持待验。
- [ ] 核对差异和证据后提交「优化：增强展台景深并支持关闭动效」。
