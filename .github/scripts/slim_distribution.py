#!/usr/bin/env python3
"""Curate supported native targets for the Swing-only application.

Never use reachability-based class minimization: JDBC/JNA/SSH/plugin services load dynamically.
"""
import argparse
import json
import platform
import re
import struct
import zipfile
import zlib
from pathlib import Path

TARGETS = {
    'linux-x64': ('Linux/x86_64/', 'linux-x86-64/', 'linux/x86-64/', 'linux-x86_64'),
    'win-x64': ('Windows/x86_64/', 'win32-x86-64/', 'win/x86-64/', 'windows-x86_64'),
    'mac-x64': ('Mac/x86_64/', 'darwin-x86-64/', 'darwin/', 'macos-x86_64'),
    'mac-arm64': ('Mac/aarch64/', 'darwin-aarch64/', 'darwin/', 'macos-arm64'),
}
SERIAL_NATIVES = {
    'linux-x64': 'Linux/x86_64/libjSerialComm.so',
    'win-x64': 'Windows/x86_64/jSerialComm.dll',
    'mac-x64': 'OSX/x86_64/libjSerialComm.jnilib',
    'mac-arm64': 'OSX/aarch64/libjSerialComm.jnilib',
}
# Build-time icons and historical duplicate masters are not runtime resources.
BUILD_ONLY = {'icons/app_icon.png', 'icons/app_icon.ico', 'icons/app_icon.icns', 'icons/jlshell_app_icon.png',
              'icons/jlshell_app_icon_clean.png', 'icons/jlshell_app_icon.svg', 'icons/jlshell_app_icon_512.png'}


NATIVE_PREFIXES = ('org/sqlite/native/', 'com/sun/jna/', 'resources/com/pty4j/native/', 'com/formdev/flatlaf/natives/')
VERSIONED_CLASS = re.compile(r'META-INF/versions/[0-9]+/(.+\.class)')
FONTS = ('fonts/SauceCodeProNerdFontMono-Regular.ttf', 'fonts/SauceCodeProNerdFontMono-Bold.ttf')
FONT_PAIR = 'fonts/SauceCodeProNerdFontMono.v1.pair'
FONT_LOADER = 'com/jlshell/ui/support/BundledFontLoader.class'


def pack_fonts(regular, bold):
    # Adjacent blocks put shared glyphs within DEFLATE's 32 KiB window.
    # BundledFontLoader.readPair restores both original TTFs without changing the glyphs.
    if not all(0 < len(font) <= 8 * 1024 * 1024 for font in (regular, bold)):
        raise ValueError('Unexpected bundled font size')
    block = 24 * 1024
    pair = bytearray(struct.pack('>III', len(regular), len(bold), zlib.crc32(bold, zlib.crc32(regular))))
    for offset in range(0, max(len(regular), len(bold)), block):
        pair.extend(regular[offset:offset + block])
        pair.extend(bold[offset:offset + block])
    return pair


def resolve_target(system, machine):
    os = {'darwin': 'mac', 'mac os x': 'mac', 'windows': 'win', 'linux': 'linux'}.get(system.lower())
    arch = {'aarch64': 'arm64', 'arm64': 'arm64', 'x86_64': 'x64', 'amd64': 'x64', 'x64': 'x64'}.get(machine.lower())
    target = f'{os}-{arch}'
    if target not in TARGETS:
        raise ValueError(f'Unsupported distribution platform: {system} {machine}')
    return target


def jdk_target(release):
    fields = dict(re.findall(r'^(OS_NAME|OS_ARCH)="([^"]+)"', release.read_text(encoding='utf-8'), re.M))
    return resolve_target(fields.get('OS_NAME', ''), fields.get('OS_ARCH', ''))


def multi_release(manifest):
    # Only attributes in the main section of the final shaded manifest affect class loading.
    main = manifest.replace(b'\r\n', b'\n').replace(b'\r', b'\n').split(b'\n\n', 1)[0]
    return any(line.strip().lower() == b'multi-release: true'
               for line in main.replace(b'\n ', b'').splitlines())


