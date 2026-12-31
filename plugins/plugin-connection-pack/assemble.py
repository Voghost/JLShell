"""Assemble a universal Connection Pack JAR from one shaded build and native resource roots."""
import argparse
import hashlib
import io
import json
import re
import stat
import struct
import tempfile
from pathlib import Path
from zipfile import BadZipFile, ZipFile, ZipInfo, ZIP_DEFLATED, ZIP_STORED

LIBRARIES = {
    "linux-x64": "libjlshell_rdp.so",
    "mac-arm64": "libjlshell_rdp.dylib",
    "mac-x64": "libjlshell_rdp.dylib",
    "win-x64": "jlshell_rdp.dll",
}
LICENSES = "META-INF/rdp-licenses"
ROOTS = ("rdp/", LICENSES + "/")
RESOURCES = {f"rdp/{platform}/{filename}" for platform, filename in LIBRARIES.items()}
RESOURCES.update(f"{LICENSES}/{platform}/{name}" for platform in LIBRARIES
                 for name in ("INDEX.txt", "LICENSES.txt"))
PACKAGE = "com/jlshell/connectionpack/"
ENTRYPOINT = "com.jlshell.connectionpack.ConnectionPackPlugin"
OBSOLETE = ("SystemClients", "S3Preferences")
REQUIRED = {
    "org/jsoup/Jsoup.class",
    "com/google/protobuf/CodedInputStream.class",
    "software/amazon/awssdk/services/s3/S3Client.class",
    "software/amazon/awssdk/http/urlconnection/UrlConnectionHttpClient.class",
    *(PACKAGE + path + ".class" for path in (
        "ConnectionPackPlugin", "DesktopForm", "Targets", "browser/BrowserView", "files/FilesView",
        "files/LocalFiles", "files/FtpFiles", "files/SftpFiles", "files/S3Files",
        "internal/net/ftp/FTPClient", "mosh/MoshView", "rdp/RdpView", "rdp/RdpNative",
        "vnc/VncView", "xdmcp/XdmcpView",
    )),
}


def check_archive(jar):
    names = set()
    for item in jar.infolist():
        name = item.filename
        if (name in names or item.orig_filename != name or "\\" in name
                or any(part in {"", ".", ".."} for part in name.removesuffix("/").split("/"))
                or stat.S_ISLNK(item.external_attr >> 16) or item.flag_bits & 1
                or item.compress_type not in (ZIP_STORED, ZIP_DEFLATED)):
            raise ValueError(f"Duplicate or invalid archive entry: {name!r}")
        names.add(name)
    return names


def check_base(jar):
    names = check_archive(jar)
    if REQUIRED - names:
        raise ValueError(f"Missing embedded clients or dependencies: {sorted(REQUIRED - names)}")
    meta = json.loads(jar.read("META-INF/jlshell-plugin.json"))
    provider = jar.read("META-INF/services/com.jlshell.plugin.api.JlShellProgramPlugin").decode().strip()
    if (meta["schemaVersion"] != 1 or meta["id"] != "com.jlshell.connection-pack"
            or meta["scope"] != "PROGRAM" or meta["entrypoint"] != ENTRYPOINT
            or provider != ENTRYPOINT or not meta["version"]):
        raise ValueError("Invalid Connection Pack identity or service provider")
    manifest = jar.read("META-INF/MANIFEST.MF").decode().replace("\r\n", "\n").replace("\n ", "")
    headers = manifest.partition("\n\n")[0].splitlines()
    for key in ("Id", "Version", "Scope"):
        prefix = "JLShell-Plugin-" + key + ": "
        if [line.removeprefix(prefix) for line in headers if line.startswith(prefix)] != [meta[key.lower()]]:
            raise ValueError(f"Inconsistent plugin {key}")
    for suffix, entry in ((".zip", "EmbeddedDisplay.class"), ("-sources.zip", "EmbeddedDisplay.java")):
        path = "x11/display" + suffix
        with ZipFile(io.BytesIO(jar.read(path))) as display:
            files = check_archive(display)
            if ("com/jcraft/weirdx/" + entry not in files or display.testzip()
                    or (suffix == "-sources.zip" and "COPYING" not in files)):
                raise ValueError(f"Incomplete X11 display: {path}")
    return meta["version"]


def obsolete(name):
    # An incremental Maven build can retain removed top-level and nested classes.
    return name.startswith(PACKAGE) and name.endswith(".class") and (
        name.rsplit("/", 1)[-1][:-6].split("$", 1)[0] in OBSOLETE)


def check_entry(name, data):
    if re.fullmatch(r"META-INF/[^/]+\.(SF|DSA|RSA|EC)", name, re.I):
        raise ValueError("Cannot modify a signed JAR")
    if not name.endswith(".class"):
        return
    versioned = name.startswith("META-INF/versions/")
    path = re.sub(r"^META-INF/versions/[0-9]+/", "", name)
    if path.startswith(("com/jlshell/plugin/api/", "com/jlshell/program/api/", "com/sun/jna/",
                        "javafx/", "org/slf4j/")):
        raise ValueError(f"Bundled host dependency: {name}")
    if (len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe"
            or (not versioned and int.from_bytes(data[6:8], "big") > 65)):
        raise ValueError(f"Invalid or incompatible Java class: {name}")
    if path.startswith(PACKAGE) and not path.startswith(PACKAGE + "internal/"):
        forbidden = (b"java/lang/ProcessBuilder", b"java/awt/Desktop", b"\x00\x11java/lang/Runtime",
                     *((PACKAGE + old).encode() for old in OBSOLETE))
        if versioned or any(marker in data for marker in forbidden):
            raise ValueError(f"Unexpected or external client code in {name}. Rebuild with clean verify.")


