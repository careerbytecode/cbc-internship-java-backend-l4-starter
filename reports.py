"""The 10 reports users sent about the Level 3 app live in Reports.java. Run all: python reports.py   One: python reports.py B3
(exit code 0 = the app behaves right). OK = behaves right, BUG = the report is real."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # so Python finds fixkit.py next to this file
from fixkit import run_reports

if __name__ == "__main__":
    code, lines = run_reports(sys.argv[1:])
    print("\n".join(lines))
    sys.exit(code)