def native_family(name):
    if name.endswith(('.so', '.dll', '.exe', '.dylib', '.jnilib', '.a', '/pty4j-unix-spawn-helper')):
        for index, prefix in enumerate(NATIVE_PREFIXES):
            if name.startswith(prefix):
                return index
    return None


def slim(source, output, target='universal'):
    targets = list(TARGETS) if target == 'universal' else [target]
    if target != 'universal' and target not in TARGETS:
        raise ValueError(f'Unknown target: {target}')
    output.parent.mkdir(parents=True, exist_ok=True)
    dropped = []
    with zipfile.ZipFile(source) as original, zipfile.ZipFile(output, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as result:
        source_names = set(original.namelist())
        if any(name.startswith(('javafx/', 'com/sun/javafx/', 'com/sun/glass/', 'com/sun/prism/')) for name in source_names):
            raise ValueError('Unexpected JavaFX entries in the Swing-only application payload')
        # Serial natives live at the root, outside the prefixed native families.
        serial = {SERIAL_NATIVES[t] for t in targets}
        if 'com/fazecast/jSerialComm/SerialPort.class' in source_names and not serial <= source_names:
            raise ValueError(f'Missing serial port natives: {serial - source_names}')
        mr = multi_release(original.read('META-INF/MANIFEST.MF'))
        # Keep older host JARs with an unmodified font loader usable.
        paired = (FONT_LOADER in source_names and FONT_PAIR not in source_names
                  and FONT_PAIR.encode() in original.read(FONT_LOADER))
        if paired and not source_names.issuperset(FONTS):
            raise ValueError('Missing bundled terminal fonts')
        for item in original.infolist():
            if item.is_dir():
                continue
            if paired and item.filename in FONTS:
                if item.filename == FONTS[0]:
                    info = zipfile.ZipInfo(FONT_PAIR, item.date_time)
                    result.writestr(info, pack_fonts(*(original.read(name) for name in FONTS)),
                                    compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
                dropped.append(item.filename)
                continue
            versioned = VERSIONED_CLASS.fullmatch(item.filename)
            inactive = not mr and versioned and versioned[1] in source_names
            family = native_family(item.filename)
            unused = family is not None and not any(TARGETS[t][family] in item.filename for t in targets)
            unused_serial = item.filename in SERIAL_NATIVES.values() and item.filename not in serial
            if item.filename in BUILD_ONLY or inactive or unused or unused_serial:
                dropped.append(item.filename)
                continue
            result.writestr(item, original.read(item), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    with zipfile.ZipFile(output) as result:
        names = set(result.namelist())
        required = {'META-INF/MANIFEST.MF', 'icons/brand/jlshell.png',
                    'META-INF/services/java.sql.Driver', 'com/jlshell/app/Launcher.class'}
        if missing := required - names:
            raise ValueError(f'Missing runtime entries: {missing}')
        natives = [(native_family(name), name) for name in names if name.startswith(NATIVE_PREFIXES)]
        for selected in targets:
            for index, part in enumerate(TARGETS[selected]):
                if not any(family == index and part in name for family, name in natives):
                    raise ValueError(f'Missing {NATIVE_PREFIXES[index]} native for {selected}')
    return {'target': target, 'beforeBytes': source.stat().st_size, 'afterBytes': output.stat().st_size,
            'removedEntries': len(dropped), 'swingOnly': True}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('source', type=Path); p.add_argument('output', type=Path)
    p.add_argument('--target', choices=['universal', 'native', *TARGETS], default='universal')
    p.add_argument('--jdk-release', type=Path, help='Resolve native platform from the bundled JDK release file')
    p.add_argument('--expect-os', choices=['mac', 'linux', 'win'])
    args = p.parse_args()
    target = args.target
    if target == 'native':
        target = jdk_target(args.jdk_release) if args.jdk_release else resolve_target(platform.system(), platform.machine())
    elif args.jdk_release:
        p.error('--jdk-release requires --target native')
    if args.expect_os and not target.startswith(args.expect_os + '-'):
        p.error(f'Expected {args.expect_os} JDK, found {target}')
    if args.source.resolve() == args.output.resolve():
        p.error('source and output must differ')
    print(json.dumps(slim(args.source, args.output, target), indent=2))


if __name__ == '__main__':
    main()