def check_library(platform, data):
    # Check the ABI and declared file ranges without loading another runner's code.
    size = len(data)
    if size < 65536 or b"jlshell_rdp_run\0" not in data:
        raise ValueError(f"Missing RDP entry point or truncated library for {platform}")
    if platform.startswith("mac-"):
        magic, cpu, _, kind, commands, length = struct.unpack_from("<6I", data)
        expected = 0x0100000C if platform == "mac-arm64" else 0x01000007
        valid = magic == 0xFEEDFACF and cpu == expected and kind == 6  # MH_DYLIB
        pos = 32
        segments = 0
        for _ in range(commands):
            if not valid or pos + 8 > size:
                break
            cmd, count = struct.unpack_from("<II", data, pos)
            valid = count >= 8 and pos + count <= size
            if valid and cmd == 0x19:  # LC_SEGMENT_64
                segments += 1
                valid = count >= 72 and sum(struct.unpack_from("<QQ", data, pos + 40)) <= size
            pos += count
        valid = valid and segments > 0 and pos == 32 + length
    elif platform == "linux-x64":
        sections, = struct.unpack_from("<Q", data, 40)
        width, count = struct.unpack_from("<HH", data, 58)
        valid = (data[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<HH", data, 16) == (3, 62)
                 and width == 64 and count > 0 and 64 <= sections <= size - width * count)
    else:
        offset, = struct.unpack_from("<I", data, 60)
        valid = data[:2] == b"MZ" and offset + 26 <= size and data[offset:offset + 4] == b"PE\0\0"
        if valid:
            cpu, count = struct.unpack_from("<HH", data, offset + 4)
            optional, flags, magic = struct.unpack_from("<HHH", data, offset + 20)
            sections = offset + 24 + optional
            valid = (cpu == 0x8664 and flags & 0x2000 and magic == 0x20B and count > 0
                     and sections + count * 40 <= size
                     and all(sum(struct.unpack_from("<II", data, sections + i * 40 + 16)) <= size
                             for i in range(count)))
    if not valid:
        raise ValueError(f"Incorrect RDP library type, CPU or file size for {platform}")


def add_resource(resources, name, data):
    if name not in RESOURCES:
        raise ValueError(f"Unexpected RDP resource: {name}")
    if name in resources and data != resources[name]:
        raise ValueError(f"Conflicting RDP resources: {name}")
    resources[name] = data


def collect_resources(base, natives):
    resources = {}
    for item in base.infolist():
        if not item.is_dir() and item.filename.startswith(ROOTS):
            add_resource(resources, item.filename, base.read(item))
    for folder in ROOTS:
        root = natives / folder
        if root.is_symlink():
            raise ValueError(f"Unexpected symbolic link: {root}")
        for file in root.rglob("*"):
            if file.is_symlink():
                raise ValueError(f"Unexpected symbolic link: {file}")
            if file.is_file():
                add_resource(resources, file.relative_to(natives).as_posix(), file.read_bytes())
    if RESOURCES - resources.keys():
        raise ValueError(f"Missing RDP resources: {sorted(RESOURCES - resources.keys())}")
    for platform, filename in LIBRARIES.items():
        check_library(platform, resources[f"rdp/{platform}/{filename}"])
        index = resources[f"{LICENSES}/{platform}/INDEX.txt"].decode().splitlines()
        licenses = resources[f"{LICENSES}/{platform}/LICENSES.txt"].decode()
        crates = {line.partition("\t")[0] for line in index}
        if (not {"ironrdp", "rustls", "ring"}.issubset(crates) or "Apache License" not in licenses
                or "Permission is hereby granted" not in licenses):
            raise ValueError(f"Incomplete third-party notices for {platform}")
    return resources


def assemble(base, natives, output):
    if not natives.is_dir() or output.suffix.lower() != ".jar" or output.resolve() == base.resolve():
        raise ValueError("Provide a native resource directory and a separate .jar output")
    output.parent.mkdir(parents=True, exist_ok=True)
    checksum = output.with_name(output.name + ".sha256")
    if checksum.is_dir() or output.is_dir():
        raise ValueError("Output and checksum paths must be files")
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        staged = Path(temp) / output.name
        with ZipFile(base) as jar:
            version = check_base(jar)
            resources = collect_resources(jar, natives)
            with ZipFile(staged, "w", ZIP_DEFLATED) as result:
                for item in jar.infolist():
                    name = item.filename
                    if name.startswith(ROOTS) or obsolete(name):
                        continue
                    data = jar.read(item)
                    check_entry(name, data)
                    result.writestr(item, data)
                for name, data in sorted(resources.items()):
                    result.writestr(ZipInfo(name), data, ZIP_DEFLATED, compresslevel=9)
        with ZipFile(staged) as result:
            if result.testzip() or check_base(result) != version or RESOURCES - set(result.namelist()):
                raise ValueError("Output JAR verification failed")
        digest = hashlib.sha256(staged.read_bytes()).hexdigest()
        staged_hash = Path(temp) / checksum.name
        staged_hash.write_text(f"{digest}  {output.name}\n", encoding="utf-8")
        staged.replace(output)
        staged_hash.replace(checksum)
    print(f"Connection Pack {version} · {output} · {output.stat().st_size} bytes · SHA-256 {digest}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, type=Path, help="Host-specific shaded plugin JAR")
    parser.add_argument("--natives", required=True, type=Path, help="Resource root with rdp/ and META-INF/rdp-licenses/")
    parser.add_argument("--output", required=True, type=Path, help="Universal JAR, with an adjacent .sha256 file")
    args = parser.parse_args()
    try:
        assemble(args.base, args.natives, args.output)
    except (BadZipFile, KeyError, OSError, ValueError, struct.error) as error:
        parser.error(str(error))
