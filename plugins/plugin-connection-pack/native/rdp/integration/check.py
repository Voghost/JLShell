"""Run the isolated test server against a packaged plugin. No real credentials are needed."""
import argparse
import hashlib
import os
from pathlib import Path
import secrets
import ssl
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
TARGET = HERE.parent / "target" / "integration"
SERVER = TARGET / "debug" / ("rdp-test-server.exe" if os.name == "nt" else "rdp-test-server")
M2 = Path.home() / ".m2" / "repository"


def run_client(directory, classpath, matching_name):
    san = "IP:127.0.0.1" if matching_name else "DNS:wrong.invalid"
    subprocess.run(["openssl", "req", "-newkey", "rsa:2048", "-x509", "-sha256", "-nodes",
                    "-days", "1", "-subj", "/CN=loopback", "-addext", "subjectAltName=" + san,
                    "-addext", "extendedKeyUsage=serverAuth", "-addext", "basicConstraints=CA:FALSE",
                    "-out", "cert.pem", "-keyout", "key.pem"], cwd=directory, check=True,
                   stderr=subprocess.PIPE)
    der = ssl.PEM_cert_to_DER_cert((directory / "cert.pem").read_text())
    fingerprint = hashlib.sha256(der).hexdigest().upper()
    fingerprint = ":".join(fingerprint[i:i + 2] for i in range(0, len(fingerprint), 2))
    env = dict(os.environ, RDP_TEST_TOKEN=secrets.token_hex(12))
    with subprocess.Popen([SERVER], stdout=subprocess.PIPE, text=True, cwd=directory, env=env) as server:
        try:
            port = str(int(server.stdout.readline().strip()))
            subprocess.run(["java", "-Xss8m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED",
                            "-cp", classpath, "com.jlshell.connectionpack.rdp.RdpLoopback", port, fingerprint]
                           + ([] if matching_name else ["mismatch"]), cwd=directory, env=env,
                           timeout=35, check=True)
        finally:
            server.terminate()
            output, _ = server.communicate(timeout=5)
    expected = ["KEY_DOWN", "KEY_UP", "MOUSE_DOWN", "MOUSE_UP", "WHEEL"] if matching_name else []
    if output.splitlines() != expected:
        raise AssertionError(f"Unexpected keyboard or mouse events: {output!r}")
    if matching_name:
        print("Server confirmed keyboard, mouse and wheel events.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("plugin", type=Path)
    parser.add_argument("--jna", type=Path, default=M2 / "net/java/dev/jna/jna/5.17.0/jna-5.17.0.jar")
    parser.add_argument("--api", type=Path, default=M2 / "net/oomn/jlshell/plugin-api/0.1.0.RELEASE/plugin-api-0.1.0.RELEASE.jar")
    args = parser.parse_args()
    subprocess.run(["cargo", "build", "--locked", "--target-dir", TARGET], cwd=HERE, check=True)
    with tempfile.TemporaryDirectory(prefix="rdp-test-") as temp:
        cp = os.pathsep.join(str(path.resolve(strict=True)) for path in
                             (Path(temp), args.plugin, args.jna, args.api))
        subprocess.run(["javac", "--release", "21", "-cp", cp, "-d", temp, HERE / "RdpLoopback.java"], check=True)
        run_client(Path(temp), cp, True)
        run_client(Path(temp), cp, False)


if __name__ == "__main__":
    main()
