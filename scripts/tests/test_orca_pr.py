"""通过模拟 gh 命令验证 PR 行为，测试不会访问远程仓库。"""

import json
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from orca_pr import merge_pr


REPO = "github.com/haixinke/egg-miniprogram"
BRANCH = "orca/feat/login"
SHA = "b" * 40
READY = {
    "number": 42,
    "headRefName": BRANCH,
    "headRefOid": SHA,
    "baseRefName": "main",
    "isCrossRepository": False,
    "isDraft": False,
    "mergeStateStatus": "CLEAN",
    "reviewDecision": "",
    "statusCheckRollup": [],
}


def ok(value=""):
    return subprocess.CompletedProcess(["gh"], 0, stdout=json.dumps(value))


class PullRequestTest(unittest.TestCase):
    def setUp(self):
        gh = patch("subprocess.run")
        self.gh = gh.start()
        self.addCleanup(gh.stop)

    def commands(self, operation):
        return [
            call.args[0] for call in self.gh.call_args_list
            if call.args[0][:3] == ["gh", "pr", operation]
        ]

    def test_reuses_ready_pr_and_pins_merge_to_local_commit(self):
        self.gh.side_effect = [ok([READY]), ok()]
        merge_pr(BRANCH, SHA)
        self.assertFalse(self.commands("create"))
        self.assertEqual(self.commands("merge"), [
            ["gh", "pr", "merge", "--repo", REPO, "42", "--merge", "--match-head-commit", SHA]
        ])

    def test_creates_missing_pr_and_rechecks_head_before_merging(self):
        for current in (SHA, "c" * 40):
            with self.subTest(head=current):
                self.gh.reset_mock()
                self.gh.side_effect = [ok([]), ok(), ok([{**READY, "headRefOid": current}]), ok()]
                if current == SHA:
                    merge_pr(BRANCH, SHA)
                else:
                    with self.assertRaises(RuntimeError):
                        merge_pr(BRANCH, SHA)
                create, = self.commands("create")
                self.assertEqual(create[create.index("--repo") + 1], REPO)
                self.assertEqual(create[create.index("--base") + 1], "main")
                self.assertEqual(create[create.index("--head") + 1], BRANCH)
                self.assertEqual(bool(self.commands("merge")), current == SHA)

    def test_rejects_ambiguous_or_unrelated_pull_requests(self):
        for rows in ([READY, READY], [{**READY, "isCrossRepository": True}],
                     [{**READY, "baseRefName": "dev"}], [{**READY, "headRefName": "other"}]):
            with self.subTest(rows=rows), self.assertRaises(RuntimeError):
                self.gh.return_value = ok(rows)
                merge_pr(BRANCH, SHA)
        self.assertFalse(self.commands("create"))
        self.assertFalse(self.commands("merge"))

    def test_blocks_draft_conflict_review_and_unsuccessful_checks(self):
        for override in (
            {"isDraft": True}, {"mergeStateStatus": "DIRTY"}, {"mergeStateStatus": "BLOCKED"},
            {"reviewDecision": "CHANGES_REQUESTED"}, {"reviewDecision": "REVIEW_REQUIRED"},
            {"statusCheckRollup": [{"state": "PENDING"}]},
            {"statusCheckRollup": [{"status": "COMPLETED", "conclusion": "FAILURE"}]},
            {"statusCheckRollup": [{"status": "IN_PROGRESS", "conclusion": ""}]},
            {"statusCheckRollup": None},
        ):
            with self.subTest(override=override), self.assertRaises(RuntimeError):
                self.gh.return_value = ok([{**READY, **override}])
                merge_pr(BRANCH, SHA)
        self.assertFalse(self.commands("merge"))

    @patch("time.sleep")
    def test_waits_for_github_to_compute_mergeability(self, sleep):
        checks = [{"state": "SUCCESS"}, {"status": "COMPLETED", "conclusion": "SUCCESS"}]
        self.gh.side_effect = [
            ok([{**READY, "mergeStateStatus": "UNKNOWN"}]),
            ok([{**READY, "reviewDecision": "APPROVED", "statusCheckRollup": checks}]), ok(),
        ]
        merge_pr(BRANCH, SHA)
        self.assertEqual(len(self.commands("merge")), 1)

    @patch("time.sleep")
    def test_unknown_state_never_merges(self, sleep):
        self.gh.return_value = ok([{**READY, "mergeStateStatus": "UNKNOWN"}])
        with self.assertRaises(RuntimeError):
            merge_pr(BRANCH, SHA)
        self.assertFalse(self.commands("merge"))

    def test_handles_gh_errors_without_echoing_output(self):
        for failure in (
            FileNotFoundError("private data"),
            subprocess.TimeoutExpired("private data", 60),
            subprocess.CalledProcessError(1, "gh", stderr="private data"),
            subprocess.CompletedProcess(["gh"], 0, stdout="private data"),
        ):
            with self.subTest(failure=type(failure)):
                self.gh.side_effect = [failure]
                with self.assertRaises(RuntimeError) as error:
                    merge_pr(BRANCH, SHA)
                self.assertNotIn("private data", str(error.exception))
        self.assertFalse(self.commands("merge"))
