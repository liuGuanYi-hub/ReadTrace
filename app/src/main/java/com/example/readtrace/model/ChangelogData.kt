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
            tagTitle = "搜索、补封面与更新优化",
            highlights = listOf(
                "默认改用 Bangumi 搜索，补齐外文书",
                "藏库支持一键补封面，新增外部网站跳转",
                "优化更新通道，减少频率限制报错",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.22",
            releaseDate = "2026-12-31",
            isLatest = false,
            tagTitle = "应用内更新上线",
            highlights = listOf(
                "支持应用内检查、下载与校验更新",
                "「关于」与「版本纪要」新增检查更新",
                "提升网络请求稳定性",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.21",
            releaseDate = "2026-12-29",
            isLatest = false,
            tagTitle = "全新默认头像",
            highlights = listOf(
                "新增 12 款主题联动像素头像",
                "社区策展人升级插画头像",
                "多项稳定性修复",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.20",
            releaseDate = "2026-12-28",
            isLatest = false,
            tagTitle = "六套主题与分享升级",
            highlights = listOf(
                "上线六套联动圆角与背景的大主题",
                "新增云端快照对比与统计摘要分享",
                "年度分享页新增精选书衣卡片",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.19",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "护照排版与登录预热",
            highlights = listOf(
                "作品护照重做为无框画刊排版",
                "云端登录页支持静默预热与状态提示",
                "精简下线 3D 情绪地形图",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.18",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "自选封面跨端同步",
            highlights = listOf(
                "相册自选封面支持自动压缩并云端同步",
                "多端与网页端支持拉取与缓存封面",
                "按账号隔离封面存储与配额管理",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.17",
            releaseDate = "2026-12-27",
            isLatest = false,
            tagTitle = "导航与跨端封面补全",
            highlights = listOf(
                "底部导航升级高对比胶囊，避免重复刷新",
                "网页端补齐预置作品封面与详情展示",
                "分享页同步支持预置作品封面显示",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.16",
            releaseDate = "2026-12-26",
            isLatest = false,
            tagTitle = "海报提速与隐私合规",
            highlights = listOf(
                "四类海报导出改为后台异步，避免卡顿",
                "新增首启隐私弹窗，改用系统照片选择",
                "清洗预置数据并补全离线封面",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.15",
            releaseDate = "2026-12-21",
            isLatest = false,
            tagTitle = "轻盈视觉焕新",
            highlights = listOf(
                "升级清爽日夜色板与无框卡片层次",
                "主按钮改用柔和浅底，减少视觉压迫",
                "统一藏库、详情与多处设置页排版",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.13",
            releaseDate = "2026-09-13",
            isLatest = false,
            tagTitle = "稳定性与诊断增强",
            highlights = listOf(
                "新增崩溃日志自动记录，便于排查导出",
                "加固数据库升级保护，避免误删数据",
                "精简工程体积并加强自动检查",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.12",
            releaseDate = "2026-09-09",
            isLatest = false,
            tagTitle = "热门榜单与批量建库",
            highlights = listOf(
                "内置豆瓣、Steam、Bangumi 等热门榜单",
                "支持批量勾选与 10 分制滑动打分",
                "情绪标签联动六维雷达，一键建库",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.8",
            releaseDate = "2026-09-04",
            isLatest = false,
            tagTitle = "全量存档与清空数据",
            highlights = listOf(
                "支持单文件全量存档导入与恢复",
                "补全 219 部预置作品角色、语录与大纲",
                "新增二次确认清空本地数据",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.7",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "安装包大幅瘦身",
            highlights = listOf(
                "移除扫码与相机权限，体积减半",
                "主页首屏聚焦记录台，新增最爱横滑条",
                "统一导入弹窗并隐藏默认滚动条",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.6",
            releaseDate = "2026-09-03",
            isLatest = false,
            tagTitle = "主页结构调整",
            highlights = listOf(
                "主页首屏居中聚焦核心记录区",
                "第二页新增我的最爱封面横滑条",
                "统一导入书单弹窗的交互样式",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.5",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "体验修复与性能优化",
            highlights = listOf(
                "修复同步、返回避让与长图导出等问题",
                "伴读钟新增白噪音与专注时长记录",
                "年度回顾支持切换年份并提速统计",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.4",
            releaseDate = "2026-09-02",
            isLatest = false,
            tagTitle = "速记与年度回顾",
            highlights = listOf(
                "新增快捷速记与那年今日回顾",
                "支持双链概念关联与六页年度报告",
                "新增 WebDAV 同步与边缘侧滑返回",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.3",
            releaseDate = "2026-09-01",
            isLatest = false,
            tagTitle = "交互与底层加固",
            highlights = listOf(
                "详情页支持封面取色与漫射背景",
                "列表支持左右滑动与 4 秒撤销",
                "支持拼音首字母搜索，上线版本纪要",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.2",
            releaseDate = "2026-08-25",
            isLatest = false,
            tagTitle = "档案卡与成就徽章",
            highlights = listOf(
                "新增个人档案卡与成就徽章体系",
                "上线黑胶与磁带双模播放器",
                "新增六维评分雷达与 WebDAV 备份",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.1",
            releaseDate = "2026-08-10",
            isLatest = false,
            tagTitle = "五类媒介与时间线",
            highlights = listOf(
                "打通书、番、影、游、音五大媒介",
                "新增时间线长图导出与藏书票工坊",
                "优化首页骨架屏与过渡动效",
            ),
        ),
        ChangelogVersion(
            versionName = "v1.0.0",
            releaseDate = "2026-06-01",
            isLatest = false,
            tagTitle = "阅痕首个版本",
            highlights = listOf(
                "支持本地记录作品、评分与读书笔记",
                "支持标签筛选与年度阅读统计",
                "本地离线存储，数据自在掌控",
            ),
        )
    )
}