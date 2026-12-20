"""Check the standalone file preview plugin before submitting it to the store."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile


def verify(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        if len(names) != len(set(names)) or jar.testzip() is not None:
            raise ValueError("Duplicate or corrupt plugin entries")
        meta = json.loads(jar.read("META-INF/jlshell-plugin.json"))
        attrs = dict(line.split(": ", 1) for line in jar.read("META-INF/MANIFEST.MF")
                     .decode().replace("\r\n ", "").splitlines() if ": " in line)
        if meta["schemaVersion"] != 1 or meta["id"] != "com.jlshell.file-preview" or meta["scope"] != "PROGRAM":
            raise ValueError("Unexpected plugin identity")
        for attr in ("Id", "Version", "Scope"):
            if attrs["JLShell-Plugin-" + attr] != meta[attr.lower()]:
                raise ValueError(f"Inconsistent plugin {attr}")
        if path.name != f"plugin-file-preview-{meta['version']}-fat.jar":
            raise ValueError("Unexpected artifact name")
        provider = jar.read("META-INF/services/com.jlshell.plugin.api.JlShellProgramPlugin").decode().strip()
        if (provider != "com.jlshell.preview.FilePreviewPlugin" or provider != meta["entrypoint"]
                or provider.replace(".", "/") + ".class" not in names):
            raise ValueError("Invalid program plugin entry point")
        for name in names:
            if name.startswith(("com/jlshell/plugin/api/", "com/jlshell/program/api/", "javafx/", "org/slf4j/")):
                raise ValueError(f"Host dependency bundled: {name}")
            if name.endswith(".class") and not name.startswith("META-INF/versions/"):
                if int.from_bytes(jar.read(name)[6:8], "big") > 65:
                    raise ValueError(f"Requires a runtime newer than Java 21: {name}")
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    path.with_suffix(".jar.sha256").write_text(f"{digest}  {path.name}\n", encoding="utf-8")
    return dict(pluginId=meta["id"], version=meta["version"], sha256=digest, size=path.stat().st_size)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    print(json.dumps(verify(parser.parse_args().jar)))
