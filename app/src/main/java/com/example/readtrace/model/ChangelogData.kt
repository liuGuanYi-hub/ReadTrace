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
            versionName = "v1.0.23",
            releaseDate = "2026-12-31",
            isLatest = true,
            tagTitle = "三通道免限流更新、Bangumi 主搜索与一键联网补封面",
            highlights = listOf(
                "升级三通道免限流更新检测：镜像通道（单节点 404 不中止其余镜像）→ releases/latest/download/version.json 静态直链 → GitHub API 兜底，告别触发频率限制",
                "下载目录迁至私有 filesDir/updates 防止低存储设备上被系统缓存清理误删安装包，独立更新网络错误提示文案并在版本升级后首启自动清理旧包",
                "发现页搜索默认主源切换至 Bangumi 官方开放 API（覆盖书/影/番/游，解决豆瓣 403 与非热门游戏搜不到），新增 Open Library 外文书补全并修复预览详情按来源分派",
                "藏库新增「补封面」批量联网匹配入口（Bangumi → Open Library → Google Books，兼容云端自选封面键），发现页空态/预览及作品详情页新增豆瓣、Bangumi 与 Open Library 浏览器外跳",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.22",
            releaseDate = "2026-12-31",
            isLatest = false,
            tagTitle = "双通道应用内更新、SHA-256 校验与内容仓库节流修复",
            highlights = listOf(
                "上线双通道应用内更新：优先短超时拉取 readtrace-content/version.json（jsDelivr 四镜像 + raw，404 秒切），失败无缝回退 GitHub Releases API",
                "支持应用内流式下载、逐跳 302 白名单域校验、SHA-256 完整性核对与 FileProvider 系统安装器拉起（含未知应用安装权限引导与浏览器下载兜底）",
                "在「版本演进纪要」「关于阅痕」增加检查更新入口，「我的」页高亮提示新版，并接入隐私门控后的 24 小时静默检查与忽略指定版本",
                "修复 ContentRepoClient / DoubanClient / NeteaseClient / SteamClient 四处 currentTimeMillis().toInt() 溢出导致线程异常长眠的隐患并抽离统一 RequestPacer，CI 发版流程自动生成 version.json",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.21",
            releaseDate = "2026-12-29",
            isLatest = false,
            tagTitle = "复古像素与策展人插画头像、线上快照实测与测试修复",
            highlights = listOf(
                "上线 12 款主题联动复古像素头像全面替代单字默认头像，保留自定义上传照片最高优先级",
                "社区 7 位内置与远端策展人接入专属圆形插画头像，并统一展厅与留言头像优先级解析",
                "修复 Windows 中文路径下 Robolectric 无法加载应用资源包的问题，补齐全部 252 条单测回归",
                "完成线上 Render 快照详情实时对比（GET /sync/snapshots/{id}）实测闭环与 AI 安全代理状态探测，新增验收截图全面转用压缩 WebP 控仓体积",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.20",
            releaseDate = "2026-12-28",
            isLatest = false,
            tagTitle = "六套个性化大主题、快照对比与年度分享增强",
            highlights = listOf(
                "上线六套个性化大主题，统一联动圆角边框、个人档案卡与极光背景",
                "数据备份页新增云端快照详情对比（GET /sync/snapshots/{id}）、一键分享全库统计摘要与瞬态网络失败 3 秒自动重试",
                "年度只读分享页补齐精选高分作品书衣卡片栏与可随父链接一并撤销的作品详情直链（/s/{token}/work/{index}），状态文案统一中文化",
                "补齐 V5 自选封面路由冒烟防护校验与夜间模式/AI 代理弹窗实拍验收归档",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.19",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "无框画刊护照、清理地形图与登录预热",
            highlights = listOf(
                "作品护照重做为全出血无框画刊排版，适配日夜多套主题并去掉白边与逐卡彩框套娃，修复从游戏详情页打开时的初始 Tab 路由",
                "彻底移除 3D 情绪地形图页面、入口胶囊、HapticTickSlider 及冗余色值与 Lint 基线残留",
                "云端登录页进页静默预热 /health，右上角状态点实时反映唤醒中 / 在线 / 离线状态，补齐冷启动进度条与一键重试",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.18",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "自选本地封面跨端同步",
            highlights = listOf(
                "手机相册自选封面同步时自动压缩（≤480×720 / 256 KB）并按内容寻址上传云端（rtcover://）",
                "多端与 Web 工作台支持鉴权拉取并缓存自选封面，本机拉回同一封面保留原高清本地图",
                "服务端新增 V5 user_book_covers 表，严格按账号隔离并限制单账号配额（200 张 / 25 MB），注销时级联清理",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.17",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "高对比底部导航、防重复刷新与跨端封面补全",
            highlights = listOf(
                "底部导航栏升级为高对比实底胶囊，并拦截当前 Tab 的重复刷新",
                "Web 电脑端支持解析预置 covers/ 键到 CDN .webp（多镜像自动回退 + 文字封套兜底），右侧详情栏同步补齐封面展示",
                "服务端只读分享页同步支持 covers/ 相对键解析，避免预置作品分享仅显示纯文字封套",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.16",
            releaseDate = "2026-12-26",
            isLatest = false,
            tagTitle = "异步防ANR、隐私合规与工程瘦身",
            highlights = listOf(
                "四类海报导出全面异步防 ANR：作品护照（异步读库、限高 8192px）、游戏卡带、电影票根与藏书票均迁出主线程并独立渲染",
                "上架合规与隐私门控：移除存储读取权限改用系统照片选择器，新增首启隐私政策弹窗并拦截同意前的自动联网",
                "数据纯净与视觉精修：清洗预置数据 1,143 处角色印记、8 处地标前缀、1 处伴读会话及全部 rich_content Emoji，补全离线 WebP 封面并修正状态栏与雷达配色",
                "线程与可靠性收口：清零 28 处 !! 断言、剩余 13 处裸 Thread 及编译告警，补齐单测至 186 条并修复拼音首字母问题",
                "大文件持续瘦身：拆分 GameCartridgePosterView（1,939→621 行）、BookDetailActivity（1,873→1,359 行）、LibraryFragment（1,680→1,077 行）与黑胶唱机辅助模块",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.15",
            releaseDate = "2026-12-21",
            isLatest = false,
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
            tagTitle = "崩溃诊断与工程测试门禁 (T3)",
            highlights = listOf(
                "崩溃诊断日志：未捕获异常自动落盘，在「关于阅痕」长按版本徽标即可导出",
                "数据库迁移测试：v6~v16 迁移守卫纳入 CI 自动测试，外部导入条目不被误删误改",
                "Lint 静态检查接入 CI 门禁：存量告警登记豁免，新增代码零告警",
                "仓库治理：封面原图存档移出版本控制，仓库瘦身 36MB+",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.12",
            releaseDate = "2026-09-09",
            isLatest = false,
            tagTitle = "热门榜单货架与批量建库 (P39)",
            highlights = listOf(
                "离线热门榜单：内置豆瓣 Top250 书影、Steam Top100、Bangumi 番剧、滚石 500 专辑",
                "批量勾选静音化与滑动打分：批量选卡关闭震动，增加全选/全清底栏与 5 星 10 分制打分组件",
                "情绪标签与六维雷达联动：五大媒介常用情绪标签，点击后自动更新六维评分雷达",
                "一键批量建库：双阶段进度弹窗与成果统计，支持直达藏库",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.8",
            releaseDate = "2026-09-04",
            isLatest = false,
            tagTitle = "全量存档导入与清空数据",
            highlights = listOf(
                "全量存档合并包：219 部作品连同角色、语录与章节大纲合成单个 JSON，一次导入恢复",
                "富内容 JSON 本地导入：缺失作品自动建库（支持动漫/书籍/游戏/影视/音乐），幂等不覆盖已有内容",
                "清空本地数据：输入「我确定删除账号数据」二次确认，清空全部作品及关联记录，便于从零重导",
                "219 部预设作品内容补全：覆盖角色、语录、章节大纲，随安装包 assets 自动生效",
                "9 个设备端测试通过：验证匹配、幂等、自动建库及清空后重导闭环",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.7",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "APK 减重与安装精简",
            highlights = listOf(
                "移除 ISBN 扫码功能（ML Kit + CameraX）与相机权限，APK 由 44.5MB 减至 20.9MB",
                "主页分页调整：首屏保留记录台，探索内容移至第二页，新增我的最爱横滑条",
                "导入弹窗统一样式，回收站与主页滚动条默认隐藏",
                "移除扫码能力后完成回归冒烟测试",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.6",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "主页分页调整 (P35 Phase 1)",
            highlights = listOf(
                "首屏聚焦：记录台居中呈现，其余内容下移至第二页",
                "我的最爱横滑条：主页第二页展示排位角标封面带，无封面自动占位",
                "导入书单弹窗统一样式：行式选项与按压反馈",
                "首页与回收站滚动条默认隐藏",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.5",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "缺陷修复与性能优化 (P20)",
            highlights = listOf(
                "修复 8 项缺陷：径向环定位、年度环图动画、WebDAV 引擎串联、返回键避让及长图位图保护",
                "ISBN 连续批量扫码：补光常开、双指缩放与防抖连扫",
                "剪贴板域名识别：按 URL 域名识别影音书游并匹配待看状态",
                "伴读钟白噪音与打卡：本地合成 4 类循环白噪音，退出自动记录专注时长",
                "WebDAV 启动增量同步",
                "速记弹窗支持拼音首字母本地搜索置顶",
                "年度回顾支持自由切换年份，按实际专注分钟统计月度分布",
                "概念网与年度统计异步化，长图导出加内存保护并消除 N+1 查询",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.4",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "速记与回顾更新",
            highlights = listOf(
                "快捷速记：主页「+」弹出半屏输入框，搜选并快速入库",
                "剪贴板链接识别：复制书名或豆瓣/Bangumi 链接切回自动提示收录〔已下线〕",
                "一句话速记解析：「读完 三体 9分 #科幻」自动结构化入库〔扫码已下线〕",
                "那年今日：展示历史同日的完成记录",
                "双链概念：长评中支持 [[概念]] 跨媒介关联",
                "WebDAV 增量同步：支持坚果云/NAS，备份涵盖 6 类关联数据",
                "年度回顾：六页年度统计卡片，支持导出长图",
                "长按径向快捷环与边缘侧滑返回，OLED 纯黑模式〔熄屏模式已下线〕",
                "作品对比与合成音效功能",
                "2.5D 与经典 3D 展示视图〔均已下线〕",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.3",
            releaseDate = "2026-09-01",
            isLatest = false,
            tagTitle = "交互与底层加固",
            highlights = listOf(
                "封面取色漫射背景：根据作品封面主色动态调整详情页背景",
                "列表项左右滑动：右滑标记在读，左滑移入回收站",
                "4 秒撤销条：操作即时生效并支持底部倒计时撤销",
                "拼音首字母搜索：支持输入「st」搜索《三体》，「nsy」搜索《女神异闻录5》",
                "更新应用图标与预设头像切图",
                "SQLite 单例生命周期保护与 6 张子表事务级联删除",
                "新增版本更新日志与新版特性弹窗",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.2",
            releaseDate = "2026-08-25",
            isLatest = false,
            tagTitle = "账号卡与成就徽章",
            highlights = listOf(
                "个人档案卡与成就徽章体系",
                "黑胶/磁带双模播放器",
                "六维评分雷达交互",
                "WebDAV 备份与同步",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.1",
            releaseDate = "2026-08-10",
            isLatest = false,
            tagTitle = "五类媒介与时间线",
            highlights = listOf(
                "书籍/番剧/电影/游戏/音乐五大媒介打通",
                "时间线长图导出",
                "陀螺仪视差画廊与藏书票工具〔视差画廊已下线〕",
                "首页骨架屏与动效优化",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.0",
            releaseDate = "2026-06-01",
            isLatest = false,
            tagTitle = "阅痕 ReadTrace 首个版本",
            highlights = listOf(
                "本地作品记录、评分与读书笔记",
                "自定义标签筛选与年度阅读统计",
                "本地离线 SQLite 数据库存储",
            )
        )
    )
}