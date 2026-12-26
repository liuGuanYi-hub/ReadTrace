# Git 历史大对象核对清单（只读体检，未执行改写）

- **体检时间**：2026-12-26
- **仓库当前体积**：`.git/` 总计 **121.60 MB**（`size-pack: 114.74 MiB`，`loose: 6.37 MiB`，对象 `9,737` 个）
- **工具状态**：当前环境未安装 `git-filter-repo`；本清单通过只读 `git rev-list --objects --all` + `git cat-file --batch-check` 生成，**未对仓库历史做任何改动**。

---

## 一、按目录汇总（未压缩 Blob 总计）

| 目录 / 类型 | Blob 数 | 未压缩体积 | 是否仍在 `HEAD` | 建议 |
| :--- | ---: | ---: | :--- | :--- |
| **`cover_server/`** | 228 | **36.14 MB** | 否（历史遗留） | **可清理** |
| **`docs/screenshots/`** | 41 | **19.45 MB** | 否（历史遗留） | **可清理** |
| **`*.apk`**（`ReadTrace_v4.2.1.apk`） | 1 | **19.08 MB** | 否（历史遗留） | **可清理** |
| **`docs/design/`** | 29 | **19.14 MB** | 是（25 张 PNG） | 可选：迁出至 Release/WebP |
| **`.tmp_emu_check/`** | 8 | **5.09 MB** | 否（历史遗留） | **可清理** |
| **`docs/architecture/`**（含 GIF） | 5 | **1.81 MB** | 否（历史遗留） | **可清理** |
| **`2k图片.jpeg`** | 1 | **1.56 MB** | 否（已在 `.gitignore`） | **可清理** |
| **`912.json`** | 1 | **1.21 MB** | 否（历史遗留） | **可清理** |
| `app/src/main/assets/` | 361 | 31.81 MB | 是（线上所需） | **保留** |
| `(other)`（源码/文档/配置等） | 3,652 | 81.39 MB | 是 | **保留** |

**历史纯废置二进制合计**：`36.14 + 19.45 + 19.08 + 5.09 + 1.81 + 1.56 + 1.21 =` **`84.34 MB`（未压缩）**。若连 `docs/design/` PNG 一并移出，累计约 **`103.48 MB`（未压缩）**。

---

## 二、Top 15 最大单对象明细

| 体积 | 对象 SHA-1 前缀 | 路径 |
| ---: | :--- | :--- |
| 19.08 MB | `07347e9535` | `ReadTrace_v4.2.1.apk` |
| 2.12 MB | `c403dff74c` | `cover_server/covers/bgm_332261_szZEK.jpg` |
| 1.90 MB | `b6cb6ebbbb` | `docs/design/home_final_20261116.png` |
| 1.72 MB | `87230f70c4` | `docs/screenshots/40_cultural_passport.png` |
| 1.65 MB | `d62108fed3` | `docs/design/passport_before_20261116.png` |
| 1.62 MB | `6f53fc48d9` | `docs/design/passport_after_20261116.png` |
| 1.58 MB | `352c9299cc` | `docs/architecture/dynamic-archify-architecture.gif` |
| 1.56 MB | `9e5fbc5822` | `2k图片.jpeg` |
| 1.35 MB | `01f2fa72c4` | `docs/screenshots/36_curatorial_hub.png` |
| 1.30 MB | `5acb9643ff` | `app/src/main/assets/preset_all.json`（历史快照） |
| 1.28 MB | `cdcc775096` | `docs/design/home_after_20261116.png` |
| 1.24 MB | `c5e676afb6` | `.tmp_emu_check/hub_quiet.png` |
| 1.21 MB | `a4d0a0277b` | `912.json` |
| 1.20 MB | `6d8aa94e75` | `docs/design/home_nav_after_20261116.png` |
| 1.19 MB | `b936bf666a` | `cover_server/covers/bgm_240760_xB0VY.jpg` |

---

## 三、待你拍板后再执行的不可逆命令

> [!CAUTION]
> 以下操作会**改写全部历史 Commit SHA**，并需 `--force-with-lease` 覆盖远端。**未获你明确二次确认前绝不执行**。

确认要清理时，我将按以下 4 步执行：
1. `git clone --mirror https://github.com/liuGuanYi-hub/ReadTrace.git D:\backup\ReadTrace.git.bak`（离线双保险备份）
2. 安装 `git-filter-repo` 至非系统盘/用户级目录，先在独立副本跑 `git filter-repo --analyze` 复核
3. 仅剔除上表「可清理」路径（可选保留或移出 `docs/design/`）：
   ```powershell
   git filter-repo --invert-paths `
     --path-glob '*.apk' `
     --path cover_server/ `
     --path docs/screenshots/ `
     --path .tmp_emu_check/ `
     --path docs/architecture/dynamic-archify-architecture.gif `
     --path '2k图片.jpeg' `
     --path 912.json
   git gc --prune=now --aggressive
   ```
4. 校验工作区与全部单测无损后，再请你确认是否 `git push --force-with-lease origin main`。
