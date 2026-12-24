"""Run a trusted UI test kit on the SSH user's signed-in Windows desktop."""
import argparse
import hashlib
import math
from pathlib import Path
import re
import statistics
import subprocess
import tempfile
import uuid
from zipfile import ZipFile

from package_windows_probe import share_runner


OPTIONS = [
    "-oBatchMode=yes", "-oStrictHostKeyChecking=yes", "-oUpdateHostKeys=no",
    "-oForwardAgent=no", "-oClearAllForwardings=yes", "-oConnectTimeout=10",
    "-oPreferredAuthentications=publickey",
]


def check_motion(mode, log):
    lines = [line for line in log.splitlines() if line.startswith("PROBE motion=")]
    if not lines:
        return False  # Earlier kits only measured the sidebar.
    rows = [dict(re.findall(r"(\w+)=(\S+)", line)) for line in lines]
    if len(rows) != 2 or {row.get("motion") for row in rows} != {"move", "resize"}:
        raise ValueError(f"Incomplete {mode} window motion")
    if len({row.get("source") for row in rows}) != 1 or rows[0].get("source") not in {"drag", "bounds"}:
        raise ValueError(f"Unexpected {mode} motion source")
    for row in rows:
        samples, updates, travel = (int(row.get(key, "")) for key in ("samples", "updates", "travelPx"))
        total, edt, gap, longest = (float(row.get(key, "")) for key in
                                    ("totalMs", "edtP95Ms", "gapP95Ms", "gapMaxMs"))
        # WindowsWorkbenchProbe sends 96 inputs, then release can update the bounds once more.
        # The shortest requested stroke is 10 px and the probe requires at least half of it.
        if (samples != 96 or not 2 <= updates <= samples + 1 or travel < 5
                or not all(math.isfinite(t) and t >= 0 for t in (total, edt, gap, longest))
                or total == 0 or gap > longest):
            raise ValueError(f"Invalid {mode} {row['motion']} measurements")
    for line in lines:
        print(f"{mode}: {line}")
    return True


def check_report(path):
    """Validate fresh evidence, not just the task scheduler's result code."""
    with ZipFile(path) as archive:
        files = [info for info in archive.infolist() if not info.filename.endswith(("/", "\\"))]
        names = [info.filename.replace("\\", "/").partition("/") for info in files]
        if len({name[0] for name in names}) != 1 or not re.fullmatch(r"results-\d+-\d+", names[0][0]):
            raise ValueError("Expected one run directory")
        entries = {name[2]: info for name, info in zip(names, files)}
        if archive.testzip() is not None or len(entries) != len(files):
            raise ValueError("Damaged report or unexpected archive entries")

        def read(name):
            return archive.read(entries[name]).decode("utf-8", errors="replace")

        code = int(read("exit-code.txt").strip())
        if code != 0:
            raise RuntimeError(f"Probe returned {code}. See {path}")
        timings = []
        for i in range(1, 4):
            startup = read(f"startup-{i}.txt")
            match = re.search(r"stage=total event=end outcome=workbench-first-paint durationMs=(\d+)", startup)
            if not match or "DESKTOP_STARTUP_READY" not in startup:
                raise ValueError(f"Incomplete startup {i}")
            timings.append(int(match[1]))
        print(f"Startup first paint median: {statistics.median(timings)} ms")
        phases = {"initial", "restored"} | {
            f"{n}-{state}" for n in (1, 2, 3) for state in ("maximized", "remaximized", "normal")
        }
        motion_modes = set()
        for mode in ("solid", "glass"):
            log = read(f"{mode}.log")
            drag = re.search(r"PROBE dragSamples=60 .*", log)
            if ("PROBE result=PASS" not in log or not drag or "missingGlyphIndex=-1 " not in log
                    or f"PROBE requested={mode} " not in log):
                raise ValueError(f"Missing {mode} drag measurements or test result")
            rows = [dict(re.findall(r"(\w+)=(\S+)", line))
                    for line in log.splitlines() if line.startswith("PROBE phase=")]
            if len(rows) != len(phases) or {row["phase"] for row in rows} != phases:
                raise ValueError(f"Incomplete {mode} transitions")
            actual = {row["actual"] for row in rows}
            if len(actual) != 1 or not actual <= {mode, "win10-solid"}:
                raise ValueError(f"Unexpected mode in {mode} run")
            for row in rows:
                name = f"{mode}-{row['phase']}.png"
                if (row["file"] != name or entries[f"{mode}/{name}"].file_size == 0
                        or int(row["exposedGreen"]) > 16 or int(row["textMidtones"]) == 0
                        or (row["menuVisible"] == "true" and int(row["menuMidtones"]) == 0)):
                    raise ValueError(f"Invalid frame {name}")
            print(f"{mode}: {rows[0]['actual']}, {len(rows)} frames, "
                  f"max exposedGreen={max(int(r['exposedGreen']) for r in rows)}, {drag[0]}")
            if check_motion(mode, log):
                motion_modes.add(mode)
        if motion_modes and motion_modes != {"solid", "glass"}:
            raise ValueError("Window motion is missing from one of the two runs")


