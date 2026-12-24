import hashlib
import io
import json
import tempfile
import threading
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock

import upload_release_oss as release


class ReleaseUploadTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.artifacts = self.root / "artifacts"
        self.artifacts.mkdir()
        self.env = {
            "VERSION": "1.2.3",
            "RELEASE_CHANNEL": "beta",
            "RELEASE_UPDATE_TYPE": "jar",
            "RELEASE_ASSET_VISIBLE": "true",
            "RELEASE_PUBLISH": "true",
            "OSS_ACCESS_KEY_ID": "test",
            "OSS_ACCESS_KEY_SECRET": "test",
            "JLSHELL_OSS_BUCKET": "packages",
            "JLSHELL_OSS_PUBLIC_BASE_URL": "https://cdn.example/",
            "JLSHELL_OSS_RELEASE_PREFIX": "/desktop/",
            "JLSHELL_OSS_UPLOAD_WORKERS": "3",
        }
        metadata = {"title": "1.2.3", "summary": "更新", "releaseNotes": "notes", "releaseUrl": "release"}
        (self.artifacts / "release-metadata.json").write_text(json.dumps(metadata))
        (self.artifacts / "mac-platform.json").write_text('{"arch":"arm64"}')
        self.files = [
            "jlshell-app-1.2.3.jar", "JLShell-1.2.3-mac.zip", "JLShell-1.2.3-linux-x64.tar.gz",
            "JLShell-1.2.3-linux-x64.deb", "JLShell-1.2.3-linux-x86_64.AppImage",
            "JLShell-1.2.3-win-x64.zip", "JLShell-1.2.3-win-x64.msi",
        ]
        for name in self.files:
            (self.artifacts / name).write_bytes(name.encode() * (65536 if name.endswith(".jar") else 1))
        self.sdk = Mock()
        self.put = self.sdk.Bucket.return_value.put_object_from_file

    def publish(self):
        with redirect_stdout(io.StringIO()):
            release.publish(self.sdk, self.env, self.root)
        return [json.loads((self.root / file).read_text(encoding="utf-8"))
                for file in ("oss-upload-manifest.json", "release-action-payload.json")]

    def test_parallel_uploads_share_one_jar_and_preserve_metadata_order(self):
        gate = threading.Barrier(3, timeout=5)
        lock = threading.Lock()
        workers, requests = set(), {}

        def put(key, path, headers):
            with lock:
                workers.add(threading.get_ident())
                requests[key] = headers["Content-Type"]
            if Path(path).name in self.files[:3]:
                gate.wait()

        self.put.side_effect = put
        manifest, payload = self.publish()
        self.assertEqual(len(workers), 3)
        self.assertEqual(self.put.call_count, 7)
        self.assertEqual(self.sdk.Bucket.call_count, 7)
        self.sdk.ObjectIterator.assert_not_called()
        self.assertEqual(list(manifest["objects"]), self.files)
        self.assertEqual(manifest["retention"]["keptVersions"], ["1.2.3"])
        self.assertEqual(payload["channel"], "beta")
        self.assertTrue(payload["publish"])
        self.assertFalse(payload["requiresFullInstaller"])
        assets = payload["assets"]
        self.assertEqual([a["fileName"] for a in assets], [self.files[0]] * 2 + self.files)
        self.assertEqual([a["os"] for a in assets[:3]], ["windows", "linux", "mac"])
        self.assertEqual(assets[3]["arch"], "arm64")
        self.assertEqual(requests["desktop/beta/1.2.3/" + self.files[2]], "application/gzip")
        for item in assets:
            name = item["fileName"]
            data = (self.artifacts / name).read_bytes()
            key = f"desktop/beta/1.2.3/{name}"
            self.assertIn(key, requests)
            self.assertTrue(item["visible"])
            self.assertEqual(item["url"], "https://cdn.example/" + key)
            self.assertEqual(item["size"], len(data))
            self.assertEqual(item["sha256"], hashlib.sha256(data).hexdigest())
            self.assertEqual(manifest["objects"][name], {k: item[k] for k in ("url", "size", "sha256")})

    def test_recovery_never_overwrites_oss(self):
        self.env["RELEASE_MAC_FALLBACK"] = "123:sha"
        self.publish()
        for call in self.put.call_args_list:
            self.assertEqual(call.kwargs["headers"]["x-oss-forbid-overwrite"], "true")

    def test_stable_prunes_only_after_all_uploads(self):
        self.env.update(RELEASE_CHANNEL="stable", JLSHELL_OSS_UPLOAD_WORKERS="1")

        def objects(bucket, prefix):
            self.assertEqual(self.put.call_count, 7)
            self.assertEqual(prefix, "desktop/")
            return [SimpleNamespace(key=prefix + name + "/file")
                    for name in ["1.2.3", "1.2.2", "1.2.1", "1.2.0", "beta", "other"]]

        self.sdk.ObjectIterator.side_effect = objects
        manifest, _ = self.publish()
        self.assertEqual(manifest["retention"]["deletedVersions"], ["1.2.0"])
        self.sdk.Bucket.return_value.batch_delete_objects.assert_called_once_with(["desktop/1.2.0/file"])

    def test_worker_failure_blocks_pruning_and_both_manifests(self):
        self.env["RELEASE_CHANNEL"] = "stable"

        def fail_one(key, path, headers):
            if key.endswith(".deb"):
                raise OSError("do not log raw SDK diagnostics")

        self.put.side_effect = fail_one
        with self.assertRaisesRegex(RuntimeError, "linux-x64.deb") as error:
            self.publish()
        self.assertNotIn("SDK diagnostics", str(error.exception))
        self.sdk.ObjectIterator.assert_not_called()
        self.assertFalse((self.root / "oss-upload-manifest.json").exists())
        self.assertFalse((self.root / "release-action-payload.json").exists())

    def test_missing_asset_stops_before_first_request(self):
        (self.artifacts / self.files[-1]).unlink()
        with self.assertRaisesRegex(SystemExit, "Missing release asset"):
            self.publish()
        self.put.assert_not_called()

    def test_worker_setting_is_bounded_and_optional(self):
        self.assertEqual(release.worker_count({}), 4)
        self.assertEqual(release.worker_count({"JLSHELL_OSS_UPLOAD_WORKERS": ""}), 4)
        for value in ["-1", "0", "9", "bad"]:
            with self.subTest(value=value), self.assertRaisesRegex(SystemExit, "JLSHELL_OSS_UPLOAD_WORKERS"):
                release.worker_count({"JLSHELL_OSS_UPLOAD_WORKERS": value})
