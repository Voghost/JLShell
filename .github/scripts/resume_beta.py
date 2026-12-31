#!/usr/bin/env python3
"""Watch a Beta release locally and supply only a failed macOS build to Actions."""
import argparse
import json
import os
import re
import shutil
import subprocess
import tempfile
import time
import zipfile
from datetime import datetime
from pathlib import Path

from verify_mac_fallback import check_hash, verify

REPO = "Voghost/JLShell"
ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ".github/workflows/release.yml"
MAC_JOB = "Build macOS (runner native architecture)"
VALIDATION_JOB = "Validate notes and audit changes"
MAC_QUEUE_SECONDS = 5 * 60
RECOVERY_FILES = {
    WORKFLOW, "docs/beta-macos-fallback.md",
    *(".github/scripts/" + f for f in (
        "resume_beta.py", "test_resume_beta.py", "package_release_mac_local.sh",
        "verify_mac_fallback.py", "test_verify_mac_fallback.py",
        "upload_release_oss.py", "test_upload_release_oss.py",
    )),
}


def validate_tree(changed):
    unexpected = set(changed) - RECOVERY_FILES
    if unexpected:
        raise ValueError(f"Beta product changed since the source build: {sorted(unexpected)}")


def validate_source(run, version):
    if (not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version)
            or run["path"] != WORKFLOW or run["event"] != "workflow_dispatch"
            or run["head_repository"]["full_name"] != REPO or run["head_branch"] != "beta"
            or run["display_title"] != f"beta v{version} · beta"
            or not re.fullmatch("[0-9a-f]{40}", run["head_sha"])):
        raise ValueError("Expected the original public Beta workflow for this version")


def validate_run(run, jobs, version):
    validate_source(run, version)
    if run["status"] != "completed" or run["conclusion"] != "failure":
        raise ValueError("Expected a failed public Beta source run for this version")
    expected = {
        VALIDATION_JOB: "success",
        "Build Windows (zip + msi)": "success",
        "Build Linux (tar.gz + deb + AppImage)": "success",
        "Create Release": "skipped",
        "Upload OSS and Notify Website": "skipped",
    }
    results = {j["name"]: j["conclusion"] for j in jobs}
    if (results.get(MAC_JOB) not in ("cancelled", "failure")
            or any(results.get(name) != status for name, status in expected.items())
            or any(status not in ("success", "skipped") for name, status in results.items()
                   if name != MAC_JOB)):
        raise ValueError(f"Only a macOS build failure can be recovered: {results}")
    return run["head_sha"]


def api(path, *args):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{REPO}/{path}", *args]))


def source(run_id, version, ref):
    base = f"actions/runs/{run_id}"
    run = api(base)
    sha = validate_run(run, api(base + "/jobs?per_page=100")["jobs"], version)
    subprocess.run(["git", "merge-base", "--is-ancestor", sha, ref], check=True)
    changed = subprocess.check_output(["git", "diff", "--no-renames", "--name-only", sha, ref], text=True)
    validate_tree(changed.splitlines())
    packages = {}
    for item in api(base + "/artifacts?per_page=100")["artifacts"]:
        name = item["name"]
        if name in ("win-packages", "linux-packages", "release-metadata"):
            if item["expired"] or item["workflow_run"]["head_sha"] != sha or name in packages:
                raise ValueError(f"Wrong, expired or duplicate artifact: {name}")
            packages[name] = item
    if len(packages) != 3:
        raise ValueError("Source run has missing artifacts")
    return sha, packages


def draft_asset(run_id, version, sha):
    tag = f"v{version}"
    if any(item["ref"] == f"refs/tags/{tag}" for item in api(f"git/matching-refs/tags/{tag}")):
        raise ValueError(f"Tag already exists: {tag}")
    drafts = []
    for page in api("releases?per_page=100", "--paginate", "--slurp"):
        for release in page:
            if release["tag_name"] == tag:
                raise ValueError(f"Release already exists: {tag}")
            if release["tag_name"] == f"mac-fallback-{run_id}":
                drafts.append(release)
    if not drafts:
        return None
    draft = drafts[0]
    if (len(drafts) != 1 or not draft["draft"] or draft["target_commitish"] != sha
            or len(draft["assets"]) != 1
            or draft["assets"][0]["name"] != f"JLShell-{version}-mac.zip"
            or draft["assets"][0]["state"] != "uploaded"):
        raise ValueError("Unexpected macOS staging release")
    return draft["assets"][0]


