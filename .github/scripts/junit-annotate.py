#!/usr/bin/env python3
"""Re-emit JUnit XML failures as GitHub annotations.

Reading them from the Checks API is the only way to see the real assertion
message when the raw step log is not available. Usage:

    python3 .github/scripts/junit-annotate.py app/build/test-results/testDebugUnitTest
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: junit-annotate.py <report-dir>", file=sys.stderr)
        return 2
    report_dir = sys.argv[1]
    printed = 0
    for path in sorted(glob.glob(os.path.join(report_dir, "*.xml"))):
        try:
            root = ET.parse(path).getroot()
        except Exception as exc:  # malformed report is not a test failure
            print("::warning::Could not parse %s (%s)" % (path, exc))
            continue
        for case in root.iter("testcase"):
            problems = list(case.findall("failure")) + list(case.findall("error"))
            for node in problems:
                message = (node.get("message") or "").strip()
                body = (node.text or "").strip().splitlines()
                detail = message.splitlines()[0][:600] if message else ""
                # Prefer the test's own stack frame: it names the exact line that
                # failed, which is what makes a red CI run diagnosable.
                where = ""
                for line in body:
                    if "Test.kt:" in line:
                        where = line.strip()[:300]
                        break
                if not where:
                    for line in body:
                        if "Exception" in line or "Error" in line:
                            where = line.strip()[:300]
                            break
                name = "%s.%s" % (case.get("classname", "?"), case.get("name", "?"))
                print("::error::%s :: %s | %s" % (name[:200], detail, where))
                printed += 1
                if printed >= 200:
                    return 0
    if printed == 0:
        print("::warning::No JUnit failures found in %s" % report_dir)
    return 0


if __name__ == "__main__":
    sys.exit(main())
