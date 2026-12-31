"""Compile an isolated, embeddable WeirdX display. No network access at build or run time."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parent
out = Path(sys.argv[1]).resolve() / "x11"
out.mkdir(parents=True, exist_ok=True)
home = os.environ.get("JAVA_HOME")
javac = str(Path(home) / "bin" / "javac") if home else "javac"
# The plugin owns network I/O and authenticates every socket before handing streams to the
# display. Never build the legacy listener, applet, remote execution or script entry points.
skip = {"WeirdXBeanInfo", "DisplaySocket", "XRexec", "XDMCP", "XJSExtension"}
with tempfile.TemporaryDirectory() as work, zipfile.ZipFile(root / 'weirdx-sources.zip') as source:
    work = Path(work)
    classes = work / 'classes'
    classes.mkdir()
    with zipfile.ZipFile(out / 'display-sources.zip', 'w', zipfile.ZIP_DEFLATED) as modified:
        for name in source.namelist():
            path = Path(name)
            if path.suffix != '.java' or path.stem in skip:
                continue
            text = source.read(name).decode('latin1')
            if path.stem == 'WeirdX':
                text = text[:text.index("  static XRexec")] + """
  static String alphaBackground=null;
  static WeirdX weirdx;
  static final int InBrowser=0, Rootless=1, RootlessWM=2;
  void weirdx_init(Container container){
""" + text[text.index("    Class c=null;"):text.index("    if(jesd!=null)")] + "  }\n}\n"
                text = text.replace("extends Applet", "")
            if path.stem == "RootWindow":
                text = text[:text.index('    else if (rootwindow instanceof Applet)')] + text[text.index('    else{\n      rootwindow.add'):]
            if path.stem == "Window":
                # A standalone owner frame is only used by rootless mode.
                text = text.replace("static java.awt.Frame owner=new java.awt.Frame();", "static java.awt.Frame owner=null;")
            if path.stem == "DDXWindowImpSwing":
                # Buffered surfaces also work before the tab is visible and during docking.
                text = text.replace('  DDXWindowImpSwing(){', '''
  public Image createImage(int width, int height) {
    if (width < 1 || height < 1 || (long)width * height > 16777216L) throw new IllegalArgumentException();
    return new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
  }
  DDXWindowImpSwing(){''')
            text = text.replace('import java.applet.*;', '')
            if text != source.read(name).decode('latin1'):
                text = '// JLShell 2026-12-31: Embedded Swing display, no applet or standalone socket listener.\n' + text
            (work / path.name).write_text(text, encoding='utf-8')
            modified.writestr(name, text)
        modified.write(root / 'EmbeddedDisplay.java', 'com/jcraft/weirdx/EmbeddedDisplay.java')
        modified.write(root / 'COPYING', 'COPYING')
        modified.writestr("BUILD.txt", "javac -encoding UTF-8 --release 21 -d classes com/jcraft/weirdx/*.java\n")
    subprocess.run([javac, "-encoding", "UTF-8", "--release", "21", "-Xlint:none", "-d", str(classes),
                    str(root / "EmbeddedDisplay.java"), *map(str, sorted(work.glob("*.java")))], check=True)
    with zipfile.ZipFile(out / 'display.zip', 'w', zipfile.ZIP_DEFLATED) as compiled:
        for name in sorted(classes.rglob('*.class')):
            compiled.write(name, name.relative_to(classes).as_posix())