def download(path, dest, digest):
    # Release assets need the binary media type. Actions redirects a JSON API request to its ZIP.
    accept = "application/octet-stream" if path.startswith("releases/assets/") else "application/json"
    with dest.open("xb") as output:
        subprocess.run(["gh", "api", "-H", f"Accept: {accept}",
                        f"repos/{REPO}/{path}"], stdout=output, check=True)
    check_hash(dest, digest)


def restore_ci(packages, version, dest):
    expected = {
        "release-metadata": {"release-metadata.json", "release-notes.md", "release-change-summary.md",
                             "github-release-body.md"},
        "linux-packages": {f"JLShell-{version}-linux-{suffix}" for suffix in
                           ("x64.tar.gz", "x64.deb", "x86_64.AppImage")} | {f"jlshell-app-{version}.jar"},
        "win-packages": {f"JLShell-{version}-win-x64.{suffix}" for suffix in ("zip", "msi")},
    }
    with tempfile.TemporaryDirectory() as tmp:
        for name, item in packages.items():
            path = Path(tmp) / (name + ".zip")
            download(f"actions/artifacts/{item['id']}/zip", path, item["digest"].removeprefix("sha256:"))
            with zipfile.ZipFile(path) as archive:
                if sorted(archive.namelist()) != sorted(expected[name]):
                    raise ValueError(f"Unexpected files for {name}: {archive.namelist()}")
                for entry in archive.infolist():
                    if not entry.file_size:
                        raise ValueError(f"Empty file: {entry.filename}")
                    with archive.open(entry) as src, (dest / entry.filename).open("xb") as out:
                        shutil.copyfileobj(src, out)
    metadata = json.loads((dest / "release-metadata.json").read_text())
    if (metadata["title"] != f"JLShell v{version}"
            or metadata["releaseUrl"] != f"https://github.com/{REPO}/releases/tag/v{version}"):
        raise ValueError("Wrong release metadata")


def collect():
    env = os.environ
    spec = re.fullmatch(r"([1-9][0-9]*):([0-9a-f]{64})", env["MAC_FALLBACK"])
    if (not spec or env["GITHUB_REPOSITORY"] != REPO or env["GITHUB_REF"] != "refs/heads/beta"
            or env["RELEASE_CHANNEL"] != "beta" or env["RELEASE_BUILD_ONLY"] != "false"
            or env["RELEASE_UPDATE_TYPE"] != "full"):
        raise ValueError("Recovery is restricted to full Beta releases")
    run_id, digest = spec.groups()
    version = env["VERSION"]
    sha, packages = source(run_id, version, "HEAD")
    asset = draft_asset(run_id, version, sha)
    if not asset or asset["digest"] != "sha256:" + digest:
        raise ValueError("Missing draft or wrong macOS ZIP digest")
    dest = Path("artifacts")
    dest.mkdir()
    download(f"releases/assets/{asset['id']}", dest / asset["name"], digest)
    verify(dest, version, digest)
    restore_ci(packages, version, dest)
    with open(env["GITHUB_OUTPUT"], "a") as out:
        print(f"source_sha={sha}", file=out)
    print(f"Verified Beta {version} from run {run_id} at {sha}, local macOS SHA-256 {digest}")


def mac_queue_expired(jobs, now):
    # A GitHub job timeout starts only after a runner picks it up.
    by_name = {job["name"]: job for job in jobs}
    validation = by_name.get(VALIDATION_JOB, {})
    mac = by_name.get(MAC_JOB, {})
    if (validation.get("conclusion") != "success" or mac.get("status") != "queued"
            or mac.get("runner_id") or mac.get("runner_name")):
        return False
    # Exclude the upstream build even if GitHub created the whole graph at dispatch.
    times = [validation.get("completed_at"), mac.get("created_at") or mac.get("started_at")]
    stamps = [datetime.fromisoformat(t.replace("Z", "+00:00")).timestamp() for t in times if t]
    return bool(stamps) and now - max(stamps) >= MAC_QUEUE_SECONDS


def local_package(version, sha):
    directory = Path(tempfile.mkdtemp(prefix="jlshell-beta-"))
    print(f"Local output: {directory}", flush=True)
    subprocess.run(["bash", ".github/scripts/package_release_mac_local.sh", version, sha,
                    directory], check=True)
    return directory