# Trigger once as the signed-in user. No password, elevation, logon trigger or persistent agent.
TASK = r"""
$ErrorActionPreference='Stop';
$user=[Security.Principal.WindowsIdentity]::GetCurrent().Name;
$dir=Join-Path $env:USERPROFILE '__ID__';
$task='__ID__';
if (!(Test-Path -LiteralPath (Join-Path $dir '__CMD__'))) { throw 'SFTP home must match USERPROFILE' };
$principal=New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited;
$action=New-ScheduledTaskAction -Execute $env:ComSpec -WorkingDirectory $dir -Argument '/d /c __CMD__ --unattended';
$settings=New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Minutes 5) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries;
Register-ScheduledTask -TaskName $task -Principal $principal -Action $action -Settings $settings | Out-Null;
try {
    Start-ScheduledTask -TaskName $task;
    $until=(Get-Date).AddMinutes(5);
    do {
        Start-Sleep -Seconds 2;
        $state=(Get-ScheduledTask -TaskName $task).State;
        $status=Get-ScheduledTaskInfo -TaskName $task;
        if ((Get-Date) -ge $until) { Stop-ScheduledTask -TaskName $task; throw 'Probe timed out' };
    } while ($state -in 'Running','Queued' -or $status.LastTaskResult -eq 267011);
    $zip=@(Get-ChildItem -LiteralPath $dir -Filter 'JLShell-Test-*-build*.zip' -File);
    if ($zip.Count -ne 1) { throw ('No report. Check the desktop login. Task code ' + $status.LastTaskResult) };
    Write-Output ('REPORT=' + $zip[0].Name);
} finally { Unregister-ScheduledTask -TaskName $task -Confirm:$false }
"""


def run(host, kit, output, options):
    if not re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.@-]*", host):
        raise ValueError("Use an SSH alias or user@host")
    if not re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.-]*\.zip", kit.name, re.IGNORECASE):
        raise ValueError("Use a simple local ZIP filename")
    digest = hashlib.sha256(kit.read_bytes()).hexdigest()
    run_id = "JLShellProbe-" + uuid.uuid4().hex
    runner = f"Run-JLShell-Test-{digest[:10]}.cmd"

    def transfer(directory, batch):
        subprocess.run(["sftp", *options, "-b", "-", host], cwd=directory, input=batch,
                       text=True, timeout=180, check=True)

    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as work:
        # Generate the wrapper from the local checkout. Never execute a script from a remote share.
        share_runner(Path(work) / kit.name, digest)
        transfer(kit.parent, f"mkdir {run_id}\nput {kit.name} {run_id}/{kit.name}\n")
        transfer(work, f"put {runner} {run_id}/{runner}\n")
    script = TASK.replace("__ID__", run_id).replace("__CMD__", runner).replace("\n", " ")
    command = 'powershell.exe -NoProfile -NonInteractive -Command "& { ' + script + ' }"'
    result = subprocess.run(["ssh", *options, "-T", host, command], timeout=340, check=True,
                            stdout=subprocess.PIPE, encoding="utf-8", errors="replace")
    match = re.search(rf"^REPORT=(JLShell-Test-{digest[:10]}-\d+-\d+-build\d+\.zip)$",
                      result.stdout, re.MULTILINE)
    if not match:
        raise RuntimeError(f"No matching report in {run_id}")
    name = match[1]
    with tempfile.TemporaryDirectory(dir=output) as download:
        transfer(download, f"get {run_id}/{name}\n")
        path = output / f"{run_id}-{name}"
        report = Path(download) / name
        with ZipFile(report) as archive:
            if archive.testzip() is not None:
                raise ValueError("Corrupt transfer, leaving the remote report in " + run_id)
        report.rename(path)
    print(path.resolve(), flush=True)
    transfer(output, f"rm {run_id}/{runner}\nrm {run_id}/{kit.name}\nrm {run_id}/{name}\nrmdir {run_id}\n")
    check_report(path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", help="SSH alias or user@host with a verified known_hosts entry")
    parser.add_argument("kit", type=Path, help="Trusted local test ZIP from package_windows_probe.py")
    parser.add_argument("--output", type=Path, default=Path("target/windows-reports"))
    parser.add_argument("--config", type=Path, help="Optional OpenSSH client config")
    args = parser.parse_args()
    options = OPTIONS + (["-F", str(args.config.resolve())] if args.config else [])
    run(args.host, args.kit.resolve(), args.output, options)
