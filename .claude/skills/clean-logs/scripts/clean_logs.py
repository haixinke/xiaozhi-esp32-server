#!/usr/bin/env python3
"""Clean rotated log files older than N days from project log directories.

Rotated-file mode (manager-api / xiaozhi-server logs): delete files matching
`*.<YYYY-MM-DD>.<N>.log` whose embedded date is older than the cutoff. Active
files (api.log, app.log, error.log, manager-api.log) are skipped.

Non-log files (.DS_Store, app.pid) and unknown directory layouts are skipped.
"""
from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from pathlib import Path

# 匹配 rotated 日志文件名：任意前缀 + .YYYY-MM-DD.N.log
# 例：manager-api.2026-10-20.0.log / error.2026-05-08.1.log
ROTATED_RE = re.compile(r"^.+\.(\d{4}-\d{2}-\d{2})\.\d+\.log$")

# rotated 模式：按文件名内嵌日期判断
ROTATED_DIRS = [
    "main/manager-api/logs",
    "main/xiaozhi-server/logs",
]


@dataclass
class Candidate:
    path: Path
    log_date: date
    size: int


def find_repo_root(start: Path) -> Path:
    """向上找含 .git 的目录作为 repo 根。"""
    current = start.resolve()
    for parent in [current, *current.parents]:
        if (parent / ".git").exists():
            return parent
    return current


def scan_rotated_directory(log_dir: Path, cutoff: date) -> tuple[list[Candidate], int, int]:
    """扫 rotated 模式目录，返回 (待删候选, 跳过文件数, 跳过字节数)。

    按文件名内嵌的 YYYY-MM-DD 判断新旧。只扫顶层，不递归。
    """
    candidates: list[Candidate] = []
    skipped_files = 0
    skipped_bytes = 0
    if not log_dir.is_dir():
        return candidates, skipped_files, skipped_bytes
    for entry in sorted(log_dir.iterdir()):
        if not entry.is_file():
            continue
        match = ROTATED_RE.match(entry.name)
        if not match:
            # 活跃日志 / .DS_Store / .pid 等跳过
            skipped_files += 1
            try:
                skipped_bytes += entry.stat().st_size
            except OSError:
                pass
            continue
        try:
            log_date = datetime.strptime(match.group(1), "%Y-%m-%d").date()
        except ValueError:
            skipped_files += 1
            continue
        if log_date < cutoff:
            try:
                size = entry.stat().st_size
            except OSError:
                size = 0
            candidates.append(Candidate(path=entry, log_date=log_date, size=size))
        else:
            skipped_files += 1
            try:
                skipped_bytes += entry.stat().st_size
            except OSError:
                pass
    return candidates, skipped_files, skipped_bytes


def human_size(num: int) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if num < 1024 or unit == "GB":
            return f"{num:.1f}{unit}" if unit != "B" else f"{num}B"
        num /= 1024
    return f"{num:.1f}GB"


def main() -> int:
    parser = argparse.ArgumentParser(description="Clean rotated logs older than N days.")
    parser.add_argument("--days", type=int, default=7, help="Keep logs from last N days (default: 7)")
    parser.add_argument("--apply", action="store_true", help="Actually delete; default is dry-run")
    parser.add_argument(
        "--dir",
        action="append",
        dest="dirs",
        help="Extra rotated-mode directory to scan (relative to repo root). Can be repeated.",
    )
    args = parser.parse_args()

    if args.days < 1:
        print("error: --days must be >= 1", file=sys.stderr)
        return 2

    repo_root = find_repo_root(Path.cwd())
    rotated_dirs = list(ROTATED_DIRS) + (args.dirs or [])
    cutoff = date.today() - timedelta(days=args.days)

    print(f"repo_root: {repo_root}")
    print(f"cutoff:    delete files older than {cutoff} (keep last {args.days} days)")
    print(f"mode:      {'APPLY (will delete)' if args.apply else 'DRY-RUN (no deletion)'}")
    print()

    total_candidates: list[Candidate] = []
    total_skipped_files = 0
    total_skipped_bytes = 0
    for rel in rotated_dirs:
        log_dir = repo_root / rel
        if not log_dir.is_dir():
            print(f"[skip] {rel} (directory not found)")
            continue
        candidates, skipped_files, skipped_bytes = scan_rotated_directory(log_dir, cutoff)
        total_candidates.extend(candidates)
        total_skipped_files += skipped_files
        total_skipped_bytes += skipped_bytes
        print(f"[scan:rotated] {rel}: {len(candidates)} to delete, {skipped_files} kept")

    if not total_candidates:
        print("\nnothing to delete.")
        return 0

    total_bytes = sum(c.size for c in total_candidates)
    print(f"\n{'would delete' if not args.apply else 'deleting'} {len(total_candidates)} files, "
          f"{human_size(total_bytes)}:")
    for c in total_candidates:
        rel = c.path.relative_to(repo_root)
        print(f"  {c.log_date}  {human_size(c.size):>10}  {rel}")

    if not args.apply:
        print("\ndry-run only; rerun with --apply to delete.")
        return 0

    failures: list[tuple[Path, str]] = []
    deleted_bytes = 0
    for c in total_candidates:
        try:
            c.path.unlink()
            deleted_bytes += c.size
        except OSError as exc:
            failures.append((c.path, str(exc)))

    print(f"\ndeleted {len(total_candidates) - len(failures)} files, freed {human_size(deleted_bytes)}.")
    if failures:
        print("failures:", file=sys.stderr)
        for path, err in failures:
            print(f"  {path}: {err}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())