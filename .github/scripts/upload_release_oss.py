#!/usr/bin/env python3
"""Upload unique release files concurrently and preserve the website asset order."""
import hashlib
import json
import os
import re
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from time import monotonic
from urllib.parse import urlparse

CONTENT_TYPES = {
    ".jar": "application/java-archive",
    ".zip": "application/zip",
    ".gz": "application/gzip",
    ".deb": "application/vnd.debian.binary-package",
    ".msi": "application/octet-stream",
    ".appimage": "application/octet-stream",
}


# Release artifacts are stored as <prefix>/<semantic-version>/<file>.
# Limit this namespace to the newest three versions without touching
# unrelated objects that may share the bucket or prefix.
SEMVER_PATTERN = re.compile(
    r"^(?P<major>0|[1-9]\d*)\.(?P<minor>0|[1-9]\d*)\.(?P<patch>0|[1-9]\d*)"
    r"(?:-(?P<prerelease>[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"
)


def release_version_key(release_version):
    match = SEMVER_PATTERN.fullmatch(release_version)
    if match is None:
        return None
    prerelease = match.group("prerelease")
    prerelease_key = (1,) if prerelease is None else (
        0,
        tuple(
            (0, int(part)) if part.isdigit() else (1, part)
            for part in prerelease.split(".")
        ),
    )
    return (
        int(match.group("major")),
        int(match.group("minor")),
        int(match.group("patch")),
        prerelease_key,
    )


def prune_old_release_assets(oss2, bucket, prefix):
    release_prefix = f"{prefix}/"
    objects_by_version = {}
    for obj in oss2.ObjectIterator(bucket, prefix=release_prefix):
        relative_key = obj.key.removeprefix(release_prefix)
        release_version, separator, _ = relative_key.partition("/")
        if not separator or release_version_key(release_version) is None:
            continue
        objects_by_version.setdefault(release_version, []).append(obj.key)

    retained_versions = sorted(
        objects_by_version,
        key=release_version_key,
        reverse=True,
    )[:3]
    retained_set = set(retained_versions)
    expired_versions = sorted(
        (item for item in objects_by_version if item not in retained_set),
        key=release_version_key,
    )

    deleted_object_count = 0
    for expired_version in expired_versions:
        object_keys = objects_by_version[expired_version]
        bucket.batch_delete_objects(object_keys)
        deleted_object_count += len(object_keys)
        print(f"Deleted {len(object_keys)} OSS objects for expired release {expired_version}.")

    print(
        "OSS retention complete: "
        f"kept {', '.join(retained_versions) or 'no release versions'}; "
        f"deleted {deleted_object_count} objects from {len(expired_versions)} old releases."
    )
    return retained_versions, expired_versions, deleted_object_count


def release_assets(artifacts, version):
    jar = f"jlshell-app-{version}.jar"
    mac_arch = json.loads((artifacts / "mac-platform.json").read_text(encoding="utf-8"))["arch"]
    return [
        (jar, "windows", "any", "jar"),
        (jar, "linux", "any", "jar"),
        (jar, "mac", "any", "jar"),
        (f"JLShell-{version}-mac.zip", "mac", mac_arch, "zip"),
        (f"JLShell-{version}-linux-x64.tar.gz", "linux", "x64", "tar.gz"),
        (f"JLShell-{version}-linux-x64.deb", "linux", "x64", "deb"),
        (f"JLShell-{version}-linux-x86_64.AppImage", "linux", "x64", "appimage"),
        (f"JLShell-{version}-win-x64.zip", "windows", "x64", "zip"),
        (f"JLShell-{version}-win-x64.msi", "windows", "x64", "msi"),
    ]


def worker_count(env):
    raw = env.get("JLSHELL_OSS_UPLOAD_WORKERS", "").strip() or "4"
    if raw not in {str(i) for i in range(1, 9)}:
        raise SystemExit("JLSHELL_OSS_UPLOAD_WORKERS must be an integer between 1 and 8")
    return int(raw)


