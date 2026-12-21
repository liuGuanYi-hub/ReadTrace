package com.example.readtrace.model

/**
 * 版本演进纪要数据模型 (Changelog Version Record)
 */
data class ChangelogVersion(
    val versionName: String,
    val releaseDate: String,
    val isLatest: Boolean = false,
    val tagTitle: String,
    val highlights: List<String>,
)

object ChangelogRepository {

    val versionHistory: List<ChangelogVersion> = listOf(
        ChangelogVersion(
            versionName = "v1.0.15",
            releaseDate = "2026-12-21",
            isLatest = true,
            tagTitle = "iOS 柔雾蓝轻盈视觉焕新",
            highlights = listOf(
                "全局色板升级为 iOS 柔雾蓝：日间采用纯净系统灰白（#F2F2F7）与无框纯白卡片，夜间升级为 OLED 纯黑（#000000）与深灰阶梯",
                "轻盈去壳交互：主操作按钮升级为 App Store 式柔雾浅蓝底配高对比蓝字，移除压顶实心重色块与多余描边胶囊",
                "藏库与详情页排版精修：藏库新增圆型浅雾「＋」与纯文字短下划线媒介栏；展馆、藏库、详情与我的页全面清除双重内边距",
                "环境光感收敛与孤岛页统一：减弱浑浊极光与胶片噪点透明度，统一 WebDAV 配置、自定义开关、预览弹窗与策展卡夜间色，独立暗色海报保留高对比白字",
                "沉淀 DESIGN.md 设计规范基准，便于后续界面保持一致视觉语言",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.13",
            releaseDate = "2026-09-13",
            isLatest = false,
            tagTitle = "🩺 崩溃黑匣子与工程质量门禁收官 (T3)",
            highlights = listOf(
                "🩺 崩溃黑匣子上线：全局未捕获异常自动落盘，仅在「关于阅痕」长按版本徽标即可一键导出诊断日志",
                "🧪 数据库迁移全链路回归门禁：v6~v16 迁移守卫纳入 CI 自动测试，外部导入条目永不被误删误改",
                "🚦 Lint 静态检查接入 CI 门禁：存量告警登记豁免，新增代码零告警把关",
                "📦 仓库治理收官：封面原图存档移出版本控制，仓库瘦身 36MB+",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.12",
            releaseDate = "2026-09-09",
            isLatest = false,
            tagTitle = "🚀 精选热门榜单货架与极速建库轻量化系统 (P39)",
            highlights = listOf(
                "🔥 精选离线热门榜单货架：内置豆瓣 Top250 书影、Steam Top100、Bangumi 当季新番、滚石 500 经典专辑，一键点选即看",
                "🤫 批量勾选静音化与触觉手势打分：批量选卡彻底剔除马达震动，全选/全清底栏；5 星 10 分制机械棘轮微颤手势打分组件",
                "🔮 美学情绪胶囊与心智雷达动态联动：书影剧游音五大媒介高频情绪胶囊，点击即时注入并反向推算六维心智雷达",
                "⚡ 一键极速建库与进度沉淀闭环：双阶段流式建库弹窗、四宫格成果面板、一键直达藏库与继续探索闭环",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.8",
            releaseDate = "2026-09-04",
            isLatest = false,
            tagTitle = "📤 全量存档一次导入与账号数据主权 (Sovereign Backup)",
            highlights = listOf(
                "📦 全量存档合并包：219 部作品连同角色谱/语录/章节大纲合成一个 JSON，「一个账号 = 一个 JSON」一次导入全部恢复",
                "🎨 富内容 JSON 应用内本地导入：缺失作品自动建库（媒介按条目标记/文件名推断，支持动漫/书籍/游戏/影视/音乐），全程幂等不覆盖已有内容",
                "🗑️ 清空账号数据：打字验证「我确定删除账号数据」二次确认，物理清空全部作品与笔记/打卡/角色谱/大纲/心智模型等关联维度，方便从零重导",
                "🌐 219 部预设作品富内容全量补全：角色谱、语录、章节大纲 100% 覆盖，随 APK assets 自动生效",
                "🧪 9 个设备端测试全绿：合并包 219/219 全量匹配、幂等性、自动建库、清空后重导闭环均实测通过",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.7",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "📦 APK 减重与安装精简 (Slim Release)",
            highlights = listOf(
                "⚖️ 移除 ISBN 扫码功能（ML Kit + CameraX）与相机权限，APK 由 44.5MB 减半至 20.9MB，安装更轻盈",
                "🏛️ 主页分页化重塑：首屏独尊清爽记录台，探索内容下沉第二页，我的最爱心选展厅横滑带入住主页",
                "🎨 导入书单弹窗统一玻璃拟态风格，回收站与主页滚动条静默收敛",
                "🧪 新增扫描能力移除后全链路回归冒烟通过，无崩溃无异常",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.6",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "🏛️ 主页分页化重塑 (P35 Phase 1)",
            highlights = listOf(
                "🎯 首屏独尊：清爽记录台占满整屏居中呈现，Hero 随想整段移除，其余内容滚动至第二页",
                "⭐ 我的最爱心选展厅：横滑金色 NO.x 角标封面带入住主页第二页，无封面自动占位降级",
                "📜 导入书单弹窗统一玻璃容器风格：行式选项渐入 + 弹性触感 + 金色胶囊按钮",
                "🪄 首页与回收站滚动条静默隐藏，滚动区域视觉更纯净",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.5",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "🛡️ P20 缺陷清零、性能纵深与全维体验演进 (Grand Release)",
            highlights = listOf(
                "🛡️ 8大缺陷证据级清零：彻底修复径向环定位错位、文化年轮动画、真实 WebDAV 引擎串联、返回键避让及长图位图保护",
                "⚡ ISBN 连续批量扫码：CameraX 手电筒补光常开、双指 1x~5x 变焦缩放与防抖连扫闭环",
                "📋 智能剪贴板 Host 媒介判别：按 URL 域名自动精准识别电影/音乐/图书/游戏并匹配想看/想读/想听落库",
                "🎧 伴读钟白噪音与沉浸打卡：纯 PCM 内存实时合成 4 类无缝循环白噪音，伴读退出自动沉淀专注会话",
                "☁️ WebDAV 每日静默自动同步：启动时智能增量校验，守护跨端数据主权",
                "🔍 速记弹窗拼音优先置顶：输入拼音首字母秒搜本地藏品库并高亮置顶，无需网络请求即刻唤起",
                "🏆 年度年鉴自由选年：历年年鉴自由切换，专注月度分布改由实际分钟数精准聚合",
                "🚀 全链路性能纵深治理：概念网与年鉴统计全量后台异步化，长图导出内存安全保护，消除 N+1 查询",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.4",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "🚀 极简心流与精神重逢 (Super Epoch)",
            highlights = listOf(
                "⚡ 3秒极速速记：主页「+」直弹半屏速记，边搜边选自动补齐元数据，点状态键即入库",
                "📋 智能剪贴板嗅探：复制书名或豆瓣/Bangumi 链接切回 App，一键 0 误差收录〔已下线〕",
                "✍️ 一句话速记分词：「读完 三体 9分 #科幻」自动结构化入库，含 ISBN 扫码录入〔扫码已下线〕",
                "🕯️ 那年今日时光回溯：历史同日的完读记忆以羊皮纸便签静谧唤醒",
                "🌌 双链概念网：长评中书写 [[概念]]，跨媒介共鸣一触即达",
                "🛡️ WebDAV 数据主权同步：坚果云/NAS 双向增量合并，备份引擎升级收录 6 大高阶资产",
                "🏆 策展人年度精神年鉴：六页美术馆级画册 + 文化年轮图谱，一键导出印刷级长图",
                "🎛️ 长按径向快捷环与全屏边缘侧滑返回，OLED 曜石真黑熄屏模式上线〔熄屏模式已下线〕",
                "🧪 思想炼金碰撞机与 432/528Hz 宇宙引力琴：跨媒介哲学对话即刻生成",
                "🌐 2.5D visionOS 空间标本盒展厅，与经典 3D 展厅双模共存〔两种展厅均已下线〕",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.3",
            releaseDate = "2026-09-01",
            isLatest = false,
            tagTitle = "🌌 顶级开源交互与底层加固 (Epic Milestone)",
            highlights = listOf(
                "🎨 封面 Palette 自适应极光漫射：根据作品封面色彩动态生成高斯漫射流体背景，沉浸感倍增",
                "🎛️ 列表项手势速滑操作：向右轻滑快捷标记在读，向左轻滑快速移入回收站，伴随轻微触感震动",
                "🌱 4秒撤销微胶囊：操作即时生效并提供 4 秒底部倒计时撤销，彻底消灭烦人的二次确认弹窗",
                "🔍 拼音首字母模糊秒搜：支持输入「st」秒搜《三体》，「nsy」命中《女神异闻录5》",
                "👑 黄金星轨 App 官方图标与深空哲人头像全分辨率切图部署上线",
                "🛡️ SQLite 单例防误关生命周期保护与 6 张子表单事务级联物理删除彻底加固",
                "📜 全景版本演进纪要与 What\'s New 升级探索微视窗上线",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.2",
            releaseDate = "2026-08-25",
            isLatest = false,
            tagTitle = "🏛️ 策展人通行证与成就体系",
            highlights = listOf(
                "🌌 策展人 3D 通行证卡片与成就徽章体系",
                "📻 磁带黑胶双模声学工坊与 432Hz 宇宙引力律动",
                "📊 精神维度拓扑雷达与六维心智模型深度交互",
                "☁️ 端到端 WebDAV 云端备份与数据安全加密",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.1",
            releaseDate = "2026-08-10",
            isLatest = false,
            tagTitle = "✨ 泛媒介统一归藏与多维时空画卷",
            highlights = listOf(
                "🎬 书籍/番剧/电影/游戏/音乐五大媒介全链路打通",
                "📜 流体时光画卷 MediaTimeline 深度长图导出",
                "🎴 3D 陀螺仪视差画廊与实体藏书票 Ex-Libris 工坊〔视差画廊已下线〕",
                "⚡ 首页骨架屏瞬时唤醒与 60FPS 流体动效升级",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.0",
            releaseDate = "2026-06-01",
            isLatest = false,
            tagTitle = "🌱 阅痕 ReadTrace 最初启航",
            highlights = listOf(
                "📖 本地作品记录、星级评分与富文本读书笔记",
                "🏷️ 自定义标签多维筛选与年度阅读统计",
                "🔐 纯本地离线 SQLite 数据库存储，零隐私泄露"
            )
        )
    )
}