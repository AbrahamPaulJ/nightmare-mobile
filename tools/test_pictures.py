"""test_pictures.py -- are the stored pictures and the tests the same set?

Every picture in app/src/test/screenshots is drawn by a test that runs, and every picture a running test asks for is
there. The names come from Roborazzi's own list of a FULL run (build/test-results/roborazzi/debug/results-summary.json),
never from the source: many tests build the name in a loop, and a narrow class adds the window's width to it.

⚠ Only a full green run can say that nobody draws a picture. So it refuses when a test class has no result (a filtered
run), when a test was red (it stopped before its picture), and when a test file is newer than the run.

After a merge with conflicts in the pictures: take either side of each, keep what one side deleted, run
recordRoborazziDebug whole, then --delete. Which pictures go is then the tests' answer, not the merge's.

Usage: python tools/test_pictures.py            (after a full compareRoborazziDebug or recordRoborazziDebug)
       python tools/test_pictures.py --delete   (also deletes the pictures no test drew; git still has them)
Exit: 0 the same set (or the extra ones deleted), 1 not the same, 2 this run cannot tell.
"""
import glob
import json
import os
import re
import subprocess
import sys

from test_classes import test_classes

app = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app")
shots = os.path.join(app, "src", "test", "screenshots")
src = os.path.join(app, "src", "test", "java")
summary = os.path.join(app, "build", "test-results", "roborazzi", "debug", "results-summary.json")
reports = os.path.join(app, "build", "test-results", "testDebugUnitTest")


def cannot(why):
    print(f"cannot tell: {why}")
    sys.exit(2)


def some(names, most=20):
    names = sorted(names)
    return "".join(f"\n   {n}" for n in names[:most]) + (f"\n   and {len(names) - most} more" if len(names) > most else "")


if not os.path.exists(summary):
    cannot("no results-summary.json from Roborazzi: run the whole suite with compareRoborazziDebug")

ran, red, skipped = set(), set(), set()
for path in glob.glob(os.path.join(reports, "TEST-*.xml")):
    text = open(path, encoding="utf-8").read()
    m = re.search(r'<testsuite name="([^"]+)" tests="\d+" skipped="(\d+)" failures="(\d+)" errors="(\d+)"', text)
    if not m:
        cannot(f"{os.path.basename(path)} is not a whole report")
    ran.add(m[1])
    if int(m[3]) + int(m[4]):
        red.add(m[1])
    if int(m[2]):
        skipped.add(m[1])
missed = test_classes(src, last=True) - ran
if missed:
    cannot(f"{len(missed)} test classes have no result, so this was not the whole suite:" + some(missed))
if red:
    cannot("a red test can stop before its picture:" + some(red))
newer = [os.path.relpath(p, src) for p in glob.glob(os.path.join(src, "**", "*.kt"), recursive=True)
         if os.path.getmtime(p) > os.path.getmtime(summary)]
if newer:
    cannot("these test files are newer than the run:" + some(newer))

base = os.path.normcase(os.path.realpath(shots)).replace("\\", "/") + "/"
asked, elsewhere = set(), set()
for r in json.load(open(summary, encoding="utf-8"))["results"]:
    path = r["golden_file_path"].replace("\\", "/")
    if os.path.normcase(path).replace("\\", "/").startswith(base):
        asked.add(path[len(base):])
    else:
        elsewhere.add(path)
if elsewhere:
    cannot("these were drawn into another folder:" + some(elsewhere))
have = {os.path.relpath(p, shots).replace("\\", "/") for p in glob.glob(os.path.join(shots, "**", "*.png"), recursive=True)}
git = subprocess.run(["git", "-C", shots, "ls-files", "-z"], capture_output=True, text=True, encoding="utf-8")
tracked = {n for n in git.stdout.split("\0") if n} if git.returncode == 0 else have

extra, missing, unsaved = have - asked, asked - have, (have & asked) - tracked
print(f"{len(ran)} classes ran, {len(asked)} pictures asked for, {len(have)} in the folder")
if missing:
    print(f"{len(missing)} asked for and not there:" + some(missing))
if unsaved:
    print(f"{len(unsaved)} drawn but not in git:" + some(unsaved))
if extra:
    print(f"{len(extra)} in the folder that no test drew:" + some(extra, 400))
    if skipped:
        print("   ⚠ these classes skipped a test, whose picture would be in that list:" + some(skipped))
if extra and "--delete" in sys.argv:
    for n in extra:
        os.remove(os.path.join(shots, n))
    print(f"deleted {len(extra)}")
    extra = set()
sys.exit(1 if extra or missing or unsaved else 0)