def watch(run_id, on_queue_timeout=None):
    errors = 0
    while True:
        try:
            base = f"actions/runs/{run_id}"
            run = api(base)
            if run["status"] == "completed":
                return run["conclusion"]
            expired = on_queue_timeout and mac_queue_expired(
                api(base + "/jobs?per_page=100")["jobs"], time.time())
            errors = 0
        except (subprocess.CalledProcessError, ValueError):
            errors += 1
            if errors >= 5:
                raise
            time.sleep(30)
            continue
        if expired:
            on_queue_timeout(run)
            on_queue_timeout = None
        time.sleep(15 if on_queue_timeout else 30)


def remove_staging(run_id, version, sha, asset):
    # Only remove our temporary draft once the identical ZIP is public.
    published = api(f"releases/tags/v{version}")
    if (published["draft"] or not published["prerelease"]
            or not any(a["name"] == asset["name"] and a["digest"] == asset["digest"]
                       for a in published["assets"])):
        raise ValueError("Published Mac asset does not match staging")
    for item in api("releases?per_page=100"):
        if (item["draft"] and item["tag_name"] == f"mac-fallback-{run_id}"
                and item["target_commitish"] == sha and len(item["assets"]) == 1
                and item["assets"][0]["id"] == asset["id"]):
            subprocess.run(["gh", "api", "-X", "DELETE", f"repos/{REPO}/releases/{item['id']}"], check=True)
            return


def resume(args):
    if not args.run_id or not args.version:
        raise ValueError("Specify --run-id and --version")
    def prebuild(run):
        validate_source(run, args.version)
        subprocess.run(["git", "fetch", "origin", "beta"], check=True)
        sha = run["head_sha"]
        subprocess.run(["git", "merge-base", "--is-ancestor", sha, "origin/beta"], check=True)
        print("macOS queued for 5 minutes. Building locally while Actions continues.", flush=True)
        args.directory = local_package(args.version, sha)

    callback = prebuild if args.publish and not args.directory else None
    if watch(args.run_id, callback) == "success":
        print("Source release succeeded. No local upload or new workflow needed.")
        return
    subprocess.run(["git", "fetch", "origin", "beta"], check=True)
    sha, _ = source(args.run_id, args.version, "origin/beta")
    asset = draft_asset(args.run_id, args.version, sha)
    print(f"Eligible: Beta {args.version}, source {sha}", flush=True)
    if not args.publish:
        return
    directory = args.directory or local_package(args.version, sha)
    if (directory / "mac-source.txt").read_text().strip() != sha:
        raise ValueError("Local build is from a different commit")
    mac = directory / f"JLShell-{args.version}-mac.zip"
    sums = (directory / "SHA256SUMS").read_text().splitlines()
    digest, = [line.split()[0] for line in sums if line.endswith("  " + mac.name)]
    verify(directory, args.version, digest)
    if not asset:
        subprocess.run(["gh", "release", "create", f"mac-fallback-{args.run_id}", "--repo", REPO,
                        "--draft", "--prerelease", "--target", sha, "--title", f"macOS staging {args.run_id}",
                        "--notes", f"Temporary Beta build from {sha}. Do not publish.", mac], check=True)
        asset = draft_asset(args.run_id, args.version, sha)
    if not asset or asset["digest"] != "sha256:" + digest:
        raise ValueError("Draft differs from verified local package")
    inputs = dict(version=args.version, channel="beta", update_type="full", min_launcher_version="0.2.2",
                  build_only="false", publish="true", asset_visible="true", upload_to_oss="true", notify_website="true",
                  mac_fallback=f"{args.run_id}:{digest}")
    response = subprocess.check_output(
        ["gh", "api", "-X", "POST", "-H", "X-GitHub-Api-Version: 2026-03-10",
         f"repos/{REPO}/actions/workflows/release.yml/dispatches", "--input", "-"],
        input=json.dumps({"ref": "beta", "inputs": inputs}), text=True)
    recovery_id = json.loads(response)["workflow_run_id"]
    print(f"https://github.com/{REPO}/actions/runs/{recovery_id}", flush=True)
    if watch(recovery_id) != "success":
        raise SystemExit("Recovery failed. Inspect the run before retrying. Kept staging draft.")
    remove_staging(args.run_id, args.version, sha, asset)
    print("Beta workflow succeeded. Verify public downloads and update API.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", type=int)
    parser.add_argument("--version")
    parser.add_argument("--directory", type=Path, help="Reuse output from package_release_mac_local.sh")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--publish", action="store_true", help="Stage and dispatch public Beta recovery on failure")
    mode.add_argument("--collect", action="store_true", help="Internal GitHub Actions job")
    args = parser.parse_args()
    if args.directory:
        args.directory = args.directory.resolve()
    os.chdir(ROOT)
    if args.collect:
        collect()
    else:
        resume(args)
