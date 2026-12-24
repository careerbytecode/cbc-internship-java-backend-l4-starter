"""Tools for fixing (plain Python 3; your app stays Java): patch one exact piece of code, and run the user reports
(Reports.java) against a fresh compile of app/*.java, so a fix is really in. Needs a JDK 17+ (see shop4_data.py)."""
import glob, os, subprocess, sys

ROOT = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ROOT)
import shop4_data as V


def patch(path, old, new):
    """Replace the buggy code (old) with the fix (new) in one file. Safe to run twice."""
    p = os.path.join(ROOT, path); s = open(p, encoding="utf-8").read()
    if new in s:
        return "already fixed"
    if old not in s:
        return "the code was changed by hand: fix it yourself, then run the report"
    open(p, "w", encoding="utf-8").write(s.replace(old, new, 1))
    return "fixed"


def my_set():
    try:
        return int(open(os.path.join(ROOT, "my_set.txt")).read().strip())
    except (OSError, ValueError):
        return 1


def run_reports(ids=()):
    """Compile app/*.java + Reports.java and run the reports. Returns (exit code, output lines)."""
    os.chdir(ROOT)
    V.write_data(my_set())
    V.javac(sorted(glob.glob("app/*.java")) + ["Reports.java"])
    env = dict(os.environ); env.pop("JAVA_TOOL_OPTIONS", None); env.pop("_JAVA_OPTIONS", None)
    r = subprocess.run(["java", "-cp", "build", "Reports"] + list(ids), capture_output=True, text=True, timeout=120, env=env)
    return r.returncode, r.stdout.splitlines()


def report_ok(rid):
    """True when user report rid behaves right now."""
    return run_reports([rid])[0] == 0


def reports():
    """The 10 reports as (id, what the user wrote, is it a real bug?)."""
    out = []
    for line in run_reports(["--list"])[1]:
        rid, kind, said = line.split(" | ", 2)
        out.append((rid, said, kind == "real"))
    return out