def upload_files(paths, make_bucket, target, public_base_url, workers, forbid_overwrite=False):
    for path in paths:
        if not path.is_file():
            raise SystemExit(f"Missing release asset: {path}")

    def upload(path):
        start = monotonic()
        key = f"{target}/{path.name}"
        try:
            # Each worker uses a separate OSS session. Bound memory when hashing large installers.
            headers = {"Content-Type": CONTENT_TYPES[path.suffix.lower()]}
            if forbid_overwrite:
                headers["x-oss-forbid-overwrite"] = "true"
            make_bucket().put_object_from_file(key, str(path), headers=headers)
            digest = hashlib.sha256()
            with path.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
            size = path.stat().st_size
        except Exception as exc:
            # Avoid printing SDK diagnostics containing credentials or signed URLs.
            raise RuntimeError(f"OSS upload failed for {path.name} ({type(exc).__name__})") from None
        print(f"Uploaded {path.name} ({size} bytes) in {monotonic() - start:.1f}s", flush=True)
        return path.name, {"url": f"{public_base_url}/{key}", "size": size, "sha256": digest.hexdigest()}

    limit = min(workers, len(paths))
    print(f"Uploading {len(paths)} files to OSS with {limit} workers", flush=True)
    # map returns in submission order and rethrows worker failures before retention or publication.
    with ThreadPoolExecutor(max_workers=limit) as pool:
        return dict(pool.map(upload, paths))


def publish(oss2, env, workspace):
    version = env["VERSION"]
    artifacts = workspace / "artifacts"
    metadata = json.loads((artifacts / "release-metadata.json").read_text(encoding="utf-8"))
    endpoint = env.get("JLSHELL_OSS_ENDPOINT") or "https://oss-cn-hangzhou.aliyuncs.com"
    channel = env.get("RELEASE_CHANNEL") or "stable"
    prefix = (env.get("JLSHELL_OSS_RELEASE_PREFIX") or "releases").strip("/")
    if channel == "beta":
        prefix += "/beta"
    required = ("OSS_ACCESS_KEY_ID", "OSS_ACCESS_KEY_SECRET", "JLSHELL_OSS_BUCKET")
    missing = [key for key in required if not env.get(key)]
    if missing:
        raise SystemExit("Missing required GitHub Secrets/Variables: " + ", ".join(missing))

    bucket_name = env["JLSHELL_OSS_BUCKET"]
    public_base_url = (env.get("JLSHELL_OSS_PUBLIC_BASE_URL") or "").rstrip("/")
    if not public_base_url:
        parsed = urlparse(endpoint)
        scheme = parsed.scheme or "https"
        host = parsed.netloc or parsed.path
        public_base_url = f"{scheme}://{bucket_name}.{host}"

    def make_bucket():
        auth = oss2.Auth(env["OSS_ACCESS_KEY_ID"], env["OSS_ACCESS_KEY_SECRET"])
        return oss2.Bucket(auth, endpoint, bucket_name)

    assets = release_assets(artifacts, version)
    # The three OS-specific update entries refer to one physical JAR.
    paths = list(dict.fromkeys(artifacts / item[0] for item in assets))
    uploaded = upload_files(paths, make_bucket, f"{prefix}/{version}", public_base_url, worker_count(env),
                            forbid_overwrite=bool(env.get("RELEASE_MAC_FALLBACK")))
    payload_assets = [
        {
            "os": os_name,
            "arch": arch,
            "packageType": package_type,
            "fileName": file_name,
            "downloadUrl": "",
            **uploaded[file_name],
            "visible": env.get("RELEASE_ASSET_VISIBLE", "false").lower() == "true",
        }
        for file_name, os_name, arch, package_type in assets
    ]

    if channel == "beta":
        retained_versions, deleted_versions, deleted_object_count = [version], [], 0
    else:
        retained_versions, deleted_versions, deleted_object_count = prune_old_release_assets(oss2, make_bucket(), prefix)

    payload = {
        "version": version,
        "channel": channel,
        "updateType": env.get("RELEASE_UPDATE_TYPE", "full"),
        "title": metadata["title"],
        "summary": metadata["summary"],
        "releaseNotes": metadata["releaseNotes"],
        "releaseUrl": metadata["releaseUrl"],
        "mandatory": False,
        "requiresFullInstaller": env.get("RELEASE_UPDATE_TYPE", "full") != "jar",
        "minLauncherVersion": env.get("RELEASE_MIN_LAUNCHER_VERSION", "0.2.2"),
        "publish": env.get("RELEASE_PUBLISH", "false").lower() == "true",
        "assets": payload_assets,
    }
    (workspace / "release-action-payload.json").write_text(
        json.dumps(payload, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    (workspace / "oss-upload-manifest.json").write_text(
        json.dumps({
            "version": version,
            "objects": uploaded,
            "retention": {
                "maxVersions": 3,
                "keptVersions": retained_versions,
                "deletedVersions": deleted_versions,
                "deletedObjectCount": deleted_object_count,
            },
        }, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"Uploaded {len(uploaded)} files to OSS and prepared {len(payload_assets)} website assets.")


if __name__ == "__main__":
    import oss2

    publish(oss2, os.environ, Path.cwd())
