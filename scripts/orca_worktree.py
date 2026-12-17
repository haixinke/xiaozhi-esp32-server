"""在主项目的 Git 工作树中管理蛋宝宝小程序的独立工作树。"""

import argparse
import fcntl
import os
import re
import subprocess
import sys
from pathlib import Path

from orca_pr import merge_pr

MINI = Path("main/egg-miniprogram")
BASE = "egg-dev"
APP_BASE = "refs/remotes/origin/main"


def git(repo, *args):
    # Git 的原始错误可能含认证信息或本地内容，终端只报告失败步骤。
    result = subprocess.run(
        ["git", *args], cwd=repo, capture_output=True, text=True,
        env={**os.environ, "GIT_TERMINAL_PROMPT": "0"},
    )
    if result.returncode:
        raise RuntimeError(f"git {args[0]} 失败，请检查分支、仓库权限和网络。")
    return result.stdout.rstrip("\n")


def common(repo):
    return Path(git(repo, "rev-parse", "--path-format=absolute", "--git-common-dir")).resolve()


def branch(repo):
    name = git(repo, "branch", "--show-current")
    if not name:
        raise RuntimeError("当前工作树处于分离 HEAD 状态，请先切换到开发分支。")
    return name


def fetch_main(repo):
    git(repo, "fetch", "--no-tags", "origin", f"refs/heads/main:{APP_BASE}")


def require_origin(repo):
    # 同时核对实际拉取和推送地址，避免 pushurl 指向其他仓库或多个远端。
    for flags in ((), ("--push",)):
        url = git(repo, "remote", "get-url", "--all", *flags, "origin")
        if not re.fullmatch(
            r"(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)"
            r"haixinke/egg-miniprogram(?:\.git)?/?", url, re.I
        ):
            raise RuntimeError("小程序 origin 必须指向 GitHub 的 haixinke/egg-miniprogram。")


def check_pair(tree, src, app, name):
    # 缺少嵌套 .git 时，Git 会向上找到主仓库。先核实身份再执行任何写操作。
    if src.resolve() != src or not (src / ".git").is_dir() or common(src) != src / ".git":
        raise RuntimeError("请先在主目录的 main/egg-miniprogram 克隆独立小程序仓库。")
    if app.resolve() != app or git(tree, "ls-files", "--", str(MINI)):
        raise RuntimeError("小程序路径被链接或已由主仓库跟踪，已保留原目录。")
    git(tree, "check-ignore", "-q", str(MINI) + "/")
    require_origin(src)
    if app.exists():
        if not (app / ".git").is_file() or common(app) != common(src) or branch(app) != name:
            raise RuntimeError(f"小程序目录已占用或分支不匹配，预期 {name}。")
        gitdir = Path(git(app, "rev-parse", "--absolute-git-dir"))
        if Path((gitdir / "gitdir").read_text().rstrip("\n")).resolve() != app / ".git":
            raise RuntimeError("小程序工作树的 Git 注册路径不匹配。")
        require_origin(app)


def setup(src, app, name):
    if (app / ".git").exists():
        print(f"小程序已就绪，分支 {name}")
        return
    if git(src, "branch", "--list", name):
        raise RuntimeError(f"本地小程序分支 {name} 已存在，请检查保留分支或换用新任务名。")
    fetch_main(src)
    # 不把 origin/main 设为上游，防止后续误推到主分支。
    git(src, "worktree", "add", "--no-track", "-b", name, str(app), APP_BASE)
    print(f"小程序工作树创建成功，分支 {name}")


def dirty(repo):
    return bool(git(repo, "status", "--porcelain", "--untracked-files=normal"))


def ahead(repo, target, commit="HEAD"):
    return int(git(repo, "rev-list", "--count", f"{target}..{commit}"))


def status(repo, label, target):
    state = "有未提交修改" if dirty(repo) else "工作区干净"
    count = ahead(repo, target)
    ref = target.split("/", 2)[-1]
    print(f"{label} {branch(repo)} · {state} · {count} 个提交未合入 {ref}（本地记录）")


def require_clean(repo, label):
    if dirty(repo):
        raise RuntimeError(f"{label}有未提交的修改或未跟踪文件，请先处理。")
    gitdir = Path(git(repo, "rev-parse", "--absolute-git-dir"))
    markers = ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-merge", "rebase-apply")
    if any((gitdir / marker).exists() for marker in markers):
        raise RuntimeError(f"{label}存在未完成的 Git 操作。")


def check_conflicts(repo, target, commit, label):
    # 只计算合并树，不在任一工作区留下冲突文件。
    try:
        git(repo, "merge-tree", "--write-tree", target, commit)
    except RuntimeError:
        raise RuntimeError(f"{label}合并预检失败，请检查冲突及 Git 版本。") from None


