# Git 仓库瘦身方案（`.git` 121.60 MB）

- **制定日期**：2026-12-26
- **约束**：本文档仅为评估与操作手册，**本次未对 `.git` 历史做任何改写或不可逆操作**。

---

## 一、现状实测（真实体积分布）

- `.git/` 总体积：**121.60 MB**（`size-pack: 114.74 MiB`，`loose: 6.37 MiB`，对象总数 `9,737`）。
- 当前工作区被跟踪文件：797 个 / `33.09 MB`，其中 **`docs/design/` 25 张 PNG 占 `19.05 MB`（58%）**。
- 历史中体积最大的对象（`git rev-list --objects --all` 实测 Top 10）：

| 体积 | 路径 | 当前是否仍在 HEAD |
| ---: | :--- | :--- |
| **19.54 MB** | `ReadTrace_v4.2.1.apk` | 已不在（历史遗留） |
| **2.17 MB** | `cover_server/covers/bgm_332261_szZEK.jpg` | 已不在（历史遗留） |
| **1.95 MB** | `docs/design/home_final_20261116.png` | 是 |
| **1.76 MB** | `docs/screenshots/40_cultural_passport.png` | 已不在（历史遗留） |
| **1.69 MB** | `docs/design/passport_before_20261116.png` | 是 |
| **1.66 MB** | `docs/design/passport_after_20261116.png` | 是 |
| **1.62 MB** | `docs/architecture/dynamic-archify-architecture.gif` | 已不在（历史遗留） |
| **1.60 MB** | `2k图片.jpeg` | 已在 `.gitignore`（历史遗留） |
| **1.38 MB** | `docs/screenshots/36_curatorial_hub.png` | 已不在（历史遗留） |
| **1.33 MB** | `app/src/main/assets/preset_all.json`（多份历史快照） | 是 |

---

## 二、分层瘦身方案

### 层次 1（零风险，立即可做）：阻止未来继续膨胀
1. **新建截图外置纪律**：今后改版前后对比截图统一挂在 **GitHub Release 草稿附件 / 外部图床 / 本地归档目录**（`docs/pic/`、`docs/改版前截图/`、`docs/改版中截图/` 已在 `.gitignore`），不再往 `docs/design/` 提交原始 1–2 MB PNG。
2. **必须入库的说明图转 WebP（quality=82，宽 ≤ 1080px）**：单张 PNG `~1.5 MB` → WebP `~120–180 KB`（缩减 **8×–10×**）。
3. **CI 拉取提速**：`.github/workflows/ci.yml` 默认浅克隆即可；`release.yml` 仅在生成 Release Notes 时需要标签，无需每次全量拉历史大包。

### 层次 2（可选、需你明确拍板）：一次性清理历史大文件（不可逆改写 Commit SHA）

> [!CAUTION]
> 以下操作会**重写全部历史 Commit SHA**，并需要 `git push --force-with-lease`。在确认之前**绝不执行**。

若你希望把 `.git` 从 **`121.60 MB` 压回 `~15–25 MB`**（下降 **5×–8×**），推荐安全流程：
1. **双份离线备份**：先 `git clone --mirror <repo-url> D:\backup\ReadTrace.git.bak` 留完整只读镜像。
2. **优先试跑只读分析（不改任何历史）**：
   ```powershell
   git filter-repo --analyze
   ```
3. **确认剔除目标**（仅删历史已放弃的二进制垃圾，不动代码与当前资源）：
   - `*.apk`（单 `ReadTrace_v4.2.1.apk` 就占近 20 MB）
   - `cover_server/covers/`
   - `docs/screenshots/`
   - `docs/architecture/*.gif`
   - `2k图片.jpeg`
4. **本地独立副本执行改写并验测**：
   ```powershell
   git filter-repo --invert-paths --path-glob '*.apk' --path cover_server/covers/ --path docs/screenshots/ --path docs/architecture/dynamic-archify-architecture.gif --path '2k图片.jpeg'
   git gc --prune=now --aggressive
   ```
5. **核对无误后再决定是否覆盖远端**，并通知所有协作端重新 clone（切勿直接 merge 旧历史）。

---

## 三、收益评估

| 动作 | 风险 | `.git` 预期体积 | CI / 新克隆提速 |
| :--- | :---: | :---: | :---: |
| 仅做层次 1（新图外置/WebP） | 零 | 不再膨胀 | 中（长期稳定） |
| 层次 1 + 移出 `docs/design/` PNG（不改历史） | 低 | 仍 ~121 MB，工作区减 19 MB | 浅克隆快 **2.3×** |
| 层次 1 + 层次 2（`filter-repo` 清理历史垃圾） | 高（改写 SHA） | **121.6 MB → ~18–25 MB** | 完整克隆快 **5×–7×** |
