# ReadTrace 设计规范（iOS 柔雾蓝 · v2 轻盈去壳版）

> 唯一色板来源：`app/src/main/res/values/colors.xml`（日间）与 `app/src/main/res/values-night/colors.xml`（夜间 OLED）。

## 1. 核心视觉原则

1. **让按钮退后，让封面站到前台**：浅色画布上禁用刺眼的实心纯黑或高饱和电蓝大药丸。主操作统一采用 App Store 式 **柔雾浅蓝 Tinted**（`bg_primary_button` / `bg_tinted_circle_button`），配高对比蓝字（`readtrace_accent_text`）。
2. **去线框化与去双重内边距**：卡片靠底色阶差与轻阴影分层（仅保留 `0.5dp` 极淡发丝描边 `readtrace_glass_stroke`）；新建/重构面板优先使用无内置 `<padding>` 的 `bg_card_clean`。
3. **清澈画布**：环境极光低透明度克制渲染（`AuroraFluidBackgroundView`），胶片颗粒维持在极微抗断层级别（`FilmGrainOverlayView` `alpha = 3`），禁止多层噪点叠加。
4. **胶囊节制**：次级文字操作（如 `双列`、`导出长卷`、副操作行）直接呼吸在画布上，避免满屏椭圆塑料胶囊。

## 2. 日夜间语义 Token

| 语义角色 | 资源名 | 日间 Daylight | 夜间 OLED |
|---|---|---|---|
| 全局底色 | `readtrace_background` | `#F2F2F7` | `#000000` |
| 一级卡片 | `readtrace_glass` | `#FFFFFF` | `#1C1C1E` |
| 二级/输入槽 | `readtrace_input_bg` | `#EAEAEF` | `#242426` |
| 中性胶囊 | `readtrace_chip` | `#E9E9EF` | `#2C2C2E` |
| 发丝分隔线 | `readtrace_divider` | `#14000000` | `#1FFFFFFF` |
| 主文字 | `readtrace_ink` | `#111113` | `#F5F5F7` |
| 次文字 | `readtrace_muted` | `#6E6E73` | `#98989D` |
| 实心强调（开关轨/焦点/暗画布） | `readtrace_accent` | `#007AFF` | `#0A84FF` |
| 柔雾按钮底（主操作/选中胶囊） | `readtrace_accent_tint_bg` | `#1A007AFF` | `#2B0A84FF` |
| 柔雾按钮/激活 Tab 文字 | `readtrace_accent_text` | `#0062CC` | `#64B5FF` |
| 实心强调上的文字/滑块 | `readtrace_on_accent` | `#FFFFFF` | `#FFFFFF` |
| 评分/徽章琥珀点缀 | `readtrace_gold_accent` / `readtrace_gold_text` | `#F59E0B` / `#B46900` | `#FFD60A` |
| 危险色 | `readtrace_danger` | `#E53935` | `#FF453A` |

## 3. 按钮与深色画布约定

- **常规日夜页**：主操作用 `bg_primary_button` + `readtrace_accent_text`；顶栏新增圆按钮用 `bg_tinted_circle_button`；选中筛选胶囊用 `bg_status_chip_selected` + `readtrace_accent_text`。
- **刻意深色独立画布**（藏书票、电影票根、游戏卡带、封面画廊、共鸣海报、2.5D 展台）：使用 `bg_solid_accent_button` / `bg_solid_chip_selected` + `readtrace_on_accent`（纯白文字），确保暗底高对比可读。
- **开关组件**：`SwitchCompat` 统一绑定 `bg_switch_thumb` + `bg_switch_track`。

## 4. 圆角与间距

- 主卡片 `20dp–22dp`，按钮与输入框 `12dp`，封面 `8dp–10dp`，精选胶囊/页码条 `999dp`。
- 禁止在同一容器同时叠放带 `<padding>` 的 `bg_glass_panel` 和显式 `android:padding`。
