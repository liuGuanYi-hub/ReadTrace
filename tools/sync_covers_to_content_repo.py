#!/usr/bin/env python3
"""盘点并（可选）同步 app/src/main/assets/covers/ 至本地 content-repo/covers/。

默认严格为只读 dry-run：不拷贝、不删除、不改写 cover_cdn_map.json、不 push。
用法示例：
  python tools/sync_covers_to_content_repo.py                  # 只读盘点缺口
  python tools/sync_covers_to_content_repo.py --probe 10       # 抽样探活 10 条 CDN URL
  python tools/sync_covers_to_content_repo.py --stage-dir out  # 复制缺口封面至暂存目录并生成候选映射
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS_COVERS = ROOT / "app" / "src" / "main" / "assets" / "covers"
CDN_MAP_PATH = ROOT / "app" / "src" / "main" / "assets" / "cover_cdn_map.json"
CONTENT_REPO_COVERS = ROOT / "content-repo" / "covers"

CDN_PREFIX = "https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/"


def build_inventory() -> dict:
    assets_files = sorted(p for p in ASSETS_COVERS.iterdir() if p.is_file())
    repo_files = sorted(p for p in CONTENT_REPO_COVERS.iterdir() if p.is_file()) if CONTENT_REPO_COVERS.exists() else []
    repo_stems = {p.stem for p in repo_files}
    cdn_map = json.loads(CDN_MAP_PATH.read_text(encoding="utf-8")) if CDN_MAP_PATH.exists() else {}
    cdn_by_stem = {Path(k).stem: (k, v) for k, v in cdn_map.items()}

    missing = []
    already_mirrored = []
    for p in assets_files:
        entry = {
            "file": p.name,
            "sizeBytes": p.stat().st_size,
            "existingCdnKey": cdn_by_stem.get(p.stem, (None, None))[0],
            "existingCdnUrl": cdn_by_stem.get(p.stem, (None, None))[1],
            "proposedCdnUrl": f"{CDN_PREFIX}{p.name}",
        }
        if p.stem in repo_stems:
            already_mirrored.append(entry)
        else:
            missing.append(entry)

    return {
        "assetsCount": len(assets_files),
        "assetsBytes": sum(p.stat().st_size for p in assets_files),
        "contentRepoCount": len(repo_files),
        "contentRepoBytes": sum(p.stat().st_size for p in repo_files),
        "alreadyMirroredCount": len(already_mirrored),
        "missingFromContentRepoCount": len(missing),
        "missingBytes": sum(e["sizeBytes"] for e in missing),
        "missing": missing,
    }


def probe_urls(entries: list[dict], limit: int) -> None:
    sampled = [e for e in entries if e["existingCdnUrl"]][:limit]
    ok = fail = 0
    for e in sampled:
        url = e["existingCdnUrl"]
        req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "ReadTrace-Audit/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=8) as resp:
                ctype = resp.headers.get("Content-Type", "")
                good = 200 <= resp.status < 300 and "image" in ctype.lower()
                if good:
                    ok += 1
                else:
                    fail += 1
                print(f"  [{'OK' if good else 'WARN'}] {resp.status} {ctype:18s} {e['file']} -> {url}")
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            fail += 1
            print(f"  [FAIL] {e['file']} -> {url} ({exc})")
    print(f"Probe summary: {ok}/{len(sampled)} healthy image responses, {fail} warnings/failures")


def stage_missing(inv: dict, stage_dir: Path) -> None:
    covers_out = stage_dir / "covers"
    covers_out.mkdir(parents=True, exist_ok=True)
    cdn_map = json.loads(CDN_MAP_PATH.read_text(encoding="utf-8")) if CDN_MAP_PATH.exists() else {}
    candidate_map = dict(cdn_map)
    for e in inv["missing"]:
        src = ASSETS_COVERS / e["file"]
        shutil.copy2(src, covers_out / e["file"])
        key = e["existingCdnKey"] or f"covers/{e['file']}"
        candidate_map[key] = e["proposedCdnUrl"]
    map_out = stage_dir / "cover_cdn_map.candidate.json"
    map_out.write_text(json.dumps(candidate_map, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Staged {len(inv['missing'])} covers ({inv['missingBytes']/1024/1024:.2f} MB) to {covers_out}")
    print(f"Candidate CDN map written to {map_out} ({len(candidate_map)} entries)")


def main() -> None:
    parser = argparse.ArgumentParser(description="Audit/stage ReadTrace bundled covers for readtrace-content CDN.")
    parser.add_argument("--probe", type=int, default=0, help="HEAD-probe N existing CDN URLs.")
    parser.add_argument("--stage-dir", type=Path, default=None, help="Copy missing covers + candidate map here.")
    parser.add_argument("--json-out", type=Path, default=None, help="Write full JSON inventory to path.")
    args = parser.parse_args()

    inv = build_inventory()
    print(f"assets/covers:       {inv['assetsCount']} files ({inv['assetsBytes']/1024/1024:.2f} MB)")
    print(f"content-repo/covers: {inv['contentRepoCount']} files ({inv['contentRepoBytes']/1024/1024:.2f} MB)")
    print(f"Already mirrored:    {inv['alreadyMirroredCount']}")
    print(f"Missing from repo:   {inv['missingFromContentRepoCount']} files ({inv['missingBytes']/1024/1024:.2f} MB)")
    print("NOTE: dry-run by default; no local covers deleted and no remote repo pushed.")

    if args.probe > 0:
        print(f"\nProbing up to {args.probe} existing CDN entries:")
        probe_urls(inv["missing"], args.probe)

    if args.stage_dir is not None:
        stage_missing(inv, args.stage_dir)

    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(inv, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"Inventory written to {args.json_out}")


if __name__ == "__main__":
    main()
