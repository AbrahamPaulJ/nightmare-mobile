"""Summarise the JUnit XML reports of an app-tests run (.github/workflows/app-tests.yml).

Writes a short Markdown report (totals, then one line per failed test: class, test, the first lines of its
message) to the file given as the first argument, prints it to the log, and appends it to the job summary when
GITHUB_STEP_SUMMARY is set. Exit code 1 when a test failed or no report was found, so `gh run view --log-failed`
shows the failures; 0 otherwise.

    python .github/ci/test_summary.py failures.md "<title>" [note ...]
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

out = sys.argv[1]
title = sys.argv[2] if len(sys.argv) > 2 else "Unit tests"
notes = sys.argv[3:]

reports = sorted(glob.glob("app/build/test-results/**/TEST-*.xml", recursive=True))
tests = failed = skipped = 0
seconds = 0.0
fails = []
skips = []
slow = []
for path in reports:
    try:
        suite = ET.parse(path).getroot()
    except ET.ParseError as e:
        fails.append((os.path.basename(path), "(report)", "unreadable report: %s" % e))
        continue
    task = os.path.basename(os.path.dirname(path))
    slow.append((float(suite.get("time", "0") or 0), suite.get("name", "?"), task))
    for case in suite.iter("testcase"):
        tests += 1
        seconds += float(case.get("time", "0") or 0)
        bad = case.find("failure")
        if bad is None:
            bad = case.find("error")
        if bad is not None:
            failed += 1
            msg = (bad.get("message") or bad.text or "").strip().splitlines()
            fails.append((case.get("classname", "?"), case.get("name", "?"), " / ".join(m.strip() for m in msg[:3])[:400]))
        elif case.find("skipped") is not None:
            skipped += 1
            skips.append((case.get("classname", "?"), case.get("name", "?")))

lines = ["## %s" % title, ""]
lines += ["- %s" % n for n in notes if n]
if not reports:
    lines.append("- **No test report was written**: the build failed before any test ran (read the Gradle step's log).")
else:
    lines.append("- **%d tests, %d failed, %d skipped** in %d classes (%.0f s of test time)." % (
        tests, failed, skipped, len(reports), seconds))
# Roborazzi's own count of the goldens it compared (verifyRoborazzi writes it; a plain test task writes none).
# ⚠ In a folder of the variant's name since the Roborazzi of 1.6.492.
rz = next(iter(glob.glob("app/build/test-results/roborazzi/**/results-summary.json", recursive=True)), None)
if rz:
    import json
    try:
        z = json.load(open(rz, encoding="utf-8")).get("summary", {})
        lines.append("- Goldens compared by Roborazzi: **%s**, %s unchanged, %s changed, %s added (no golden yet)." % (
            z.get("total"), z.get("unchanged"), z.get("changed"), z.get("added")))
    except (ValueError, OSError) as e:
        lines.append("- Roborazzi's summary is unreadable: %s" % e)
elif reports:
    lines.append("- Goldens compared by Roborazzi: **none** on this job.")
code = os.environ.get("CODE", "")
if reports and not fails and code not in ("", "0"):
    lines.append("- **Gradle failed although no test did** (exit %s): a build or task error, read the failed step's log "
                 "(`gh run view <id> --log-failed`, the lines after `What went wrong`)." % code)
if fails:
    lines += ["", "| class | test | message |", "|---|---|---|"]
    for cls, name, msg in fails:
        lines.append("| `%s` | `%s` | %s |" % (cls, name, msg.replace("|", "\\|")))
if skips:
    lines += ["", "Skipped by the test itself (`assumeTrue`: mostly a local model file this machine does not have):", ""]
    lines += ["- `%s`: `%s`" % s for s in sorted(skips)]
if slow:
    lines += ["", "<details><summary>Slowest classes</summary>", "", "| s | class | task |", "|---|---|---|"]
    for t, name, task in sorted(slow, reverse=True)[:15]:
        lines.append("| %.1f | `%s` | %s |" % (t, name, task))
    lines += ["", "</details>"]
text = "\n".join(lines) + "\n"

with open(out, "w", encoding="utf-8") as f:
    f.write(text)
summary = os.environ.get("GITHUB_STEP_SUMMARY")
if summary:
    with open(summary, "a", encoding="utf-8") as f:
        f.write(text)
print(text)
for cls, name, msg in fails:
    print("::error title=%s::%s: %s" % (cls.split(".")[-1], name, msg))
sys.exit(1 if fails or not reports or code not in ("", "0") else 0)
