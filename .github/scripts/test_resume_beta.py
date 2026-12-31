import hashlib
import tempfile
import unittest
from argparse import Namespace
from pathlib import Path
from unittest.mock import patch

from resume_beta import (download, draft_asset, mac_queue_expired, remove_staging, resume,
                         validate_run, validate_tree)


class ResumeBetaTest(unittest.TestCase):
    def setUp(self):
        self.run = {
            "path": ".github/workflows/release.yml", "event": "workflow_dispatch",
            "head_repository": {"full_name": "Voghost/JLShell"}, "head_branch": "beta",
            "display_title": "beta v0.3.6 · beta", "head_sha": "a" * 40,
            "status": "completed", "conclusion": "failure",
        }
        self.jobs = [
            {"name": "Validate notes and audit changes", "conclusion": "success"},
            {"name": "Build Windows (zip + msi)", "conclusion": "success"},
            {"name": "Build Linux (tar.gz + deb + AppImage)", "conclusion": "success"},
            {"name": "Build macOS (runner native architecture)", "conclusion": "cancelled"},
            {"name": "Create Release", "conclusion": "skipped"},
            {"name": "Upload OSS and Notify Website", "conclusion": "skipped"},
        ]

    def queued_jobs(self):
        return [dict(self.jobs[0], completed_at="1970-01-01T00:01:00Z"),
                dict(self.jobs[3], status="queued", conclusion=None, runner_id=0,
                     created_at="1970-01-01T00:00:10Z")]

    def test_five_minutes_count_from_eligibility_or_later_job_creation(self):
        jobs = self.queued_jobs()
        self.assertFalse(mac_queue_expired(jobs, 359))
        self.assertTrue(mac_queue_expired(jobs, 360))
        jobs[1]["created_at"] = "1970-01-01T00:02:00Z"
        self.assertFalse(mac_queue_expired(jobs, 419))
        self.assertTrue(mac_queue_expired(jobs, 420))

    def test_no_early_build_for_running_assigned_or_unvalidated_jobs(self):
        validation, mac = self.queued_jobs()
        for change in ({"status": "in_progress"}, {"status": "completed"}, {"runner_id": 321}):
            self.assertFalse(mac_queue_expired([validation, mac | change], 999))
        self.assertFalse(mac_queue_expired([mac], 999))
        self.assertFalse(mac_queue_expired([validation], 999))

    @patch("resume_beta.time.sleep")
    @patch("resume_beta.subprocess.run")
    @patch("resume_beta.local_package")
    @patch("resume_beta.api")
    def test_queue_prebuild_only_once_and_no_duplicate_cloud_release(self, api, package, command, sleep):
        active = dict(self.run, status="in_progress", conclusion=None)
        package.return_value = Path("/tmp/test-mac")
        args = Namespace(run_id=123, version="0.3.6", publish=True, directory=None)
        api.side_effect = [active, {"jobs": self.queued_jobs()}, active, dict(self.run, conclusion="success")]
        resume(args)
        package.assert_called_once_with(args.version, self.run["head_sha"])
        self.assertEqual(args.directory, package.return_value)
        self.assertEqual(command.call_count, 2)  # fetch and verify commit ancestry only

    @patch("resume_beta.watch", return_value="success")
    def test_no_queue_hook_for_checks_or_existing_directory(self, watch):
        for publish, directory in ((False, None), (True, Path("/tmp/existing"))):
            resume(Namespace(run_id=123, version="0.3.6", publish=publish, directory=directory))
            watch.assert_called_with(123, None)

    def test_mac_failure_or_cancellation_returns_original_commit(self):
        for result in ("failure", "cancelled"):
            with self.subTest(result=result):
                self.jobs[3]["conclusion"] = result
                self.assertEqual(validate_run(self.run, self.jobs, "0.3.6"), self.run["head_sha"])

    def test_other_failures_and_previous_publication_block_recovery(self):
        for job in self.jobs:
            if job["conclusion"] == "cancelled":
                continue
            with self.subTest(job=job["name"]), self.assertRaises(ValueError):
                changed = "success" if job["conclusion"] == "skipped" else "failure"
                jobs = [dict(j, conclusion=changed) if j is job else j for j in self.jobs]
                validate_run(self.run, jobs, "0.3.6")

    def test_missing_jobs_and_incomplete_runs_are_rejected(self):
        with self.assertRaises(ValueError):
            validate_run(self.run, self.jobs[1:], "0.3.6")
        with self.assertRaises(ValueError):
            validate_run(dict(self.run, status="queued"), self.jobs, "0.3.6")

    def test_wrong_source_is_rejected(self):
        for change in ({"head_branch": "main"}, {"head_repository": {"full_name": "fork/JLShell"}},
                       {"event": "pull_request"}, {"path": ".github/workflows/preview.yml"},
                       {"head_sha": "abcdef0"}, {"display_title": "beta v0.3.6 · beta · build only"}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                validate_run(self.run | change, self.jobs, "0.3.6")

    def test_version_must_match(self):
        with self.assertRaises(ValueError):
            validate_run(self.run, self.jobs, "0.3.7")

    @patch("resume_beta.subprocess.run")
    def test_actions_artifacts_and_release_assets_use_distinct_media_types(self, command):
        def respond(args, stdout, check):
            stdout.write(b"payload")

        command.side_effect = respond
        with tempfile.TemporaryDirectory() as tmp:
            for endpoint, media in (("actions/artifacts/1/zip", "application/json"),
                                    ("releases/assets/2", "application/octet-stream")):
                download(endpoint, Path(tmp) / endpoint.split("/")[-1], hashlib.sha256(b"payload").hexdigest())
                self.assertIn("Accept: " + media, command.call_args.args[0])

    @patch("resume_beta.api")
    def test_existing_tag_or_release_blocks_dispatch(self, api):
        for replies in (([{"ref": "refs/tags/v0.3.6"}],), ([], [[{"tag_name": "v0.3.6"}]])):
            api.side_effect = replies
            with self.assertRaises(ValueError):
                draft_asset(123, "0.3.6", self.run["head_sha"])

    @patch("resume_beta.subprocess.run")
    @patch("resume_beta.api")
    def test_only_our_unchanged_staging_draft_is_removed_after_publication(self, api, command):
        asset = {"name": "JLShell-0.3.6-mac.zip", "id": 12, "digest": "sha256:test"}
        sha = self.run["head_sha"]
        published = {"draft": False, "prerelease": True, "assets": [dict(asset, id=15)]}
        draft = {"draft": True, "tag_name": "mac-fallback-123", "target_commitish": sha, "assets": [asset]}
        api.side_effect = [published, [dict(draft, id=1, draft=False), dict(draft, id=2, target_commitish="main"),
                                      dict(draft, id=3, assets=[]), dict(draft, id=4)]]
        remove_staging(123, "0.3.6", sha, asset)
        command.assert_called_once_with(["gh", "api", "-X", "DELETE", "repos/Voghost/JLShell/releases/4"], check=True)

    def test_identical_tree_or_recovery_changes_are_allowed(self):
        validate_tree([])
        validate_tree([".github/workflows/release.yml", ".github/scripts/resume_beta.py",
                       ".github/scripts/package_release_mac_local.sh", "docs/beta-macos-fallback.md"])

    def test_product_and_unrelated_files_are_rejected(self):
        for path in ("app/src/main/java/com/jlshell/app/Launcher.java", "pom.xml",
                     ".github/scripts/slim_distribution.py", ".github/release-notes/0.3.6.md"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                validate_tree([".github/workflows/release.yml", path])
