"""Build one self-contained IronRDP library. Run once on each supported build host."""
from pathlib import Path
import os
import shutil
import subprocess
import sys

sys.dont_write_bytecode = True
from rdp_licenses import collect, platform_name

root = Path(__file__).resolve().parent
if len(sys.argv) != 2:
    raise SystemExit("Usage: python3 native/rdp/build.py <resource-root>")
out = Path(sys.argv[1]).resolve()
target = os.environ.get("CARGO_BUILD_TARGET")
if not target:
    details = subprocess.check_output(["rustc", "-vV"], text=True)
    target = next(line.split(": ", 1)[1] for line in details.splitlines() if line.startswith("host: "))
platform = platform_name(target)
name = {"mac": "libjlshell_rdp.dylib", "win": "jlshell_rdp.dll",
        "linux": "libjlshell_rdp.so"}[platform.split("-")[0]]
subprocess.run(["cargo", "build", "--release", "--locked", "--target-dir", str(root / "target")],
               cwd=root, check=True)
collect(target, out)
release = root / "target" / os.environ.get("CARGO_BUILD_TARGET", "") / "release"
platform_dir = out / "rdp" / platform
platform_dir.mkdir(parents=True, exist_ok=True)
shutil.copyfile(release / name, platform_dir / name)
print("Bundled RDP library", platform_dir / name)
