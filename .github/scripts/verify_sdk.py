#!/usr/bin/env python3
"""Verify the two Maven Central SDK packages before signing and deploying."""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


GROUP = "net.oomn.jlshell"
MODULES = {
    "plugin-api": "com/jlshell/plugin/api/JlShellProgramPlugin",
    "program-api": "com/jlshell/program/api/ProgramApiDefinition",
}


def coordinates(node):
    return tuple(node.findtext("{*}" + key) for key in ("groupId", "artifactId", "version"))


def verify(module, version):
    pom = ET.parse(Path(module, ".flattened-pom.xml")).getroot()
    if pom.find("{*}parent") is not None or coordinates(pom) != (GROUP, module, version):
        raise ValueError(f"Unexpected public POM for {module} {version}")
    sdk_deps = [coordinates(dep) for dep in pom.findall("{*}dependencies/{*}dependency")
                if dep.findtext("{*}groupId") == GROUP]
    expected = [(GROUP, "program-api", version)] if module == "plugin-api" else []
    if sdk_deps != expected:
        raise ValueError(f"Unexpected SDK dependencies for {module}: {sdk_deps}")

    api = MODULES[module]
    for suffix, required in (("", api + ".class"), ("-sources", api + ".java"), ("-javadoc", api + ".html")):
        path = Path(module, "target", f"{module}-{version}{suffix}.jar")
        with ZipFile(path) as jar:
            if required not in jar.namelist() or jar.testzip() is not None:
                raise ValueError(f"Missing {required} or corrupt ZIP in {path}")
            if not suffix:
                for name in jar.namelist():
                    if name.endswith(".class"):
                        header = jar.read(name)[:8]
                        if header != bytes.fromhex("cafebabe00000041"):  # Java 21, non-preview
                            raise ValueError(f"Expected Java 21 class in {path}: {name}")
        print(f"Verified {path} ({path.stat().st_size} bytes)")


if __name__ == "__main__":
    for artifact in MODULES:
        verify(artifact, sys.argv[1])
