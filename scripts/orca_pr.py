"""通过 GitHub CLI 将蛋宝宝开发分支的指定提交合入 main。"""

import json
import os
import subprocess
import time


REPO = "github.com/haixinke/egg-miniprogram"
FIELDS = (
    "number,headRefName,headRefOid,baseRefName,isCrossRepository,isDraft,"
    "mergeStateStatus,reviewDecision,statusCheckRollup"
)


def _gh(operation: str, *args: str) -> str:
    # 显式选择小程序仓库，避免 gh 根据运行目录推断为主项目。
    try:
        result = subprocess.run(
            ["gh", "pr", operation, "--repo", REPO, *args],
            check=True, capture_output=True, encoding="utf-8", timeout=60,
            env={**os.environ, "GH_PROMPT_DISABLED": "1"},
        )
        return result.stdout
    except (OSError, subprocess.SubprocessError, UnicodeError):
        # 命令输出可能包含本地凭据，不回显。
        raise RuntimeError(
            f"gh pr {operation} 失败，请检查 gh 安装、登录、网络及小程序 PR 权限后重试。"
        ) from None


def _open_pr(branch: str) -> dict:
    # 同名分支可能来自 fork 或指向另一目标，遇到歧义就停止。
    options = ("--head", branch, "--state", "open", "--limit", "2", "--json", FIELDS)

    def query() -> list:
        try:
            return json.loads(_gh("list", *options))
        except json.JSONDecodeError:
            raise RuntimeError("无法解析 GitHub 返回的小程序 PR 信息。") from None

    # 刚建 PR 时 GitHub 可能还没算完冲突状态，短暂等待，永不重复创建。
    for delay in (0, 1, 2):
        if delay:
            time.sleep(delay)
        rows = query()
        if not delay and rows == []:
            _gh("create", "--head", branch, "--base", "main", "--title", f"蛋宝宝 {branch}",
                "--body", "由 Orca 联动合并脚本创建。")
            rows = query()
        if not isinstance(rows, list) or len(rows) != 1 or not isinstance(rows[0], dict):
            raise RuntimeError("无法确定唯一的小程序 PR，请检查 GitHub。")
        if rows[0].get("mergeStateStatus") != "UNKNOWN":
            return rows[0]
    raise RuntimeError("GitHub 尚未计算出小程序 PR 的合并状态，请稍后重试。")


def _passed(check: dict) -> bool:
    # GitHub 同时返回传统提交状态与新版检查结果。
    return isinstance(check, dict) and (
        check.get("state") == "SUCCESS"
        or (check.get("status") == "COMPLETED"
            and check.get("conclusion") in ("SUCCESS", "SKIPPED", "NEUTRAL"))
    )


def merge_pr(branch: str, sha: str) -> None:
    """只合并本仓库的配对分支，调用方在远程 main 核实合并结果。"""
    pr = _open_pr(branch)
    if (pr.get("isCrossRepository") is not False or pr.get("baseRefName") != "main"
            or pr.get("headRefName") != branch or pr.get("headRefOid") != sha
            or not isinstance(pr.get("number"), int)):
        raise RuntimeError("小程序 PR 的来源、目标或提交不匹配，请核对。")
    checks = pr.get("statusCheckRollup")
    if (pr.get("isDraft") is not False or pr.get("mergeStateStatus") != "CLEAN"
            or pr.get("reviewDecision", "UNKNOWN") not in ("", None, "APPROVED")
            or not isinstance(checks, list) or not all(map(_passed, checks))):
        raise RuntimeError(f"小程序 PR #{pr['number']} 暂不可合并，请检查草稿、冲突、审核及 CI 后重试。")
    _gh("merge", str(pr["number"]), "--merge", "--match-head-commit", sha)
