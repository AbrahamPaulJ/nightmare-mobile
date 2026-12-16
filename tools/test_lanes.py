"""test_lanes.py -- write app/src/test/lanes.txt: the order Gradle hands test classes to the 3 test JVMs.

Why: Gradle gives class number k to worker (k mod 3), fixed in advance, not to whichever worker is free. In the
alphabetical order the heavy Compose classes landed on one worker and the other two sat idle for the last ~100 s of a
323 s run (notes/HANDOFF.md §3c). This script balances the three workers from the last run's own per-class times
(app/build/test-results/testDebugUnitTest/*.xml), and spreads the Robolectric classes evenly down each worker's list so
that no 30-class JVM holds more than its share of them (the JVMs are recycled every 30 classes because state builds up
across Compose classes). `app/build.gradle.kts` reads lanes.txt; a class missing from it still runs, at the end.

Usage: python tools/test_lanes.py            (after a green full run; commit the new lanes.txt)
       python tools/test_lanes.py --check    (prints the predicted per-worker load, writes nothing)
"""
import glob
import os
import re
import sys

LANES = 3
here = os.path.dirname(os.path.abspath(__file__))
root = os.path.join(here, "..")
reports = glob.glob(os.path.join(root, "app", "build", "test-results", "testDebugUnitTest", "TEST-*.xml"))
if not reports:
    sys.exit("no reports under app/build/test-results/testDebugUnitTest: run the suite first")

cost = {}
for path in reports:
    text = open(path, encoding="utf-8").read()
    m = re.search(r'<testsuite name="([^"]+)" tests="(\d+)".*?time="([\d.]+)"', text)
    if m and "ResultsFullscreenTest" not in m[1]:  # its own JVM and task
        cost[m[1]] = float(m[3])

# Robolectric classes: declared with the runner, or extending one that is (the Narrow* subclasses).
decl = {}
for path in glob.glob(os.path.join(root, "app", "src", "test", "java", "**", "*.kt"), recursive=True):
    text = open(path, encoding="utf-8").read()
    for m in re.finditer(r"((?:@\w+(?:\([^)]*\))?\s*\n)*)\s*(?:open |abstract )?class (\w+)\s*(?::\s*([\w.]+)\()?", text):
        decl[m[2]] = ("RobolectricTestRunner" in m[1], (m[3] or "").split(".")[-1])
robo = {n for n, (r, _) in decl.items() if r}
changed = True
while changed:
    changed = False
    for n, (_, sup) in decl.items():
        if n not in robo and sup in robo:
            robo.add(n)
            changed = True

heavy = sorted((c for c in cost if c.rsplit(".", 1)[-1] in robo), key=lambda c: -cost[c])
light = sorted((c for c in cost if c.rsplit(".", 1)[-1] not in robo), key=lambda c: -cost[c])
lanes = [[] for _ in range(LANES)]
load = [0.0] * LANES
for c in heavy:  # longest first onto the least loaded worker
    i = load.index(min(load))
    lanes[i].append(c)
    load[i] += cost[c]
total = len(cost)
share = [total // LANES + (1 if i < total % LANES else 0) for i in range(LANES)]
for c in light:  # the rest only evens the class counts, so every worker restarts its JVM at the same points
    i = max(range(LANES), key=lambda k: share[k] - len(lanes[k]))
    lanes[i].append(c)
    load[i] += cost[c]

ordered = []
for lane in lanes:  # robolectric classes spread evenly through the lane, heaviest first within them
    h = [c for c in lane if c.rsplit(".", 1)[-1] in robo]
    l = [c for c in lane if c.rsplit(".", 1)[-1] not in robo]
    out = []
    placed = 0
    for k in range(len(lane)):
        want_heavy = bool(h) and (not l or (k + 1) * len(h + [None] * placed) / len(lane) > placed)
        if want_heavy:
            out.append(h.pop(0))
            placed += 1
        else:
            out.append(l.pop(0))
    ordered.append(out)

order = []
for pos in range(max(len(x) for x in ordered)):
    for lane in ordered:
        if pos < len(lane):
            order.append(lane[pos])

print(f"{len(cost)} classes, {len(heavy)} Robolectric; predicted load per worker (class time, s): "
      + ", ".join(f"{x:.0f}" for x in load) + f"; ideal {sum(load) / LANES:.0f}")
if "--check" not in sys.argv:
    out = os.path.join(root, "app", "src", "test", "lanes.txt")
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Written by tools/test_lanes.py: the order Gradle hands classes to its 3 test JVMs. Do not edit.\n")
        f.write("\n".join(order) + "\n")
    print("wrote", os.path.relpath(out, root))
