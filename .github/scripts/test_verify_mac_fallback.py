import hashlib
import importlib.util
import io
import json
import plistlib
import tempfile
import unittest
import zipfile
from pathlib import Path

spec = importlib.util.spec_from_file_location('fallback', Path(__file__).with_name('verify_mac_fallback.py'))
fallback = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fallback)


def jar(main, version='0.3.6', universal=False):
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w') as archive:
        archive.writestr('META-INF/MANIFEST.MF', f'Main-Class: {main}\r\nImplementation-Version: {version}\r\n')
        archive.writestr(main.replace('.', '/') + '.class', b'\xca\xfe\xba\xbe')
        if universal:
            for platform in ('Windows/x86_64', 'Linux/x86_64', 'Mac/aarch64', 'Mac/x86_64'):
                archive.writestr(f'org/sqlite/native/{platform}/sqlite', b'native')
    return data.getvalue()


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


class VerifyMacFallbackTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.mac = self.root / 'JLShell-0.3.6-mac.zip'
        self.update = self.root / 'jlshell-app-0.3.6.jar'
        self.metadata = self.root / 'mac-platform.json'
        self.entries = {
            'Info.plist': plistlib.dumps({'CFBundleExecutable': 'JLShell', 'CFBundleShortVersionString': '1.3.6'}),
            'MacOS/JLShell': fallback.ARM64_MACH_O,
            'runtime/Contents/Home/lib/server/libjvm.dylib': fallback.ARM64_MACH_O,
            'app/JLShell.cfg': f'app.mainclass={fallback.LAUNCHER}\n',
            'app/jlshell-launcher.jar': jar(fallback.LAUNCHER),
            'app/app/jlshell-app-bundled.jar': jar(fallback.APP),
        }

    def bundle(self, overrides=None):
        with zipfile.ZipFile(self.mac, 'w') as archive:
            for name, data in (self.entries | (overrides or {})).items():
                entry = zipfile.ZipInfo(fallback.CONTENTS + name)
                entry.external_attr = 0o100755 << 16
                archive.writestr(entry, data)
        return sha(self.mac)

    def test_mac_only_ignores_unrelated_assets(self):
        (self.root / 'JLShell-0.3.6-win-x64.zip').write_bytes(b'other')
        fallback.verify(self.root, '0.3.6', self.bundle())
        self.assertEqual({'arch': 'arm64'}, json.loads(self.metadata.read_text()))

    def test_digest_checks_and_optional_universal_update(self):
        self.update.write_bytes(jar(fallback.APP, universal=True))
        mac_sha, jar_sha = self.bundle(), sha(self.update)
        for mac, update in [('0' * 64, jar_sha), (mac_sha, ''), (mac_sha, '1' * 64)]:
            with self.assertRaisesRegex(ValueError, 'SHA-256'):
                fallback.verify(self.root, '0.3.6', mac, update)
            self.assertFalse(self.metadata.exists())
        fallback.verify(self.root, '0.3.6', mac_sha, jar_sha)
        self.assertTrue(self.metadata.exists())

    def test_rejects_wrong_version_architecture_or_entry_point(self):
        for name, value in [
            ('Info.plist', plistlib.dumps({'CFBundleExecutable': 'JLShell', 'CFBundleShortVersionString': '1.3.5'})),
            ('MacOS/JLShell', b'x64'),
            ('runtime/Contents/Home/lib/server/libjvm.dylib', b'x64'),
            ('app/JLShell.cfg', b'app.mainclass=unknown'),
            ('app/jlshell-launcher.jar', jar(fallback.LAUNCHER, '0.3.5')),
            ('app/app/jlshell-app-bundled.jar', jar(fallback.APP, '0.3.5')),
        ]:
            with self.subTest(name=name), self.assertRaises(ValueError):
                fallback.verify(self.root, '0.3.6', self.bundle({name: value}))
            self.assertFalse(self.metadata.exists())

    def test_rejects_mac_only_jar_as_universal_update(self):
        self.update.write_bytes(jar(fallback.APP))
        with self.assertRaisesRegex(ValueError, 'native library'):
            fallback.verify(self.root, '0.3.6', self.bundle(), sha(self.update))
        self.assertFalse(self.metadata.exists())


if __name__ == '__main__':
    unittest.main()
