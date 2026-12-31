"""Collect the locked RDP crates' notices from Cargo's local cache, including vendored code."""
import argparse
import json
from pathlib import Path
import re
import subprocess


def platform_name(target):
    arch = {"x86_64": "x64", "aarch64": "arm64"}.get(target.split("-")[0])
    for suffix, system in (("apple-darwin", "mac"), ("windows", "win"), ("linux", "linux")):
        if arch and suffix in target:
            return f"{system}-{arch}"
    raise SystemExit(f"Unsupported RDP target {target}")


NOTICES = re.compile(r"^(?:licen[cs]e|unlicense|notice|copying|copyright|patents|authors)(?:[._ -]|$)", re.I)

# These published archives omit the dual-license texts shared with their workspace.
# Only use the corresponding locked upstream crate, and verify its repository and license.
WORKSPACES = {
    "asn1-rs-impl": "asn1-rs",
    "ironrdp-bulk": "ironrdp",
    "ironrdp-rdpei": "ironrdp",
    "ironrdp-rdpsec": "ironrdp",
    "ironrdp-str": "ironrdp",
    "winscard": "sspi",
}


def notice_files(package, crates):
    root = Path(package["manifest_path"]).resolve().parent
    files = {p for p in root.rglob("*") if NOTICES.match(p.name) and p.suffix.lower() != ".rs"
             and p.is_file() and not p.is_symlink()}
    if package["license_file"]:
        files.add((root / package["license_file"]).resolve())
    if files:
        return [(f"{root.name}/{p.relative_to(root).as_posix()}", p) for p in sorted(files)]
    workspace = WORKSPACES.get(package["name"])
    for upstream in crates:
        if (workspace == upstream["name"] and package["repository"] == upstream["repository"]
                and package["license"] in ("MIT OR Apache-2.0", "MIT/Apache-2.0")
                and upstream["license"] == "MIT OR Apache-2.0"):
            return notice_files(upstream, crates)
    raise SystemExit(f"No license text for {package['name']} {package['version']}")


def collect(target, output):
    platform = platform_name(target)
    # Cargo resolves the exact versions, feature graph, registry location and target-specific
    # dependencies. Do not fetch archives for other targets or change the lockfile.
    metadata = json.loads(subprocess.check_output([
        "cargo", "metadata", "--format-version", "1", "--locked", "--offline", "--filter-platform", target
    ], cwd=Path(__file__).resolve().parent))
    crates = sorted((p for p in metadata["packages"] if p["source"]),
                    key=lambda p: (p["name"], p["version"]))
    if not crates:
        raise SystemExit("Empty RDP dependency graph")
    index = ["Crate\tVersion\tLicense\tTexts in LICENSES.txt (source)\tRepository\tAuthors"]
    texts = {}
    for package in crates:
        references = []
        for source, path in notice_files(package, crates):
            data = path.read_bytes()
            if not data.strip():
                raise SystemExit(f"Empty license file {source}")
            data.decode("utf-8")
            number = texts.setdefault(data, f"L{len(texts) + 1:04d}")
            references.append(f"{number} ({source})")
        fields = [package["name"], package["version"], package["license"] or package["license_file"],
                  ", ".join(references), package["repository"] or "", ", ".join(package["authors"])]
        index.append("\t".join(re.sub(r"[\r\n\t]+", " ", value) for value in fields))

    directory = output / "META-INF" / "rdp-licenses" / platform
    directory.mkdir(parents=True, exist_ok=True)
    # Two files avoid deeply nested Windows paths. Preserve every distinct notice verbatim.
    with (directory / "LICENSES.txt").open("wb") as bundle:
        for data, number in texts.items():
            bundle.write(f"===== {number} =====\n".encode("ascii") + data + b"\n\n")
    (directory / "INDEX.txt").write_bytes(("\n".join(index) + "\n").encode("utf-8"))
    print(f"Bundled {len(crates)} RDP crate notices ({len(texts)} distinct texts) for {platform}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--filter-platform", required=True, help="Rust target triple")
    parser.add_argument("output", type=Path, help="JAR resource root")
    args = parser.parse_args()
    collect(args.filter_platform, args.output)
