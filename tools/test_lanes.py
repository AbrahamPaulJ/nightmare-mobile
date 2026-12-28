"""test_lanes.py -- write app/src/test/lanes.txt: the order Gradle hands test classes to the 3 test JVMs.

Why: Gradle gives class number k to worker (k mod 3), fixed in advance, not to whichever worker is free. In the
alphabetical order the heavy Compose classes landed on one worker and the other two sat idle for the last ~100 s of a
323 s run (notes/HANDOFF.md §3c). This script balances the three workers from the newest FULL run's own per-class
times, and spreads the Robolectric classes evenly down each worker's list so that no 30-class JVM holds more than its
share of them (the JVMs are recycled every 30 classes because state builds up across Compose classes).
`app/build.gradle.kts` reads lanes.txt; a class missing from it still runs, at the end, outside the balance.

A full run's XMLs: `app/build.gradle.kts` copies them to app/build/test-times/<when>/, because the next filtered run
(--tests) replaces app/build/test-results/testDebugUnitTest with its few classes. A run that measured under 90% of the
test classes is refused; the few classes added after the run get the median time of their kind.

Usage: python tools/test_lanes.py            (after a full run; commit the new lanes.txt)
       python tools/test_lanes.py --check    (says which test classes lanes.txt misses and fails when more than
                                              STALE do; prints the predicted per-worker load; writes nothing)
"""
import glob
import os
import re
import sys

LANES = 3
FULL = 200  # a run with fewer classes is a filtered rerun; app/build.gradle.kts keeps runs from the same count
STALE = 10  # --check fails when more test classes than this are missing from lanes.txt
here = os.path.dirname(os.path.abspath(__file__))
root = os.path.join(here, "..")
src = os.path.join(root, "app", "src", "test", "java")
lanes_txt = os.path.join(root, "app", "src", "test", "lanes.txt")


def simple(name):
    return name.rsplit(".", 1)[-1]


def test_classes():
    """Full names of the top-level test classes in app/src/test: a class with a @Test, or one extending such a class
    (the Narrow* subclasses). ResultsFullscreenTest is left out: app/build.gradle.kts runs it last of all, whatever
    the list says."""
    has_test, runnable, supers = {}, {}, {}
    top = re.compile(r"^((?:(?:open|abstract|internal|private|data) )*)class (\w+)([^\n{]*)", re.M)
    for path in glob.glob(os.path.join(src, "**", "*.kt"), recursive=True):
        text = open(path, encoding="utf-8").read()
        pkg = re.search(r"^package ([\w.]+)", text, re.M)
        prefix = pkg[1] + "." if pkg else ""
        decls = list(top.finditer(text))
        for i, m in enumerate(decls):
            body = text[m.start():decls[i + 1].start() if i + 1 < len(decls) else len(text)]
            sup = re.search(r":\s*([\w.]+)\(", m[3])
            has_test[prefix + m[2]] = re.search(r"@Test\b", body) is not None
            runnable[prefix + m[2]] = "abstract" not in m[1] and "private" not in m[1]
            supers[prefix + m[2]] = simple(sup[1]) if sup else ""
    tests = {n for n, t in has_test.items() if t}
    changed = True
    while changed:
        changed = False
        names = {simple(t) for t in tests}
        for n, sup in supers.items():
            if n not in tests and sup in names:
                tests.add(n)
                changed = True
    return {n for n in tests if runnable[n] and simple(n) != "ResultsFullscreenTest"}


def newest_full_run():
    """The XMLs of the newest run that held at least FULL classes: a kept copy, or the live folder if no filtered
    run has replaced it yet."""
    live = os.path.join(root, "app", "build", "test-results", "testDebugUnitTest")
    runs = []
    for folder in glob.glob(os.path.join(root, "app", "build", "test-times", "*")) + [live]:
        xmls = glob.glob(os.path.join(folder, "TEST-*.xml"))
        if len(xmls) >= FULL:
            runs.append((max(os.path.getmtime(p) for p in xmls), folder, xmls))
    return max(runs) if runs else (0, None, [])


known = test_classes()
stale = False
if "--check" in sys.argv:
    listed = set()
    if os.path.exists(lanes_txt):
        listed = {s.strip() for s in open(lanes_txt, encoding="utf-8") if s.strip() and not s.startswith("#")}
    missing = sorted(known - listed)
    stale = len(missing) > STALE
    print(f"{len(missing)} of {len(known)} test classes are not in lanes.txt (they run last, outside the balance)"
          + ("; refresh it with python tools/test_lanes.py after a full run" if stale else ""))
    for n in missing[:20]:
        print("  ", n)

_, folder, reports = newest_full_run()
if not reports:
    if "--check" in sys.argv:
        sys.exit(1 if stale else 0)
    sys.exit(f"no full run (at least {FULL} classes) under app/build/test-times or app/build/test-results/"
             "testDebugUnitTest: run the whole suite first")

cost = {}
for path in reports:
    text = open(path, encoding="utf-8").read()
    m = re.search(r'<testsuite name="([^"]+)" tests="(\d+)".*?time="([\d.]+)"', text)
    if m and "ResultsFullscreenTest" not in m[1]:  # always the last class, not placed by this list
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

# ⚠ A partial run must not become the order: every class it missed would fall to the unbalanced tail.
unmeasured = sorted(known - {c.split("$")[0] for c in cost})
if len(unmeasured) > len(known) // 10:
    sys.exit(f"{folder} measured {len(known) - len(unmeasured)} of {len(known)} test classes: run the whole suite first")
for kind in (True, False):  # classes added after the run: the median time of their kind
    times = sorted(t for c, t in cost.items() if (simple(c) in robo) == kind)
    for c in unmeasured:
        if (simple(c) in robo) == kind:
            cost[c] = times[len(times) // 2] if times else 1.0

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
if stale:
    sys.exit(1)