def check_push(app):
    hook = app / ".githooks/pre-push"
    if (git(app, "config", "--default", "", "--get", "core.hooksPath") != ".githooks"
            or not hook.is_file() or not os.access(hook, os.X_OK)):
        raise RuntimeError("请在小程序目录运行 npm run hooks:install 并确认 .githooks/pre-push 可执行。")


def require_github():
    try:
        subprocess.run(["gh", "auth", "status", "--active", "--hostname", "github.com"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True, timeout=30)
    except (OSError, subprocess.SubprocessError):
        raise RuntimeError("请检查 gh 安装、GitHub 登录状态和网络。") from None


def merge(root, tree, app, name):
    if branch(root) != BASE:
        raise RuntimeError(f"请先在主目录检出 {BASE}。")
    require_clean(tree, "主项目开发分支")
    require_clean(app, "小程序")
    server = git(tree, "rev-parse", "HEAD")
    server_pending = ahead(root, "HEAD", server)
    if server_pending:
        require_clean(root, "主目录")
        check_conflicts(root, "HEAD", server, "主项目")
    child = git(app, "rev-parse", "HEAD")
    fetch_main(app)
    child_pending = ahead(app, APP_BASE, child)
    if child_pending:
        check_push(app)
        check_conflicts(app, APP_BASE, child, "小程序")
        require_github()
        push = ("--no-follow-tags", "origin", f"{child}:refs/heads/{name}")
        git(app, "push", "--dry-run", *push)
    if server_pending:
        if branch(root) != BASE:
            raise RuntimeError("预检期间主目录已切换分支，请重新检查。")
        git(root, "merge", "--no-ff", "--commit", "--no-autostash", "--no-overwrite-ignore",
            "-m", f"chore: merge {branch(tree)} into {BASE}", server)
    if ahead(root, f"refs/heads/{BASE}", server):
        raise RuntimeError("主项目合并结果未确认，请先检查本地 egg-dev。")
    print(f"主项目已合入本地 {BASE}，未推送主项目。")
    if not child_pending:
        print("小程序没有待合入的提交，已跳过。")
        return
    # 只推预检时的提交。失败后保留两棵工作树，重跑时已合入的部分会跳过。
    git(app, "push", *push)
    merge_pr(name, child)
    fetch_main(app)
    if ahead(app, APP_BASE, child):
        raise RuntimeError("尚未在远端 main 确认小程序提交，请检查 PR 后重试。")
    print("已确认小程序提交通过 PR 合入远端 main。")


def archive(tree, src, app):
    require_clean(tree, "主项目开发分支")
    require_clean(app, "小程序")
    if ahead(tree, f"refs/heads/{BASE}"):
        raise RuntimeError(f"主项目还有未合入 {BASE} 的提交。")
    fetch_main(app)
    if ahead(app, APP_BASE):
        raise RuntimeError("小程序还有未推送或未合入远端 main 的提交，请先完成联动合并。")
    # 仅注销已合入的子工作树，不强制删除分支。外层工作树由 Orca 负责。
    git(src, "worktree", "remove", str(app))
    print("已清理小程序工作树，保留本地分支。")


def main(action):
    tree = Path.cwd()
    root = common(tree).parent
    src, app = root / MINI, tree / MINI
    if action == "status":
        status(tree, "主项目", f"refs/heads/{BASE}")
        if (app / ".git").exists():
            status(app, "小程序", APP_BASE)
        else:
            print("小程序工作树尚未创建。")
        return
    if tree == root or not (tree / ".git").is_file() or common(tree) != root / ".git":
        raise RuntimeError("请在主项目的功能工作树根目录运行。")
    for key, path in (("ORCA_ROOT_PATH", root), ("ORCA_WORKTREE_PATH", tree)):
        if os.getenv(key) and Path(os.environ[key]).resolve() != path:
            raise RuntimeError(f"{key} 与 Git 工作树路径不符。")
    if action == "archive" and not os.path.lexists(app):
        print("无小程序工作树，跳过清理。")
        return
    if action == "setup":
        name = "orca/" + branch(tree)
        check_pair(tree, src, app, name)
        setup(src, app, name)
        return
    if not app.exists():
        raise RuntimeError("请先运行 bash scripts/orca-setup.sh 创建小程序工作树。")
    # 不同功能分支共享本地 egg-dev，串行合并并阻止中途清理工作树。
    with (root / ".git/orca-worktree.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("另一工作树正在合并或归档，请稍后再试。") from None
        name = "orca/" + branch(tree)
        check_pair(tree, src, app, name)
        if action == "merge":
            merge(root, tree, app, name)
        else:
            archive(tree, src, app)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("setup", "status", "merge", "archive"))
    args = parser.parse_args()
    try:
        main(args.action)
    except RuntimeError as error:
        sys.exit(f"操作已停止。{error}")
    except OSError:
        sys.exit("操作已停止。请检查 Git 安装和工作树文件权限。")
