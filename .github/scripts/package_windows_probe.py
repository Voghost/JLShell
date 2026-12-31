"""Build a local-only UI test kit from a Windows x64 preview and Maven test classes."""
import argparse
import hashlib
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[2]
CLASSES = ROOT / "app/target/test-classes/com/jlshell/app"
PREFIX = "JLShellPreview/"
APP = PREFIX + "app/app/jlshell-app-bundled.jar"
JAVA = PREFIX + "runtime/bin/java.exe"


def share_runner(destination, digest):
    """Copy only this build from a share, run locally, and return this run's report."""
    if not all(c in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-." for c in destination.name):
        raise ValueError("Use an ASCII package name without shell metacharacters")
    script = r"""@echo off
setlocal EnableExtensions DisableDelayedExpansion
set "SHARE=%~dp0"
set "KIT=%SHARE%__PACKAGE__"
set "RUN=JLShell-Test-__ID__-%RANDOM%-%RANDOM%"
set "LOCAL=%TEMP%\%RUN%"
mkdir "%LOCAL%" || exit /b 2
echo Checking the JLShell UI test kit and extracting it to the local drive...
powershell.exe -NoProfile -NonInteractive -Command "$ErrorActionPreference='Stop'; $zip=Join-Path $env:LOCAL 'kit.zip'; Copy-Item -LiteralPath $env:KIT -Destination $zip; if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne '__DIGEST__') { throw 'Test package checksum mismatch' }; Expand-Archive -LiteralPath $zip -DestinationPath (Join-Path $env:LOCAL 'test')"
if errorlevel 1 goto failed
pushd "%LOCAL%\test" || goto failed
call Run-Windows-Probe.cmd
set "RESULT=%ERRORLEVEL%"
popd
echo Collecting the test report...
powershell.exe -NoProfile -NonInteractive -Command "$ErrorActionPreference='Stop'; $dir=Get-ChildItem -LiteralPath (Join-Path $env:LOCAL 'test') -Directory -Filter 'results-*'; if (@($dir).Count -ne 1) { throw 'Missing report folder' }; $name=$env:RUN+'-build'+[Environment]::OSVersion.Version.Build+'.zip'; $zip=Join-Path $env:LOCAL $name; Compress-Archive -LiteralPath $dir.FullName -DestinationPath $zip; [IO.File]::Copy($zip,(Join-Path $env:SHARE $name),$false)"
if errorlevel 1 goto failed
echo Report saved. Exit code %RESULT%.
exit /b %RESULT%
:failed
echo Could not prepare or return the report. Local run directory: "%LOCAL%"
if /I not "%~1"=="--unattended" pause
exit /b 2
"""
    path = destination.with_name("Run-JLShell-Test-" + digest[:10] + ".cmd")
    with path.open("x", encoding="ascii", newline="\r\n") as output:
        output.write(script.replace("__PACKAGE__", destination.name).replace("__DIGEST__", digest)
                     .replace("__ID__", digest[:10]))
    print(path)


def package(preview, destination):
    probes = BytesIO()
    with ZipFile(probes, "w", ZIP_DEFLATED) as jar:
        for name in ("DesktopStartupSmokeTest$Probe", "WindowsWorkbenchProbe",
                     "WindowsWorkbenchProbe$Area", "WindowsWorkbenchProbe$Dwm"):
            filename = name + ".class"
            jar.write(CLASSES / filename, "com/jlshell/app/" + filename)
    runner = Path(__file__).with_name("Run-Windows-Probe.cmd").read_text(encoding="ascii")
    with ZipFile(preview) as src:
        if JAVA not in src.namelist() or src.testzip() is not None:
            raise ValueError("Missing runtime or damaged input archive")
        with ZipFile(BytesIO(src.read(APP))) as app:
            for name in ("SwingWorkbench", "WorkbenchBar", "TerminalBackdrop", "WindowsWorkbenchLayers",
                         "WindowsTreeLabelUI", "IslandPanel", "SwingTheme", "WindowHeaderSupport",
                         "WindowsSnapSupport", "WindowsSnapSupport$Hook", "WindowsWindowCorners", "WindowsWorkbenchBorder"):
                entry = f"com/jlshell/ui/swing/{name}.class"
                if app.read(entry) != (ROOT / "ui/target/classes" / entry).read_bytes():
                    raise ValueError(f"Outdated {name} in preview")
        with ZipFile(destination, "x", ZIP_DEFLATED) as out:
            for entry in src.namelist():
                if entry == APP or entry.startswith(PREFIX + "runtime/"):
                    if ".." in entry.split("/") or "\\" in entry:
                        raise ValueError("Invalid runtime path")
                    out.writestr(entry[len(PREFIX):], src.read(entry))
            out.writestr("probe.jar", probes.getvalue())
            out.writestr("Run-Windows-Probe.cmd", runner.replace("\n", "\r\n").encode("ascii"))
    with ZipFile(destination) as result:
        if result.testzip() is not None or len(set(result.namelist())) != len(result.namelist()):
            raise ValueError("Invalid test kit")
    digest = hashlib.sha256(destination.read_bytes()).hexdigest()
    print(digest, destination)
    share_runner(destination, digest)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("preview", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    package(args.preview, args.destination)
