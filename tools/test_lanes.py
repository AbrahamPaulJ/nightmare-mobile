"""test_lanes.py -- write app/src/test/lanes.txt: the order Gradle hands test classes to the 3 test JVMs.

Why: Gradle gives class number k to worker (k mod 3), fixed in advance, not to whichever worker is free. In the
alphabetical order the heavy Compose classes landed on one worker and the other two sat idle for the last ~100 s of a
323 s run (notes/HANDOFF.md §3c). This script balances the three workers from the newest FULL run's own per-class
times. `app/build.gradle.kts` reads lanes.txt; a class missing from it still runs, at the end, outside the balance.

One graphics mode in each JVM (2026-12-29): Robolectric builds an Android per mode, the first test in it pays up to 8 s,
and with both modes in nearly every JVM 21 JVMs built 40. The JVMs restart every forkEvery classes, so a worker's list
is cut into JVMs here, and each takes native or default classes, never both; plain classes fill the gaps. An Android
wears out after a number of Compose classes (state builds up until Compose is never idle): at most COMPOSE of them each.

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
COMPOSE = 8  # the most Compose classes in one JVM: the most that a green run had
FULL = 200  # a run with fewer classes is a filtered rerun; app/build.gradle.kts keeps runs from the same count
STALE = 10  # --check fails when more test classes than this are missing from lanes.txt
here = os.path.dirname(os.path.abspath(__file__))
root = os.path.join(here, "..")
src = os.path.join(root, "app", "src", "test", "java")
lanes_txt = os.path.join(root, "app", "src", "test", "lanes.txt")
fork = re.search(r"^\s*forkEvery = (\d+)", open(os.path.join(root, "app", "build.gradle.kts"), encoding="utf-8").read(), re.M)
if not fork:
    sys.exit("app/build.gradle.kts has no forkEvery: this script cuts the lists into JVMs of that many classes")
JVM = int(fork[1])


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

# What each class needs, its own annotations and body or those of the class it extends (the Narrow* subclasses).
decl = {}
for path in glob.glob(os.path.join(src, "**", "*.kt"), recursive=True):
    text = open(path, encoding="utf-8").read()
    found = list(re.finditer(r"^((?:@.*\n)*)(?:(?:open|abstract|internal|private|data) )*class (\w+)([^\n{]*)", text, re.M))
    for i, m in enumerate(found):
        body = text[m.start():found[i + 1].start() if i + 1 < len(found) else len(text)]
        sup = re.search(r":\s*([\w.]+)\(", m[3])
        decl[m[2]] = {"robo": "RobolectricTestRunner" in m[1], "native": "Mode.NATIVE" in m[1],
                      "compose": re.search(r"create\w*ComposeRule|drawGolden|captureRoboImage", body) is not None, "super": simple(sup[1]) if sup else ""}


def needs(cls, what):
    name, seen = simple(cls), set()
    while name in decl and name not in seen:
        if decl[name][what]:
            return True
        seen.add(name)
        name = decl[name]["super"]
    return False


robo = {n for n in decl if needs(n, "robo")}

# ⚠ A partial run must not become the order: every class it missed would fall to the unbalanced tail.
unmeasured = sorted(known - {c.split("$")[0] for c in cost})
if len(unmeasured) > len(known) // 10:
    sys.exit(f"{folder} measured {len(known) - len(unmeasured)} of {len(known)} test classes: run the whole suite first")
for kind in (True, False):  # classes added after the run: the median time of their kind
    times = sorted(t for c, t in cost.items() if (simple(c) in robo) == kind)
    for c in unmeasured:
        if (simple(c) in robo) == kind:
            cost[c] = times[len(times) // 2] if times else 1.0

longest = sorted(cost, key=lambda c: -cost[c])
kinds = {mode: [c for c in longest if simple(c) in robo and needs(c, "native") == (mode == "native")] for mode in ("native", "default")}
compose = {c for c in longest if simple(c) in robo and needs(c, "compose")}
total = len(cost)
share = [total // LANES + (1 if i < total % LANES else 0) for i in range(LANES)]
# The JVMs, row by row as they start: (worker, room). ResultsFullscreenTest, a Compose class of the default mode, follows
# the whole list: the JVM it lands in is a default one with a place for it.
jvms = [{"id": (at, i), "lane": i, "room": min(JVM, share[i] - at), "most": COMPOSE, "mode": None, "classes": []}
        for at in range(0, max(share), JVM) for i in range(LANES) if share[i] > at]
tail = [j for j in jvms if j["lane"] == total % LANES][-1]
if tail["room"] < JVM:
    tail["most"] -= 1


def fits(mode, chosen):
    """Whether [chosen] JVMs hold every class of [mode], and how full of Compose classes they are."""
    n = sum(c in compose for c in kinds[mode])
    most = sum(min(j["most"], j["room"]) for j in chosen)
    return sum(j["room"] for j in chosen) >= len(kinds[mode]) and most >= n, n / max(1, len(chosen))


best = None
for count in range(len(jvms) + 1):
    # The short last row and then every row in turn, so that each worker gets its part of both modes.
    native = sorted((j for j in jvms if j is not tail), key=lambda j: (j["room"], j["lane"]))[:count]
    default = [j for j in jvms if all(j is not n for n in native)]
    (a, x), (b, y) = fits("native", native), fits("default", default)
    if a and b and (best is None or max(x, y) < best[0]):
        best = (max(x, y), native)
if best is None:
    sys.exit(f"{len(jvms)} JVMs of {JVM} classes cannot hold one graphics mode each with at most {COMPOSE} Compose classes: "
             "lower forkEvery in app/build.gradle.kts")
for j in jvms:
    j["mode"] = "native" if any(j is n for n in best[1]) else "default"

load = [0.0] * LANES


def place(c, chosen):
    """[c] goes to the least loaded worker with room, there to the JVM with the least of its kind."""
    j = min(chosen, key=lambda j: (load[j["lane"]], sum(x in compose for x in j["classes"]), sum(cost[x] for x in j["classes"])))
    j["classes"].append(c)
    load[j["lane"]] += cost[c]


# ⚠ The first class of a JVM also pays that JVM's start: Narrow360Models took 22 s as a later class and 75 s as the first one
# (2026-12-29). So the classes that opened the measured run's JVMs (lanes.txt is still its order here) open one again;
# otherwise the start's cost moves to other classes and the balance is off by a minute.
heads = set()
if os.path.exists(lanes_txt):
    was = [c for c in open(lanes_txt, encoding="utf-8").read().split("\n") if c in cost]
    heads = {c for i in range(LANES) for c in was[i::LANES][::JVM] if simple(c) in robo}
for mode, classes in kinds.items():
    for c in [c for c in classes if c in heads]:
        free = [j for j in jvms if j["mode"] == mode and not j["classes"]]
        if free:
            place(c, free)
        else:
            heads.discard(c)
placed = {c for j in jvms for c in j["classes"]}
kinds = {mode: [c for c in classes if c not in placed] for mode, classes in kinds.items()}
longest = [c for c in longest if c not in placed]

for mode, classes in kinds.items():
    for c in [c for c in classes if c in compose]:  # first: they have the tighter limit
        place(c, [j for j in jvms if j["mode"] == mode and len(j["classes"]) < j["room"]
                  and sum(x in compose for x in j["classes"]) < j["most"]])
for c in [c for c in longest if c not in compose and simple(c) in robo]:
    place(c, [j for j in jvms if j["mode"] == ("native" if needs(c, "native") else "default") and len(j["classes"]) < j["room"]])
for c in [c for c in longest if simple(c) not in robo]:
    place(c, [j for j in jvms if len(j["classes"]) < j["room"]])

lanes = [[c for j in jvms if j["lane"] == i for c in sorted(j["classes"], key=lambda c: (c not in heads, -cost[c]))] for i in range(LANES)]
order = [lane[pos] for pos in range(max(share)) for lane in lanes if pos < len(lane)]
for mode in kinds:
    each = [sum(c in compose for c in j["classes"]) for j in jvms if j["mode"] == mode]
    print(f"{len(each)} JVMs {mode}, Compose classes in each: {each}")

print(f"{len(cost)} classes, {sum(simple(c) in robo for c in cost)} Robolectric; predicted load per worker (class time, s): "
      + ", ".join(f"{x:.0f}" for x in load) + f"; ideal {sum(load) / LANES:.0f}")
if "--check" not in sys.argv:
    out = os.path.join(root, "app", "src", "test", "lanes.txt")
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Written by tools/test_lanes.py: the order Gradle hands classes to its 3 test JVMs. Do not edit.\n")
        f.write("\n".join(order) + "\n")
    print("wrote", os.path.relpath(out, root))
if stale:
    sys.exit(1)
