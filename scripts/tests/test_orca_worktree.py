"""在临时 Git 仓库中验证 Orca 的公开命令，不访问真实 GitHub。"""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
MINI = Path("main/egg-miniprogram")


class WorktreeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="orca test ")
        self.addCleanup(tmp.cleanup)
        folder = Path(tmp.name).resolve()
        self.root = folder / "主仓库"
        self.feature = folder / "new worktree"
        self.src = self.root / MINI
        self.app = self.feature / MINI
        self.remote = folder / "remote.git"
        # 隔离全局 Git 配置和身份，SSH 仅将固定 GitHub 地址映射到本地裸仓库。
        ssh = folder / "ssh"
        ssh.write_text("""#!/bin/sh
case "$*" in
  *git-upload-pack*) exec git-upload-pack "$TEST_REMOTE" ;;
  *git-receive-pack*) exec git-receive-pack "$TEST_REMOTE" ;;
  *) exit 1 ;;
esac
""")
        ssh.chmod(0o755)
        self.gh = folder / "gh"
        self.gh.write_text("#!/bin/sh\ntouch \"$HOME/gh-called\"\nexit 1\n")
        self.gh.chmod(0o755)
        self.env = {
            "PATH": str(folder) + os.pathsep + os.environ["PATH"],
            "HOME": str(folder),
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_AUTHOR_NAME": "Test", "GIT_COMMITTER_NAME": "Test",
            "GIT_AUTHOR_EMAIL": "test@example.invalid", "GIT_COMMITTER_EMAIL": "test@example.invalid",
            "GIT_SSH": str(ssh), "GIT_SSH_VARIANT": "ssh", "GIT_ALLOW_PROTOCOL": "ssh:file",
            "TEST_REMOTE": str(self.remote),
            **{k: v for k, v in os.environ.items() if k.startswith("COVERAGE_")},
        }
        self.git(folder, "init", "-b", "egg-dev", str(self.root))
        self.commit(self.root, ".gitignore", "main/egg-miniprogram/\n")
        self.git(self.root, "worktree", "add", "-b", "feat/login", str(self.feature))
        self.src.mkdir(parents=True)
        self.git(self.src, "init", "-b", "main")
        hook = self.src / ".githooks/pre-push"
        hook.parent.mkdir()
        hook.write_text("#!/bin/sh\nexit 0\n")
        hook.chmod(0o755)
        self.git(self.src, "config", "core.hooksPath", ".githooks")
        self.commit(self.src, "app", "main")
        self.git(folder, "clone", "--bare", str(self.src), str(self.remote))
        self.git(self.src, "remote", "add", "origin", "git@github.com:haixinke/egg-miniprogram.git")
        self.git(self.src, "switch", "-c", "chore/protect-main")
        (self.src / "app").write_text("原目录未提交的修改")

    def git(self, cwd, *args):
        return subprocess.check_output(
            ["git", *args], cwd=cwd, env=self.env, stderr=subprocess.PIPE, text=True
        ).strip()

    def commit(self, cwd, name, content):
        (cwd / name).write_text(content)
        self.git(cwd, "add", ".")
        self.git(cwd, "commit", "-m", "test: " + name)
        return self.git(cwd, "rev-parse", "HEAD")

    def command(self, action, ok=True, cwd=None, **env):
        result = subprocess.run(
            ["bash", str(SCRIPTS / f"orca-{action}.sh")], cwd=cwd or self.feature,
            env={**self.env, **env}, text=True, capture_output=True,
        )
        output = result.stdout + result.stderr
        self.assertEqual(result.returncode == 0, ok, output)
        return output

    def test_setup_creates_independent_checkout_and_can_be_retried(self):
        self.command("setup", ORCA_ROOT_PATH=str(self.root), ORCA_WORKTREE_PATH=str(self.feature))
        self.assertEqual(self.git(self.app, "branch", "--show-current"), "orca/feat/login")
        self.assertEqual((self.app / "app").read_text(), "main")
        self.assertEqual(self.git(self.app, "for-each-ref", "--format=%(upstream)",
                                  "refs/heads/orca/feat/login"), "")
        head = self.commit(self.app, "app", "新功能")
        self.assertEqual(self.git(self.feature, "status", "--porcelain"), "")
        self.commit(self.feature, "server", "新接口")
        self.command("setup")
        self.assertEqual(self.git(self.app, "rev-parse", "HEAD"), head)
        self.assertEqual((self.src / "app").read_text(), "原目录未提交的修改")
        self.assertFalse((self.root / "server").exists())

    def test_setup_rejects_unrelated_repo_or_link_and_mismatched_orca_paths(self):
        self.command("setup", ok=False, ORCA_ROOT_PATH=str(self.feature))
        self.command("setup", ok=False, ORCA_WORKTREE_PATH=str(self.root))
        self.app.parent.mkdir()
        self.app.symlink_to(self.src, target_is_directory=True)
        self.command("setup", ok=False)
        self.app.unlink()
        self.git(self.feature, "init", "-b", "orca/feat/login", str(self.app))
        self.command("setup", ok=False)
        self.assertTrue((self.app / ".git").is_dir())

    def test_status_is_read_only_and_shows_each_repository(self):
        self.command("setup")
        (self.app / "extra").touch()
        report = self.command("status")
        self.assertIn("feat/login", report)
        self.assertIn("orca/feat/login", report)
        self.assertIn("未提交", report)
        self.assertIn("egg-dev", self.command("status", cwd=self.root))
        self.assertFalse((self.gh.parent / "gh-called").exists())

    def test_merge_server_only_with_diverged_base_and_retry(self):
        self.command("setup")
        feature = self.commit(self.feature, "server", "接口")
        base = self.commit(self.root, "other", "并行功能")
        self.command("merge")
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD^1"), base)
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD^2"), feature)
        result = self.git(self.root, "rev-parse", "HEAD")
        self.command("merge")
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD"), result)
        self.assertFalse((self.gh.parent / "gh-called").exists())
        self.assertEqual(self.git(self.remote, "branch", "--list", "orca/*"), "")

    def test_setup_rejects_wrong_remote_without_showing_it(self):
        self.git(self.src, "remote", "set-url", "origin", "https://example.invalid/test-marker")
        output = self.command("setup", ok=False)
        self.assertIn("origin", output)
        self.assertNotIn("test-marker", output)

    def test_setup_does_not_reuse_existing_branch_or_wrong_checkout(self):
        self.command("setup", ok=False, cwd=self.root)
        self.git(self.src, "branch", "orca/feat/login")
        self.command("setup", ok=False)
        self.assertFalse(self.app.exists())
        self.git(self.feature, "switch", "--detach")
        self.command("setup", ok=False)

    def test_preflight_stops_on_dirty_trees_or_wrong_base(self):
        self.command("setup")
        self.commit(self.feature, "server", "准备合并")
        base = self.git(self.root, "rev-parse", "HEAD")
        for directory in (self.app, self.feature, self.root):
            with self.subTest(directory=directory):
                extra = directory / "extra"
                extra.touch()
                self.assertIn("未提交", self.command("merge", ok=False))
                extra.unlink()
        self.git(self.root, "switch", "-c", "other")
        self.command("merge", ok=False)
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD"), base)

    def test_server_conflict_does_not_leave_a_merge_in_progress(self):
        self.command("setup")
        self.commit(self.root, "server", "另一个功能")
        self.commit(self.feature, "server", "本次功能")
        self.assertIn("冲突", self.command("merge", ok=False))
        self.assertEqual(self.git(self.root, "status", "--porcelain"), "")
        self.assertFalse((self.root / ".git/MERGE_HEAD").exists())

    def test_mini_program_conflict_stops_before_server_merge(self):
        self.command("setup")
        self.commit(self.feature, "server", "本次功能")
        self.commit(self.app, "app", "修改")
        other = self.gh.parent / "other"
        self.git(self.root, "clone", str(self.remote), str(other))
        self.commit(other, "app", "冲突")
        self.git(other, "push", "origin", "main")
        self.assertIn("冲突", self.command("merge", ok=False))
        self.assertFalse((self.root / "server").exists())

    def test_hook_required_and_push_url_checked_before_merging(self):
        self.command("setup")
        self.commit(self.feature, "server", "本次功能")
        self.commit(self.app, "app", "修改")
        self.git(self.app, "config", "core.hooksPath", "wrong")
        self.assertIn(".githooks", self.command("merge", ok=False))
        self.git(self.app, "config", "core.hooksPath", ".githooks")
        self.git(self.app, "remote", "set-url", "--push", "origin", "git@github.com:other/test.git")
        self.assertIn("origin", self.command("merge", ok=False))
        self.assertFalse((self.root / "server").exists())

    def install_fake_github(self):
        # 模拟 GitHub 的 PR 元数据和服务端合并，只有模拟服务能更新裸仓库 main。
        self.gh.write_text("""#!/usr/bin/env python3
import json, os, subprocess, sys
from pathlib import Path

def git(*args):
    return subprocess.check_output(["git", *args], cwd=os.environ["TEST_REMOTE"], text=True).strip()

action = sys.argv[2]
if sys.argv[1:3] == ["auth", "status"]:
    sys.exit(0)
pr = Path.home() / "pr"
ref = "orca/feat/login"
if action == "create":
    pr.touch(exist_ok=False)
elif action == "list":
    print(json.dumps([dict(number=42, headRefName=ref, headRefOid=git("rev-parse", ref),
        baseRefName="main", isCrossRepository=False, isDraft=False, reviewDecision="",
        mergeStateStatus=os.getenv("PR_STATE", "CLEAN"), statusCheckRollup=[])] if pr.exists() else []))
elif action == "merge":
    head = git("rev-parse", ref)
    assert sys.argv[sys.argv.index("--match-head-commit") + 1] == head
    if not os.getenv("PENDING_MERGE"):
        tree = git("merge-tree", "--write-tree", "main", head)
        commit = git("commit-tree", tree, "-p", "main", "-p", head, "-m", "Merge PR")
        git("update-ref", "refs/heads/main", commit)
        pr.unlink()
else:
    sys.exit(1)
""")

    def test_paired_merge_reuses_pending_pr_and_verifies_remote_before_success(self):
        self.command("setup")
        self.install_fake_github()
        self.commit(self.feature, "server", "接口")
        head = self.commit(self.app, "app", "小程序")
        main = self.git(self.remote, "rev-parse", "main")
        output = self.command("merge", ok=False, PR_STATE="BLOCKED")
        self.assertIn("#42", output)
        self.assertEqual(self.git(self.remote, "rev-parse", "orca/feat/login"), head)
        self.assertEqual((self.root / "server").read_text(), "接口")
        parent = self.git(self.root, "rev-parse", "HEAD")
        self.command("merge", ok=False, PENDING_MERGE="1")
        self.assertEqual(self.git(self.remote, "rev-parse", "main"), main)
        self.command("merge")
        self.assertEqual(self.git(self.remote, "rev-parse", "main^2"), head)
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD"), parent)
        self.command("merge")
        self.assertFalse((self.gh.parent / "pr").exists())
        self.assertEqual((self.src / "app").read_text(), "原目录未提交的修改")

    def test_missing_github_login_stops_before_writing(self):
        self.command("setup")
        self.commit(self.feature, "server", "接口")
        self.commit(self.app, "app", "小程序")
        self.assertIn("gh", self.command("merge", ok=False))
        self.assertFalse((self.root / "server").exists())
        self.assertEqual(self.git(self.remote, "branch", "--list", "orca/*"), "")

    def test_archive_blocks_dirty_unpushed_and_pushed_but_unmerged_changes(self):
        self.command("setup")
        (self.app / "new").touch()
        self.assertIn("未提交", self.command("archive", ok=False))
        head = self.commit(self.app, "new", "内容")
        self.assertIn("main", self.command("archive", ok=False))
        self.git(self.app, "push", "origin", "HEAD:refs/heads/orca/feat/login")
        self.assertIn("main", self.command("archive", ok=False))
        self.assertEqual(self.git(self.app, "rev-parse", "HEAD"), head)
        self.install_fake_github()
        self.command("merge")
        self.command("archive")
        self.assertFalse(self.app.exists())
        self.assertNotIn(str(self.app), self.git(self.src, "worktree", "list", "--porcelain"))
        self.assertTrue(self.feature.exists())
        self.command("archive")

    def test_archive_skips_legacy_tree_and_preserves_unmerged_parent(self):
        self.command("archive")
        self.command("setup")
        self.commit(self.feature, "server", "未合并")
        self.command("archive", ok=False)
        self.assertTrue(self.app.exists())
        self.command("merge")
        self.command("archive")
        self.assertFalse(self.app.exists())

    def test_archive_cannot_remove_a_different_or_primary_worktree(self):
        self.command("archive", ok=False, cwd=self.root)
        self.command("setup")
        self.git(self.app, "switch", "-c", "other")
        self.command("archive", ok=False)
        self.assertTrue(self.app.exists())
        self.assertTrue(self.src.exists())

    def test_rejected_push_is_detected_before_server_merge(self):
        self.command("setup")
        self.install_fake_github()
        self.commit(self.feature, "server", "接口")
        (self.app / ".githooks/pre-push").write_text("#!/bin/sh\nexit 1\n")
        self.commit(self.app, "app", "修改")
        self.command("merge", ok=False)
        self.assertFalse((self.root / "server").exists())
        self.assertEqual(self.git(self.remote, "branch", "--list", "orca/*"), "")

    def test_merge_does_not_inherit_no_commit(self):
        self.command("setup")
        self.git(self.root, "config", "branch.egg-dev.mergeOptions", "--no-commit")
        head = self.commit(self.feature, "server", "本次功能")
        self.command("merge")
        self.assertEqual(self.git(self.root, "rev-parse", "HEAD^2"), head)

    def test_blocks_concurrent_merge_and_archive(self):
        import fcntl

        self.command("setup")
        with (self.root / ".git/orca-worktree.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            self.assertIn("正在", self.command("merge", ok=False))
            self.assertIn("正在", self.command("archive", ok=False))
        self.assertTrue(self.app.exists())

    def test_yaml_lifecycle_runs_with_a_real_checkout(self):
        import shutil
        import yaml

        config = SCRIPTS.parent / "orca.yaml"
        rules = yaml.safe_load(config.read_text())
        self.assertEqual(rules["setupAgentStartupPolicy"], "wait-for-setup")
        self.assertIn("main/xiaozhi-server/venv", rules["worktree"]["sharedDirectories"])
        self.assertIn("main/manager-web/node_modules", rules["worktree"]["sharedDirectories"])
        (self.root / "scripts").mkdir()
        for file in (*SCRIPTS.glob("orca-*.sh"), *SCRIPTS.glob("orca_*.py")):
            if file.name != "orca-archive.sh":
                shutil.copy(file, self.root / "scripts")
        self.commit(self.root, "orca.yaml", config.read_text())
        tree = self.gh.parent / "Orca 临时工作树"
        self.git(self.root, "worktree", "add", "-b", "feat/orca", str(tree))
        subprocess.run(["bash", "-ec", rules["scripts"]["setup"]], cwd=tree, check=True,
                       env={**self.env, "ORCA_WORKTREE_PATH": str(tree), "ORCA_ROOT_PATH": str(self.root)})
        self.assertEqual(self.git(tree / MINI, "branch", "--show-current"), "orca/feat/orca")
        # 旧工作树可能没有归档脚本，归档命令应使用主目录版本。
        shutil.copy(SCRIPTS / "orca-archive.sh", self.root / "scripts")
        subprocess.run(["bash", "-ec", rules["scripts"]["archive"]], cwd=tree, check=True,
                       env=self.env)
        self.assertFalse((tree / MINI).exists())
        self.git(self.root, "worktree", "remove", str(tree))

    def test_missing_checkout_does_not_let_git_fall_back_to_server(self):
        self.assertIn("尚未创建", self.command("status"))
        self.assertIn("setup", self.command("merge", ok=False))
        self.src.rename(self.src.with_name("backup"))
        self.assertIn("克隆", self.command("setup", ok=False))
        self.assertFalse(self.app.exists())

    def test_invalid_local_path_shaped_like_remote_is_rejected(self):
        self.git(self.src, "remote", "set-url", "origin", "git@github.com/haixinke/egg-miniprogram")
        self.assertIn("origin", self.command("setup", ok=False))

    def test_clean_but_unfinished_git_operation_blocks_cleanup(self):
        self.command("setup")
        gitdir = Path(self.git(self.app, "rev-parse", "--absolute-git-dir"))
        (gitdir / "MERGE_HEAD").write_text(self.git(self.app, "rev-parse", "HEAD") + "\n")
        self.assertIn("未完成", self.command("archive", ok=False))
        self.assertTrue(self.app.exists())
