# ReadTrace 设计规范（素墨温纸 · v3 轻盈去壳版）

> 唯一色板来源：`app/src/main/res/values/colors.xml`（日间默认：素墨温纸）与 `app/src/main/res/values-night/colors.xml`（夜间默认：曜炭古铜）。
> 其余日间可选主题（和纸手帐 / 纸媒报刊 / 胶片暗房 / 赛博终端 / 柔雾极光）定义于 `app/src/main/res/values/styles_themes.xml`，共 6 套主题，所有页面统一引用 `?attr/rt*` 语义属性以自动适配。

## 1. 核心视觉原则（空灵 · 宁静 · 舒服）

1. **让按钮退后，让内容与留白站到前台**：常规日夜页禁用刺眼的实心纯黑块或夜间惨白大药丸。主操作统一采用 **柔雾 Tinted**（`bg_primary_button` + `?attr/rtPrimaryBtnText`）；实心强调按钮（`bg_solid_accent_button`）仅保留给刻意深色独立展台画布。
2. **去线框化与去多层套娃**：卡片靠底色阶差与极轻阴影分层（最多 `0.5dp` 发丝描边 `readtrace_glass_stroke`）；禁止「大卡片 → 灰轨道 → 实心输入框 → 大黑块」的多重套娃。新建/重构面板优先使用无内置 `<padding>` 的 `bg_card_clean`。
3. **画刊题头与清澈画布**：核心与登录页面均遵循「宽字距眉题 + 衬线主标题 + 克制短横/双框印章（`SealStampView`）+ 静谧落款」，环境光晕与颗粒维持极低透明度且静态克制，遵守 `QuietMode`。
4. **运维与调试信息降噪**：后端地址、冷启动检测等低频配置一律收进角落状态圆点/底部弹窗，严禁侵入主登录卡片视线。
5. **胶囊节制**：次级文字操作（如 `凭邀请码开通`、`忘记密码`、`双列`）直接呼吸在画布上，避免满屏椭圆塑料胶囊。

## 2. 日夜间默认语义 Token（素墨温纸 / 曜炭古铜）

| 语义角色 | 资源名 / Attr | 日间（素墨温纸） | 夜间（曜炭古铜） |
| :--- | :--- | :--- | :--- |
| 全局底色 | `readtrace_background` / `?attr/rtBackground` | `#F2F0EB` | `#0F0E0D` |
| 一级卡片 | `readtrace_glass` / `?attr/rtGlass` | `#FFFFFF` | `#1B1A18` |
| 次级柔底 | `readtrace_glass_soft` / `?attr/rtGlassSoft` | `#FAF8F4` | `#23211E` |
| 输入槽 | `readtrace_input_bg` / `?attr/rtInputBg` | `#ECEAE4` | `#23211E` |
| 中性底片 | `readtrace_chip` / `?attr/rtChip` | `#EAE7E0` | `#2C2C2E` |
| 发丝分隔线 | `readtrace_divider` / `?attr/rtDivider` | `#141E1D1B` | `#1FFFFFFF` |
| 卡片发丝边 | `readtrace_glass_stroke` / `?attr/rtGlassStroke` | `#0F1E1D1B` | `#14FFFFFF` |
| 主文字 | `readtrace_ink` / `?attr/rtInk` | `#1A1917` | `#F3EFE8` |
| 次文字 | `readtrace_muted` / `?attr/rtMuted` | `#6B6860` | `#9C978E` |
| 强调色（焦点/暗画布） | `readtrace_accent` / `?attr/rtAccent` | `#2C2A27` | `#E6E0D6` |
| 柔雾主按钮底 | `readtrace_accent_tint_bg` / `?attr/rtPrimaryBtnBg` | `#142C2A27` | `#24E6E0D6` |
| 柔雾主按钮/高亮文字 | `readtrace_accent_text` / `?attr/rtPrimaryBtnText` | `#2C2A27` | `#DFBF88` |
| 实心强调上的文字 | `readtrace_on_accent` / `?attr/rtOnAccent` | `#FFFFFF` | `#171614` |
| 评分/徽章琥珀点缀 | `readtrace_gold_accent` / `readtrace_gold_text` | `#F59E0B` / `#B46900` | `#FFD60A` / `#FFD60A` |
| 危险色 | `readtrace_danger` / `readtrace_danger_text` | `#E53935` / `#C62828` | `#FF453A` / `#FF6961` |

## 3. 按钮、登录页与深色画布约定

- **常规日夜页（含云端登录与账号页）**：主操作用 `bg_primary_button` + `?attr/rtPrimaryBtnText`；输入框用柔和微底 + 极细焦点环；切换优先使用轻盈下划线 Tab（默认展示 **密码登录**）。
- **刻意深色独立画布**（藏书票、电影票根、游戏卡带、封面画廊、共鸣海报、黑胶唱机）：使用 `bg_solid_accent_button` / `bg_solid_chip_selected` + `?attr/rtOnAccent` 或画布专用色板。
- **开关组件**：`SwitchCompat` 统一绑定 `bg_switch_thumb` + `bg_switch_track`。

## 4. 圆角与间距

- 主卡片 `20dp–24dp`，按钮与输入框 `12dp–14dp`，封面 `8dp–10dp`，精选徽标/状态圆点胶囊 `999dp`。
- 禁止在同一容器同时叠放带 `<padding>` 的 `bg_glass_panel` 和显式 `android:padding`。
