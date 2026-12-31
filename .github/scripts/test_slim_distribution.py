import importlib.util
import struct
import zlib
import tempfile
import unittest
import zipfile
from pathlib import Path

spec = importlib.util.spec_from_file_location('slim', Path(__file__).with_name('slim_distribution.py'))
slim = importlib.util.module_from_spec(spec); spec.loader.exec_module(slim)

class SlimDistributionTest(unittest.TestCase):
    def test_native_matrix_preserves_swing_runtime_contract(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory); source=root/'source.jar'
            entries={'META-INF/MANIFEST.MF':b'Manifest-Version: 1.0\n',
                     'META-INF/services/java.sql.Driver':b'org.sqlite.JDBC',
                     'META-INF/LICENSE':b'license', 'icons/brand/jlshell.png':b'brand',
                     'icons/app_icon.png':b'duplicate', 'com/jlshell/app/Launcher.class':b'app',
                     'com/sun/jna/aix-ppc64/libjnidispatch.a':b'unsupported',
                     'org/bouncycastle/reflective.class':b'keep'}
            entries['com/fazecast/jSerialComm/SerialPort.class'] = b'serial'
            entries.update(dict.fromkeys(slim.SERIAL_NATIVES.values(), b'driver'))
            for os,arch in [('Mac','aarch64'),('Mac','x86_64'),('Linux','x86_64'),('Windows','x86_64'),('Linux-Android','arm')]:
                entries[f'org/sqlite/native/{os}/{arch}/native.so']=b'native'
            for parts in slim.TARGETS.values():
                for prefix, part in zip(slim.NATIVE_PREFIXES[1:], parts[1:]):
                    entries[prefix + part + 'native.so'] = b'native'
            entries.update({'META-INF/versions/11/org/bouncycastle/reflective.class': b'override',
                            'META-INF/versions/11/example/OnlyVersion.class': b'orphan',
                            'META-INF/versions/11/example/readme.txt': b'resource'})
            with zipfile.ZipFile(source,'w') as z:
                for name,data in entries.items():z.writestr(name,data)
            for target in ['universal',*slim.TARGETS]:
                output=root/(target+'.jar');slim.slim(source,output,target)
                with zipfile.ZipFile(output) as z:
                    names=set(z.namelist())
                    self.assertIn('META-INF/LICENSE',names);self.assertIn('META-INF/services/java.sql.Driver',names)
                    self.assertIn('org/bouncycastle/reflective.class',names)
                    expected = set(slim.SERIAL_NATIVES.values()) if target == 'universal' else {slim.SERIAL_NATIVES[target]}
                    self.assertEqual(expected, names.intersection(slim.SERIAL_NATIVES.values()))
                    self.assertNotIn('META-INF/versions/11/org/bouncycastle/reflective.class', names)
                    self.assertIn('META-INF/versions/11/example/OnlyVersion.class', names)
                    self.assertIn('META-INF/versions/11/example/readme.txt', names)
                    self.assertNotIn('icons/app_icon.png',names)
                    self.assertNotIn('com/sun/jna/aix-ppc64/libjnidispatch.a',names)
                    self.assertFalse(any('Android' in n for n in names))
                    self.assertNotIn('javafx/application/Application.class',names)
                    self.assertEqual(4 if target=='universal' else 1,len([n for n in names if n.startswith('org/sqlite/native/')]))

            entries['META-INF/MANIFEST.MF'] += b'Multi-Release: true\n\n'
            with zipfile.ZipFile(source, 'w') as archive:
                for name, data in entries.items():
                    archive.writestr(name, data)
            slim.slim(source, output)
            with zipfile.ZipFile(output) as archive:
                self.assertEqual(archive.read('META-INF/versions/11/org/bouncycastle/reflective.class'), b'override')

    def test_manifest_uses_only_unfolded_main_section(self):
        self.assertTrue(slim.multi_release(b'Multi-ReLEASe: tr\r\n ue\r\n\r\n'))
        self.assertFalse(slim.multi_release(b'Manifest-Version: 1.0\n\nName: something\nMulti-Release: true\n'))

    def test_terminal_font_blocks_preserve_both_weights(self):
        block = 24 * 1024
        regular, bold = b'r' * block + b'R', b'b' * block + b'B' * (block + 1)
        pair = slim.pack_fonts(regular, bold)
        self.assertEqual((len(regular), len(bold), zlib.crc32(regular + bold)), struct.unpack('>III', pair[:12]))
        self.assertEqual(pair[12:], regular[:block] + bold[:block] + b'R' + bold[block:])
        with self.assertRaisesRegex(ValueError, 'font size'):
            slim.pack_fonts(b'', bold)

    def test_uses_target_jdk_not_build_machine(self):
        with tempfile.TemporaryDirectory() as directory:
            release = Path(directory) / 'release'
            for system, arch, expected in [('Darwin', 'aarch64', 'mac-arm64'), ('Mac OS X', 'x86_64', 'mac-x64'),
                                           ('Windows', 'amd64', 'win-x64'), ('Linux', 'x86_64', 'linux-x64')]:
                release.write_text(f'OS_NAME="{system}"\nOS_ARCH="{arch}"\n', encoding='utf-8')
                self.assertEqual(expected, slim.jdk_target(release))
        with self.assertRaisesRegex(ValueError, 'Unsupported distribution platform'):
            slim.resolve_target('Linux', 'riscv64')

    def test_rejects_accidental_javafx_dependency(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / 'source.jar'
            with zipfile.ZipFile(source, 'w') as archive:
                archive.writestr('javafx/application/Application.class', b'fx')
            with self.assertRaisesRegex(ValueError, 'Unexpected JavaFX'):
                slim.slim(source, root / 'output.jar')

if __name__=='__main__':unittest.main()
