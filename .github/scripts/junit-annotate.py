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


def summarise(report_dir: str) -> None:
    """Print the totals as a check notice, then per-class counts to stdout.

    Only the totals become an annotation. The Checks API keeps roughly 30
    annotations per check run and silently drops the newest ones, and this
    script runs twice per job (once after the test step, once on failure), so
    a per-class annotation would spend the whole budget on class names and
    starve the release evidence that is emitted later in the job (signer
    fingerprint, APK digests). Per-class counts stay in the step log.
    """
    rows = []
    total = failed = skipped = 0
    for path in sorted(glob.glob(os.path.join(report_dir, "*.xml"))):
        try:
            root = ET.parse(path).getroot()
        except Exception:
            continue
        cases = list(root.iter("testcase"))
        bad = sum(1 for c in cases if c.findall("failure") or c.findall("error"))
        skip = sum(1 for c in cases if c.findall("skipped"))
        total += len(cases)
        failed += bad
        skipped += skip
        name = os.path.basename(path).replace("TEST-", "").replace(".xml", "").split(".")[-1]
        # No "::notice::" prefix: these go to the step log only, so they must
        # not be picked up as annotations (see the docstring for why).
        rows.append("%s: %d tests, %d failed, %d skipped" % (name, len(cases), bad, skip))
    print(
        "::notice::TEST TOTALS: %d tests, %d failed, %d skipped across %d classes -> %s"
        % (total, failed, skipped, len(rows), "PASSED" if failed == 0 else "FAILED")
    )
    for row in rows:
        print("    " + row)


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: junit-annotate.py <report-dir> [--summary]", file=sys.stderr)
        return 2
    report_dir = sys.argv[1]
    if "--summary" in sys.argv:
        summarise(report_dir)
        return 0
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
                # TEMP DEBUG: dump the full failure body so the thread that
                # blew up can be identified from the Checks API.
                if "setCurrentState" in message or "setCurrentState" in "\n".join(body):
                    for trace_line in body[:80]:
                        print("::error::TRACE %s" % trace_line.strip()[:400])
                printed += 1
                if printed >= 200:
                    return 0
    if printed == 0:
        print("::warning::No JUnit failures found in %s" % report_dir)
    return 0


if __name__ == "__main__":
    sys.exit(main())
