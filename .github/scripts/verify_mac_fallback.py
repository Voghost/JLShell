#!/usr/bin/env python3
"""Verify local macOS fallback assets before the release job publishes them."""
import argparse
import hashlib
import io
import json
import plistlib
import re
import zipfile
from email.parser import BytesHeaderParser
from pathlib import Path

CONTENTS = 'JLShell.app/Contents/'
APP = 'com.jlshell.app.Launcher'
LAUNCHER = 'com.jlshell.launcher.BootstrapLauncher'
ARM64_MACH_O = bytes.fromhex('cffaedfe 0c000001')  # MH_MAGIC_64, CPU_TYPE_ARM64 (little endian)


def check_hash(path, expected):
    if path.is_symlink() or not path.is_file() or not path.stat().st_size:
        raise ValueError(f'Missing or empty file: {path.name}')
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    if digest.hexdigest() != expected.lower():
        raise ValueError(f'SHA-256 mismatch: {path.name}')


def check_archive(archive):
    names = archive.namelist()
    if len(names) != len(set(names)):
        raise ValueError('Duplicate ZIP entry')
    if any(n.startswith('/') or '\\' in n or '..' in n.split('/') for n in names):
        raise ValueError('Unsafe ZIP entry')
    if bad := archive.testzip():
        raise ValueError(f'Corrupt ZIP entry: {bad}')


def check_jar(source, main, version, universal=False):
    with zipfile.ZipFile(source) as jar:
        check_archive(jar)
        manifest = BytesHeaderParser().parsebytes(jar.read('META-INF/MANIFEST.MF'))
        if manifest.get('Implementation-Version') != version or manifest.get('Main-Class') != main:
            raise ValueError(f'Expected {main} version {version} in JAR manifest')
        if not jar.read(main.replace('.', '/') + '.class').startswith(b'\xca\xfe\xba\xbe'):
            raise ValueError(f'Invalid main class: {main}')
        # Never publish the smaller mac-only bundled JAR as the cross-platform update.
        if universal:
            for platform in ('Windows/x86_64', 'Linux/x86_64', 'Mac/aarch64', 'Mac/x86_64'):
                if not any(n.startswith(f'org/sqlite/native/{platform}/') for n in jar.namelist()):
                    raise ValueError(f'Missing update JAR native library for {platform}')


def verify(directory, version, mac_sha256, jar_sha256=None):
    if not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', version):
        raise ValueError('Expected MAJOR.MINOR.PATCH')
    mac = directory / f'JLShell-{version}-mac.zip'
    check_hash(mac, mac_sha256)
    if jar_sha256 is not None:
        update = directory / f'jlshell-app-{version}.jar'
        check_hash(update, jar_sha256)
        check_jar(update, APP, version, universal=True)

    with zipfile.ZipFile(mac) as bundle:
        check_archive(bundle)
        info = plistlib.loads(bundle.read(CONTENTS + 'Info.plist'))
        # Match the --app-version transformation in release.yml.
        pkg_version = '1.' + version.removeprefix('0.')
        if info.get('CFBundleExecutable') != 'JLShell' or info.get('CFBundleShortVersionString') != pkg_version:
            raise ValueError(f'Expected JLShell.app version {pkg_version}')
        for name in ('MacOS/JLShell', 'runtime/Contents/Home/lib/server/libjvm.dylib'):
            with bundle.open(CONTENTS + name) as binary:
                if binary.read(8) != ARM64_MACH_O:
                    raise ValueError(f'Expected ARM64 Mach-O: {name}')
        if not (bundle.getinfo(CONTENTS + 'MacOS/JLShell').external_attr >> 16) & 0o111:
            raise ValueError('JLShell launcher is not executable')
        if f'app.mainclass={LAUNCHER}'.encode() not in bundle.read(CONTENTS + 'app/JLShell.cfg').splitlines():
            raise ValueError('Invalid JLShell.cfg entry point')
        check_jar(io.BytesIO(bundle.read(CONTENTS + 'app/jlshell-launcher.jar')), LAUNCHER, version)
        check_jar(io.BytesIO(bundle.read(CONTENTS + 'app/app/jlshell-app-bundled.jar')), APP, version)

    metadata = directory / 'mac-platform.json'
    if metadata.is_symlink():
        raise ValueError('Unexpected symlink for mac-platform.json')
    metadata.write_text(json.dumps({'arch': 'arm64'}, separators=(',', ':')) + '\n', encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', type=Path, required=True)
    parser.add_argument('--version', required=True)
    parser.add_argument('--mac-sha256', required=True)
    parser.add_argument('--jar-sha256', help='Also verify a locally built universal update JAR')
    try:
        verify(**vars(parser.parse_args()))
    except (ValueError, OSError, KeyError, zipfile.BadZipFile, plistlib.InvalidFileException) as error:
        raise SystemExit(f'macOS fallback verification failed: {error}')
