import contextlib
import io
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from run_windows_probe import check_report


def report_files(motion_source=None):
    files = {"exit-code.txt": "0"}
    for i in (1, 2, 3):
        files[f"startup-{i}.txt"] = (
            "stage=total event=end outcome=workbench-first-paint durationMs=2000\nDESKTOP_STARTUP_READY\n"
        )
    for mode in ("solid", "glass"):
        log = [f"PROBE requested={mode} os=Windows", "PROBE missingGlyphIndex=-1 rowHeight=26"]
        phases = ["initial", "restored"]
        for i in (1, 2, 3):
            phases.extend([f"{i}-maximized", f"{i}-remaximized", f"{i}-normal"])
        for phase in phases:
            file = f"{mode}-{phase}.png"
            files[f"{mode}\\{file}"] = "frame"
            log.append(f"PROBE phase={phase} actual={mode} exposedGreen=0 textMidtones=12 "
                       f"menuVisible=true menuMidtones=20 file={file}")
        if motion_source:
            for action in ("move", "resize"):
                log.append(f"PROBE motion={action} source={motion_source} samples=96 updates=97 travelPx=120 "
                           "totalMs=856.0 edtP95Ms=1.50 gapP95Ms=11.00 gapMaxMs=25.00")
        files[f"{mode}.log"] = "\n".join(log + ["PROBE dragSamples=60 travelPx=120", "PROBE result=PASS"])
    return files


class WindowsReportTest(unittest.TestCase):
    def check(self, files):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "report.zip"
            with ZipFile(path, "w") as archive:
                for name, data in files.items():
                    archive.writestr("results-11-22\\" + name, data)
            with contextlib.redirect_stdout(io.StringIO()) as output:
                check_report(path)
            return output.getvalue()

    def test_windows_paths_and_compatible_frame(self):
        files = report_files()
        self.assertNotIn("PROBE motion=", self.check(files))
        for mode in ("solid", "glass"):
            log = mode + ".log"
            files[log] = files[log].replace("actual=" + mode, "actual=win10-solid")
        self.check(files)

    def test_window_motion_from_drag_or_decorated_peer(self):
        for source in ("drag", "bounds"):
            with self.subTest(source=source):
                output = self.check(report_files(source))
                for mode in ("solid", "glass"):
                    for action in ("move", "resize"):
                        self.assertIn(f"{mode}: PROBE motion={action} source={source} samples=96", output)
                self.assertEqual(4, output.count("gapMaxMs=25.00"))

    def test_partial_motion_report(self):
        files = report_files("bounds")
        files["solid.log"] = report_files()["solid.log"]
        with self.assertRaises(ValueError):
            self.check(files)

    def test_invalid_window_motion(self):
        for original, replacement in (
            ("PROBE motion=move", "PROBE absent"),
            ("motion=move", "motion=resize"),
            ("source=drag", "source=unknown"),
            ("samples=96", "samples=95"),
            ("updates=97", "updates=98"),
            ("updates=97", "updates=1"),
            ("travelPx=120", "travelPx=0"),
            ("totalMs=856.0", "totalMs=0"),
            ("edtP95Ms=1.50", "edtP95Ms=NaN"),
            ("gapP95Ms=11.00", "gapP95Ms=Infinity"),
            ("gapP95Ms=11.00", "gapP95Ms=-1"),
            ("gapMaxMs=25.00", "gapMaxMs=10.00"),
            ("gapMaxMs=25.00", ""),
        ):
            with self.subTest(original=original, replacement=replacement):
                files = report_files("drag")
                files["glass.log"] = files["glass.log"].replace(original, replacement, 1)
                with self.assertRaises(ValueError):
                    self.check(files)

    def test_incomplete_or_inconsistent_evidence(self):
        for key, original, replacement in (
            ("startup-2.txt", "DESKTOP_STARTUP_READY", ""),
            ("exit-code.txt", "0", "2"),
            ("solid\\solid-3-remaximized.png", "frame", ""),
            ("glass.log", "actual=glass", "actual=solid"),
            ("glass.log", "exposedGreen=0", "exposedGreen=150"),
            ("solid.log", "textMidtones=12", "textMidtones=0"),
            ("solid.log", "menuMidtones=20", "menuMidtones=0"),
        ):
            with self.subTest(key=key, original=original):
                files = report_files()
                files[key] = files[key].replace(original, replacement, 1)
                with self.assertRaises((ValueError, RuntimeError)):
                    self.check(files)


if __name__ == "__main__":
    unittest.main()
